#!/usr/bin/env bash
# Build one variant from this single checkout, validate its identity/isolation, and optionally copy it.
set -euo pipefail
repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo"
variant="${1:-debug}"
dest="${2:-}"
case "$variant" in
  debug) cap=Debug; id=com.ratskey.v2engine.debug; test_build=debug; test_apk=1 ;;
  diagnostic) cap=Diagnostic; id=com.ratskey.v2engine.diagnostic; test_build=diagnostic; test_apk=1 ;;
  release) cap=Release; id=com.ratskey.v2engine; test_build=debug; test_apk=0 ;;
  *) echo "Usage: $0 {debug|diagnostic|release} [output-directory]" >&2; exit 2 ;;
esac
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
bt="$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
[[ -x "$bt/aapt" && -x "$bt/apksigner" && -x "$bt/dexdump" ]] || { echo 'Android build tools missing' >&2; exit 1; }
args=("-PandroidTestBuildType=$test_build" :engine:test ":app:test${cap}UnitTest" ":app:assemble${cap}" ":app:lint${cap}")
if [[ "$test_apk" == 1 ]]; then args+=(":app:assemble${cap}AndroidTest"); fi
./gradlew "${args[@]}" --console=plain
apk="app/build/outputs/apk/$variant/ratskeyv2engine-$variant.apk"
if [[ "$variant" == release && ! -f "$apk" ]]; then apk="app/build/outputs/apk/release/ratskeyv2engine-release-unsigned.apk"; fi
[[ -f "$apk" ]] || { echo "Missing APK: $apk" >&2; exit 1; }
badging="$("$bt/aapt" dump badging "$apk")"
version="$(sed -n "s/.*versionName '\([^']*\)'.*/\1/p" app/build.gradle | head -1)"
code="$(sed -n 's/^ *versionCode \([0-9][0-9]*\).*/\1/p' app/build.gradle | head -1)"
[[ -n "$version" && -n "$code" ]] || exit 1
expected_version="$version"
if [[ "$variant" == diagnostic ]]; then expected_version="$version-diagnostic"; fi
grep -Fq "name='$id' versionCode='$code' versionName='$expected_version'" <<<"$badging" || { echo 'APK identity/version mismatch' >&2; exit 1; }
if grep -Fq 'android.permission.INTERNET' <<<"$badging"; then echo 'Unexpected Internet permission' >&2; exit 1; fi
manifest="$("$bt/aapt" dump xmltree "$apk" AndroidManifest.xml)"
if [[ "$variant" == diagnostic ]]; then
  grep -Fq 'RatsKey Diagnostics (PRIVATE)' <<<"$badging" || { echo 'Diagnostic label mismatch' >&2; exit 1; }
  grep -Fq 'com.ratskey.v2.diagnostics.DiagnosticsActivity' <<<"$manifest" || { echo 'Missing diagnostic activity' >&2; exit 1; }
else
  if grep -Fq 'com.ratskey.v2.diagnostics.DiagnosticsActivity' <<<"$manifest"; then echo 'Diagnostic activity leaked' >&2; exit 1; fi
fi
# Check actual DEX class descriptors, not merely a BuildConfig flag or hidden UI.
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
unzip -q "$apk" 'classes*.dex' -d "$tmp"
for dex in "$tmp"/classes*.dex; do "$bt/dexdump" "$dex"; done > "$tmp/dex.txt"
if [[ "$variant" == diagnostic ]]; then
  grep -Fq "Lcom/ratskey/v2/diagnostics/DiagnosticStats;" "$tmp/dex.txt" || { echo 'Diagnostic recorder missing' >&2; exit 1; }
else
  if grep -Eq 'Class descriptor.*Lcom/ratskey/v2/diagnostics/(DiagnosticStats|DiagnosticTrackpadTrace|DiagnosticsActivity);' "$tmp/dex.txt"; then
    echo 'Diagnostic implementation leaked into ordinary APK' >&2; exit 1
  fi
fi
if [[ "$variant" != release ]]; then "$bt/apksigner" verify "$apk"; fi
if [[ "$variant" == release && "$apk" == *-unsigned.apk ]]; then echo 'Release APK is unsigned; signing/distribution is separate.'; fi
printf 'Verified %s APK: %s\n' "$variant" "$repo/$apk"
if [[ -n "$dest" ]]; then
  mkdir -p "$dest"; dest="$(cd "$dest" && pwd)"
  short="$(git rev-parse --short HEAD)"
  case "$variant" in
    diagnostic) name="RatsKey-Diagnostics-$version-$short-private.apk" ;;
    debug) name="RatsKey-V2-$version-$short-debug.apk" ;;
    release) name="RatsKey-V2-$version-$short-$(basename "$apk" | sed 's/^ratskeyv2engine-//')" ;;
  esac
  if [[ -e "$dest/$name" ]] && ! cmp -s "$apk" "$dest/$name"; then echo "Refusing to overwrite a different candidate: $dest/$name" >&2; exit 1; fi
  cp "$apk" "$dest/$name"
  (cd "$dest" && sha256sum "$name" > "$name.sha256" && sha256sum -c "$name.sha256")
  printf 'Copied: %s/%s\n' "$dest" "$name"
fi
