#!/bin/bash
# up: start the Android sandbox computer and the emulator.  down: stop both, the build daemon too.
# (ANDROID_HOME: yours, or where Homebrew's android-commandlinetools puts the SDK. The emulator is an AVD named
# pervio37 on port 5584; the sandbox is the repository's own test sshd — server/tests/e2e_ios/setup.sh — on 2242.)
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
S="$(cd "$(dirname "$0")/.." && pwd)/build"; mkdir -p "$S"
case "$1" in
up)
  [ -f /private/tmp/pervio-e2e-android/config.json ] && pgrep -f "sshd.*pervio-e2e-android" >/dev/null || \
    PERVIO_E2E_ROOT=/private/tmp/pervio-e2e-android PERVIO_E2E_PORT=2242 bash "$ROOT/server/tests/e2e_ios/setup.sh" start 2>&1 | tail -1
  # A schedule made in the sandbox must never reach this machine's own launchd: the scripts' own switch for that
  # (PERVIO_SCHED_HOOK=skip: the files are written, launchctl is never called) is set for every sandbox session.
  SESSION=/private/tmp/pervio-e2e-android/ssh/session.sh
  grep -q PERVIO_SCHED_HOOK "$SESSION" 2>/dev/null || /usr/bin/sed -i '' 's/^export HOME PATH/PERVIO_SCHED_HOOK=skip\'$'\n''export PERVIO_SCHED_HOOK HOME PATH/' "$SESSION"
  # Nor may a notice: the scripts' default relay is the real one (push.pervio.dev). With PERVIO_PUSH_GATEWAY=off no
  # sandbox session can reach it, whatever phone has filed a token there — a test that registers the emulator's real
  # push token must not make the relay, or Google, send anything.
  grep -q PERVIO_PUSH_GATEWAY "$SESSION" 2>/dev/null || /usr/bin/sed -i '' 's/^export PERVIO_SCHED_HOOK HOME PATH/PERVIO_PUSH_GATEWAY=off\'$'\n''export PERVIO_PUSH_GATEWAY PERVIO_SCHED_HOOK HOME PATH/' "$SESSION"
  if ! adb -s emulator-5584 shell getprop sys.boot_completed 2>/dev/null | grep -q 1; then
    (nohup emulator -avd pervio37 -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -port 5584 > "$S/emu.log" 2>&1 &)
    for i in $(seq 1 90); do adb -s emulator-5584 shell getprop sys.boot_completed 2>/dev/null | grep -q 1 && break; sleep 2; done
  fi
  echo "emulator: $(adb -s emulator-5584 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')";;
down)
  adb -s emulator-5584 emu kill >/dev/null 2>&1; sleep 2
  (cd "$ROOT/android" && ./gw --stop >/dev/null 2>&1)
  PERVIO_E2E_ROOT=/private/tmp/pervio-e2e-android PERVIO_E2E_PORT=2242 bash "$ROOT/server/tests/e2e_ios/setup.sh" stop >/dev/null 2>&1
  [ -d /private/tmp/pervio-e2e-android ] && mkdir -p ~/.Trash/pervio-test-leftovers-$(date +%Y-%m-%d) && mv /private/tmp/pervio-e2e-android ~/.Trash/pervio-test-leftovers-$(date +%Y-%m-%d)/pervio-e2e-android-$(date +%H%M%S)
  pgrep -fl "qemu-system|GradleDaemon|sshd.*pervio-e2e-android" | cut -c1-80; echo "down";;
esac
