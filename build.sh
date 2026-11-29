#!/usr/bin/env bash
# Builds TvLauncher.apk without Gradle/Android Studio.
# Needs (Ubuntu/Debian): aapt (for aapt2 and aapt) apksigner dalvik-exchange zipalign + a JDK, and the Android 34 platform
# (android.jar): set ANDROID_JAR, or have it in $ANDROID_HOME/platforms/android-34 or ~/Android/platforms/android-34.
set -euo pipefail
cd "$(dirname "$0")"
SDK_JAR="${ANDROID_JAR:-}"
for j in "${ANDROID_HOME:-/nonexistent}/platforms/android-34/android.jar" "$HOME/Android/platforms/android-34/android.jar"; do
  [ -z "$SDK_JAR" ] && [ -f "$j" ] && SDK_JAR="$j"
done
[ -f "$SDK_JAR" ] || { echo "android-34 android.jar not found; see README.md (Build locally)" >&2; exit 1; }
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

# aapt2: Debian's old aapt can't read newer platforms' resource tables (and its aapt2 can't read android-35's).
aapt2 compile --dir res -o "$OUT/res.zip"
aapt2 compile --dir "$OUT/res-gen" -o "$OUT/res-gen.zip"
aapt2 link -o "$OUT/unsigned.apk" -I "$SDK_JAR" --manifest AndroidManifest.xml -A assets \
  --java "$OUT/gen" --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --replace-version \
  "$OUT/res.zip" "$OUT/res-gen.zip"
javac -Xlint:deprecation -Xlint:-options -source 8 -target 8 -encoding UTF-8 \
  -bootclasspath "$SDK_JAR" -d "$OUT/classes" \
  $(find src "$OUT/gen" -name '*.java')
# Unit tests (tests/): the plain logic, run on this machine's JVM against android.jar's stubs. A failure stops the build.
mkdir -p "$OUT/test-classes"
javac -Xlint:-options -source 8 -target 8 -encoding UTF-8 -cp "$OUT/classes:$SDK_JAR" -d "$OUT/test-classes" \
  $(find tests -name '*.java')
java -cp "$OUT/test-classes:$OUT/classes:$SDK_JAR" com.rsusanto.tvlauncher.LogicTest

dalvik-exchange --dex --output="$OUT/classes.dex" "$OUT/classes"
(cd "$OUT" && aapt add unsigned.apk classes.dex >/dev/null)
zipalign -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# Keep the same key so future builds install as updates over the old one.
# The password comes from KEYSTORE_PASSWORD (a CI secret) and defaults to "android".
export KS_PASS="${KEYSTORE_PASSWORD:-android}"
[ -f tvlauncher.keystore ] || keytool -genkeypair -keystore tvlauncher.keystore -alias tvlauncher \
  -storepass "$KS_PASS" -keypass "$KS_PASS" -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=TvLauncher" >/dev/null 2>&1
apksigner sign --ks tvlauncher.keystore --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --out TvLauncher.apk "$OUT/aligned.apk"
apksigner verify TvLauncher.apk

# Make sure the version really made it into the APK.
aapt2 dump badging TvLauncher.apk | grep "versionCode='$VERSION_CODE' versionName='$VERSION_NAME'" >/dev/null \
  || { echo "error: APK version is not $VERSION_CODE / $VERSION_NAME" >&2; exit 1; }
ls -lh TvLauncher.apk
