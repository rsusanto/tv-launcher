#!/usr/bin/env bash
# Measures the launcher on a TV, the checks CLAUDE.md asks for after every change:
#   idle CPU, memory, and frame times while the D-pad moves focus around home and the app drawer.
# Each run is saved under .perf/ and compared with the previous run on the same TV, so a change that
# costs CPU, memory or frame time shows up as a delta.
#
#   tools/perf.sh                     # the only connected TV (or $ANDROID_SERIAL)
#   tools/perf.sh 192.168.1.50        # a TV by IP (adb connect is done for you) or by adb serial
#   tools/perf.sh -n 192.168.1.50     # don't save this run (a quick look)
#
# Install the build to test first (adb install -r TvLauncher.apk). Run it with nobody using the TV: it
# restarts the launcher, moves focus, opens the drawer and the settings menu, and leaves home on screen.
# Frame times: total = from the frame's vsync to the GPU being done with it (what gfxinfo's percentiles
# use); a frame is "slow" over 16.7 ms (60 Hz). Input latency from adb itself is not counted.
set -eu  # no pipefail: grep -q and awk exit stop reading early on purpose
cd "$(dirname "$0")/.."

PKG=com.rsusanto.tvlauncher
# Targets (CLAUDE.md): idle CPU about 0%, TOTAL PSS 35-60 MB, frames p90 about 13 ms. Fails over one 60 Hz frame
# (16.7 ms) at p90, or when more than 1% of frames are slower than that.
MAX_CPU=1.0 MAX_PSS_MB=60 MAX_P90_MS=16.7 MAX_SLOW_PCT=1
# A change worse than the last run by more than this is flagged.
WORSE_PSS_MB=3 WORSE_MS=2 WORSE_SLOW_PCT=10

SAVE=1
[ "${1:-}" = "-n" ] && { SAVE=0; shift; }
DEV="${1:-${ANDROID_SERIAL:-}}"
if [ -n "$DEV" ]; then
  case "$DEV" in *.*.*.*) case "$DEV" in *:*) ;; *) DEV="$DEV:5555" ;; esac
    adb connect "$DEV" >/dev/null 2>&1 || true ;; esac
else
  mapfile -t devs < <(adb devices | awk 'NR>1 && $2=="device" {print $1}')
  [ "${#devs[@]}" -eq 1 ] || { echo "Connect exactly one TV, or name one: tools/perf.sh <ip|serial>" >&2; adb devices >&2; exit 1; }
  DEV="${devs[0]}"
fi
A=(adb -s "$DEV")
"${A[@]}" get-state >/dev/null 2>&1 || { echo "error: $DEV is not connected (adb devices)" >&2; exit 1; }
on() { "${A[@]}" shell "$@" 2>/dev/null | tr -d '\r'; }
key() { for k in "$@"; do on input keyevent "$k" >/dev/null; sleep 0.8; done; }

# ---------------------------------------------------------------- what is being measured
MODEL=$(on getprop ro.product.model)
ANDROID=$(on getprop ro.build.version.release)
SIZE=$(on wm size | awk -F': ' '/Physical/ {print $2}')
VERSION=$(on dumpsys package $PKG | awk -F= '/versionName=/ {print $2; exit}')
[ -n "$VERSION" ] || { echo "error: $PKG is not installed on $DEV" >&2; exit 1; }
on dumpsys power | grep -q 'mWakefulness=Awake' || { echo "error: the TV is asleep; wake it first" >&2; exit 1; }
echo "TV Launcher $VERSION on $MODEL (Android $ANDROID, $SIZE), $DEV"

# A fresh launcher process, so memory doesn't depend on what was opened before (the drawer, other slides).
on am force-stop $PKG
on input keyevent 3 >/dev/null # Home: starts the launcher again
sleep 5
on dumpsys activity activities | grep -q "mResumedActivity.*$PKG" \
  || { echo "error: the launcher isn't in front after pressing Home (is it the default home app?)" >&2; exit 1; }

# The focused view's class on home, from the view dump: AppTile = the app row, anything else = the header.
# Only the launcher's own section: the dump also lists other apps' activities (e.g. YouTube in the background).
focused() {
  on dumpsys activity top | awk -v pkg="$PKG" '
    /^ *ACTIVITY / {mine = index($0, pkg "/") > 0}
    mine && / \.F/ && /\{/ {sub(/^ +/, ""); sub(/\{.*/, ""); print; exit}'
}
to_row() { # $1: app | header. Up / down always switch rows on home.
  local f; f=$(focused)
  if [ "$1" = app ]; then [[ "$f" == *AppTile* ]] || key 20; else [[ "$f" != *AppTile* ]] || key 19; fi
}

# ---------------------------------------------------------------- idle CPU and memory
sleep 15 # let start-up settle: app list, weather, the first slide
PID=$(on pidof $PKG)
# top's %CPU column (9th) for the launcher, averaged over 3 samples 3 s apart
CPU=$(on top -b -n 3 -d 3 -p "$PID" | awk -v p="$PID" '$1==p {s+=$9; n++} END {printf "%.1f", n ? s/n : -1}')
MEM=$(on dumpsys meminfo $PKG)
kb() { echo "$MEM" | awk -v k="$1" 'index($0, k) {for (i=1;i<=NF;i++) if ($i ~ /^[0-9]+$/) {print $i; exit}}'; }
PSS_KB=$(kb "TOTAL PSS:"); NATIVE_KB=$(kb "Native Heap:"); GFX_KB=$(kb "Graphics:"); JAVA_KB=$(kb "Java Heap:")
VIEWS=$(echo "$MEM" | awk '/Views:/ {print $2; exit}')
mb() { awk -v k="$1" 'BEGIN {printf "%.1f", k/1024}'; }
PSS=$(mb "$PSS_KB")

# ---------------------------------------------------------------- frame times
# Prints: frames p50 p90 max slow% for the frames drawn while pressing the given keys.
frames() {
  on dumpsys gfxinfo $PKG reset >/dev/null
  key "$@"
  on dumpsys gfxinfo $PKG framestats | awk -F, '
    /---PROFILEDATA---/ {inside = !inside; next}
    inside && $1 == "0" && $2 > 0 && $14 > $2 { t[n++] = ($14 - $2) / 1e6 }
    END {
      if (!n) { print "0 0 0 0 0"; exit }
      for (i = 0; i < n; i++) for (j = i + 1; j < n; j++) if (t[j] < t[i]) { x = t[i]; t[i] = t[j]; t[j] = x }
      slow = 0; for (i = 0; i < n; i++) if (t[i] > 16.7) slow++
      printf "%d %.1f %.1f %.1f %.0f\n", n, t[int(n * 0.5)], t[int(n * 0.9)], t[n - 1], 100 * slow / n
    }'
}

declare -A F
to_row header; F[header]=$(frames 22 22 22 21 21 21)        # across weather, Wi-Fi and settings
to_row app;    F[tiles]=$(frames 22 22 22 22 21 21 21 21)   # across the five app tiles
F[rows]=$(frames 19 20 19 20)                               # between the header and the app row
key 82 23; sleep 1                                          # settings menu, then All apps
F[drawer]=$(frames 22 22 22 20 21 21 21 19)                 # around the drawer grid
F[menu]=$(frames 4 82 4)                                    # back home, menu open and closed
on input keyevent 3 >/dev/null                              # leave home as it was

# ---------------------------------------------------------------- report
over() { awk -v a="$1" -v b="$2" 'BEGIN {exit !(a > b)}'; }
mark() { over "$1" "$2" && echo "OVER" || echo "ok"; }
echo
printf '%-26s %10s   %s\n' "Idle CPU" "$CPU%" "$(mark "$CPU" "$MAX_CPU") (target <= $MAX_CPU%)"
printf '%-26s %10s   %s\n' "Memory, TOTAL PSS" "$PSS MB" "$(mark "$PSS" "$MAX_PSS_MB") (target <= $MAX_PSS_MB MB)"
printf '%-26s %10s\n' "  native / graphics / java" "$(mb "$NATIVE_KB") / $(mb "$GFX_KB") / $(mb "$JAVA_KB") MB"
printf '%-26s %10s\n' "  views" "$VIEWS"
echo
printf '%-26s %6s %7s %7s %7s %6s   %s\n' "Frames (ms)" frames p50 p90 max slow ""
for s in header tiles rows drawer menu; do
  read -r n p50 p90 max slow <<<"${F[$s]}"
  v=ok; { over "$p90" "$MAX_P90_MS" || over "$slow" "$MAX_SLOW_PCT"; } && v=OVER
  printf '%-26s %6s %7s %7s %7s %5s%%   %s\n' "$s" "$n" "$p50" "$p90" "$max" "$slow" "$v"
done
echo "(targets: p90 <= $MAX_P90_MS ms and slow frames <= $MAX_SLOW_PCT%)"

# ---------------------------------------------------------------- save and compare with the last run
OUT=.perf # outside build/, which build.sh wipes
TAG=$(echo "$MODEL-${DEV%%:*}" | tr -c 'A-Za-z0-9.\n-' '_')
PREV=$(ls -1t "$OUT/$TAG"-*.env 2>/dev/null | head -1 || true)
NOW=$(mktemp)
{
  echo "when=$(date -u +%FT%TZ) version=$VERSION commit=$(git rev-parse --short HEAD 2>/dev/null || echo none)"
  echo "cpu=$CPU" "pss=$PSS"
  for s in header tiles rows drawer menu; do read -r n p50 p90 max slow <<<"${F[$s]}"; echo "${s}_p90=$p90" "${s}_slow=$slow"; done
} > "$NOW"

if [ -n "$PREV" ]; then
  echo
  echo "Against the last run on this TV ($(sed -n 's/.*when=\([^ ]*\).*version=\([^ ]*\).*/\2, \1/p' "$PREV" | head -1)):"
  val() { tr ' ' '\n' < "$1" | sed -n "s/^$2=//p"; }
  worse=0
  cmp() { # name key threshold unit
    local a b; a=$(val "$PREV" "$2"); b=$(val "$NOW" "$2")
    [ -n "$a" ] && [ -n "$b" ] || return 0
    local d; d=$(awk -v a="$a" -v b="$b" 'BEGIN {printf "%+.1f", b - a}')
    local flag=""; over "$d" "$3" && { flag="  <- worse"; worse=1; }
    printf '  %-22s %8s -> %-8s (%s %s)%s\n' "$1" "$a" "$b" "$d" "$4" "$flag"
  }
  cmp "idle CPU" cpu 0.5 "%"
  cmp "TOTAL PSS" pss "$WORSE_PSS_MB" "MB"
  for s in header tiles rows drawer menu; do
    cmp "$s p90" "${s}_p90" "$WORSE_MS" "ms"
    cmp "$s slow frames" "${s}_slow" "$WORSE_SLOW_PCT" "%"
  done
  [ "$worse" = 1 ] && echo "Something got worse: check the change before shipping it." || echo "Nothing got worse."
fi

if [ "$SAVE" = 1 ]; then
  mkdir -p "$OUT"
  mv "$NOW" "$OUT/$TAG-$(date +%Y%m%d-%H%M%S).env"
  echo "Saved in $OUT/ (the next run compares with it)."
else
  rm -f "$NOW"
fi
