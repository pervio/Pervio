#!/bin/bash
# Run gradle tasks for the Android app against the emulator and print a short verdict.
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
S="$(cd "$(dirname "$0")/.." && pwd)/build"; mkdir -p "$S"
cd "$(cd "$(dirname "$0")/.." && pwd)"
rm -f app/build/outputs/androidTest-results/connected/debug/*.xml
ANDROID_SERIAL=emulator-5584 ./gw "$@" > "$S/and-last.log" 2>&1; echo "gradle rc=$?"
grep -E "^e: " "$S/and-last.log" | cut -c1-260 | head -12
python3 - <<'PY'
import glob,re
for name,pat in [('device','app/build/outputs/androidTest-results/connected/debug/*.xml'),('app unit','app/build/test-results/testDebugUnitTest/*.xml'),('core','core/build/test-results/test/*.xml')]:
    t=f=0
    for x in glob.glob(pat):
        s=open(x,encoding='utf-8',errors='replace').read()
        m=re.search(r'<testsuite[^>]*tests="(\d+)"',s)
        if not m: continue
        t+=int(m.group(1)); f+=int(re.search(r'failures="(\d+)"',s).group(1))
        for tc in re.finditer(r'<testcase name="([^"]+)" classname="([^"]+)"[^>]*>\s*<failure[^>]*>(.*?)</failure>',s,re.S):
            print(' FAIL',tc.group(2).split('.')[-1],tc.group(1)); print('     ',tc.group(3)[:420].replace('\n','\n      '))
    if t: print(name,t,'tests',f,'failures')
PY
# A run on the emulator that installed nothing, or ran nothing, is not a pass: Gradle can say BUILD SUCCESSFUL
# while the app never got onto the device (2026-11-29: a release build left on the emulator, version 263331457,
# refused the debug build as a downgrade, and zero tests ran under a green line).
if printf '%s\n' "$@" | grep -q "connected"; then
  grep -E "INSTALL_FAILED|failed to install" "$S/and-last.log" | head -3 | sed 's/^/ NOT RUN: /'
  n=$(python3 -c "import glob,re;print(sum(int(m.group(1)) for x in glob.glob('app/build/outputs/androidTest-results/connected/debug/*.xml') for m in [re.search(r'<testsuite[^>]*tests=\"(\\d+)\"',open(x,errors='replace').read())] if m))")
  [ "${n:-0}" -gt 0 ] || echo " NOT RUN: no test ran on the device"
fi
