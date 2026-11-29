#!/usr/bin/env bash
# Builds TvLauncher.apk without Gradle/Android Studio.
# Needs a JDK 17+, zip, and from Google's Android SDK: build-tools 35.0.0 (aapt2, d8, zipalign, apksigner) and the
# android-35 platform (android.jar). It finds them in $ANDROID_HOME, then ~/Android (see README.md, Build);
# BUILD_TOOLS and ANDROID_JAR override either.
set -euo pipefail
cd "$(dirname "$0")"
BT_VERSION=35.0.0 PLATFORM=android-35
SDK_JAR="${ANDROID_JAR:-}" BT="${BUILD_TOOLS:-}"
for sdk in "${ANDROID_HOME:-/nonexistent}" "$HOME/Android"; do
  [ -z "$SDK_JAR" ] && [ -f "$sdk/platforms/$PLATFORM/android.jar" ] && SDK_JAR="$sdk/platforms/$PLATFORM/android.jar"
  [ -z "$BT" ] && [ -x "$sdk/build-tools/$BT_VERSION/d8" ] && BT="$sdk/build-tools/$BT_VERSION"
done
[ -f "$SDK_JAR" ] || { echo "$PLATFORM android.jar not found; see README.md (Build)" >&2; exit 1; }
[ -n "$BT" ] || { echo "build-tools $BT_VERSION not found; see README.md (Build)" >&2; exit 1; }
OUT=build
rm -rf "$OUT"; mkdir -p "$OUT/gen" "$OUT/classes"

# Version comes from git, so nobody has to bump it by hand:
#   versionCode = <versionCode in AndroidManifest.xml> + commits on HEAD   (always grows, so every build installs as an update)
#   versionName = <versionName in AndroidManifest.xml>.<commits - 1>, so the first commit is 1.1.0 (-dev if uncommitted changes)
# The history was restarted at 1.1.0; the manifest's versionCode (200) keeps it above the old history's codes (up to ~120).
# Commits that only touch data/ (the daily wallpaper refresh) don't count, so they don't move the version.
# Outside a git checkout the manifest values are used as they are.
BASE=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml)
BASE_CODE=$(sed -n 's/.*android:versionCode="\([^"]*\)".*/\1/p' AndroidManifest.xml)
VERSION_CODE="$BASE_CODE"
VERSION_NAME="$BASE"
APP_FILES=(. ':(exclude)data')
if COMMITS=$(git rev-list --count HEAD -- "${APP_FILES[@]}" 2>/dev/null); then
  VERSION_CODE=$((BASE_CODE + COMMITS))
  VERSION_NAME="$BASE.$((COMMITS > 0 ? COMMITS - 1 : 0))"
  git diff --quiet HEAD -- "${APP_FILES[@]}" 2>/dev/null || VERSION_NAME="$VERSION_NAME-dev"
fi
printf 'VERSION_CODE=%s\nVERSION_NAME=%s\n' "$VERSION_CODE" "$VERSION_NAME" > "$OUT/version.env"
echo "Building TvLauncher $VERSION_NAME (versionCode $VERSION_CODE)"

# The GitHub repo this is built from (CI's GITHUB_REPOSITORY, else the origin remote), so a fork's APK
# reads the fork's own wallpaper data (data/ on main) and updates from the fork's own Releases.
# DATA_BASE overrides the data address, e.g. for testing against a local copy. Neither is a setting in the app.
REPO="${GITHUB_REPOSITORY:-$(git remote get-url origin 2>/dev/null | sed -E 's#^(git@github\.com:|https://github\.com/)##; s#\.git$##')}"
case "$REPO" in */*) ;; *) REPO=rsusanto/tv-launcher ;; esac
DATA_BASE="${DATA_BASE:-https://raw.githubusercontent.com/$REPO/main/data}"
mkdir -p "$OUT/res-gen/values"
printf '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <string name="data_base" translatable="false">%s</string>\n    <string name="repo" translatable="false">%s</string>\n</resources>\n' \
  "$DATA_BASE" "$REPO" > "$OUT/res-gen/values/data.xml"
echo "Wallpaper data: $DATA_BASE; updates from github.com/$REPO"

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" compile --dir "$OUT/res-gen" -o "$OUT/res-gen.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$SDK_JAR" --manifest AndroidManifest.xml -A assets \
  --java "$OUT/gen" --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --replace-version \
  "$OUT/res.zip" "$OUT/res-gen.zip"
# core-lambda-stubs.jar (build-tools): android.jar lacks what javac needs to compile lambdas; d8 desugars them.
javac -Xlint:deprecation -Xlint:-options -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$SDK_JAR:$BT/core-lambda-stubs.jar" -d "$OUT/classes" \
  $(find src "$OUT/gen" -name '*.java')
# Unit tests (tests/): the plain logic, run on this machine's JVM against android.jar's stubs. A failure stops the build.
mkdir -p "$OUT/test-classes"
javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 -cp "$OUT/classes:$SDK_JAR" -d "$OUT/test-classes" \
  $(find tests -name '*.java')
java -cp "$OUT/test-classes:$OUT/classes:$SDK_JAR" com.rsusanto.tvlauncher.LogicTest

# d8 turns the classes into classes.dex, desugaring lambdas and other Java 8 features for API 21.
mkdir -p "$OUT/dex"
"$BT/d8" --release --min-api 21 --lib "$SDK_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
(cd "$OUT/dex" && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# Keep the same key so future builds install as updates over the old one.
# The password comes from KEYSTORE_PASSWORD (a CI secret) and defaults to "android".
export KS_PASS="${KEYSTORE_PASSWORD:-android}"
[ -f tvlauncher.keystore ] || keytool -genkeypair -keystore tvlauncher.keystore -alias tvlauncher \
  -storepass "$KS_PASS" -keypass "$KS_PASS" -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=TvLauncher" >/dev/null 2>&1
"$BT/apksigner" sign --ks tvlauncher.keystore --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --out TvLauncher.apk "$OUT/aligned.apk"
"$BT/apksigner" verify TvLauncher.apk

# Make sure the version really made it into the APK.
"$BT/aapt2" dump badging TvLauncher.apk | grep "versionCode='$VERSION_CODE' versionName='$VERSION_NAME'" >/dev/null \
  || { echo "error: APK version is not $VERSION_CODE / $VERSION_NAME" >&2; exit 1; }
ls -lh TvLauncher.apk
