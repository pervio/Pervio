# Pervio for Android

The Android app does what the iPhone app does: it drives the coding agents on
your own computer over SSH. It is in beta. Everything on the computer side is
shared with the iPhone app — the same scripts in [`server/bin`](../server/bin),
laid down by the app when it connects.

It is written in Kotlin with Jetpack Compose and needs Android 8.0 or later.

## Build

You need JDK 21 and the Android SDK with platform 37. On a Mac:

```sh
brew install openjdk@21
brew install --cask android-commandlinetools
```

`./gw` is the Gradle wrapper with those two found where Homebrew puts them; set
`JAVA_HOME` and `ANDROID_HOME` yourself anywhere else.

```sh
cd android
./gw :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

A release build (`:app:assembleRelease`) is signed only when
`PERVIO_ANDROID_SIGNING` names a properties file with your own key
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`); without one it comes
out unsigned.

Notifications go through Firebase Cloud Messaging. A build without
`app/google-services.json` from a Firebase project of your own has none;
everything else works, and a finished task is read when the app is opened
again.

## Layout

- `core/` — plain Kotlin, no Android in it: the commands sent to the computer,
  the reading of what the scripts print, workflows, the model menus.
- `app/` — the screens, storage, SSH (sshj) and notifications.

## Tests

```sh
./gw :core:test :app:testDebugUnitTest
```

The unit tests read the same recorded script output the iPhone app's tests
read (`ios/Tests/Fixtures`) and the lists of cases the two apps share
(`ios/Tests/Store/*Cases.json`), so the two cannot drift apart unnoticed.

The tests that run on a device drive the real app against a sandbox computer
on this machine — the repository's own test sshd, with stand-in agents; no
model is called. On a Mac, with an emulator image named `pervio37`:

```sh
dev/env.sh up
dev/test.sh :core:test :app:testDebugUnitTest :app:connectedDebugAndroidTest
dev/env.sh down
```

`dev/test.sh` prints one line per layer with the number of tests and failures.
