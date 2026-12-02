# Firebase Crashlytics Telemetry SDK

The Firebase Crashlytics Telemetry SDK (`firebase-crashlytics-telemetry`) provides OpenTelemetry-based tracing and log correlation for [Firebase Crashlytics](https://firebase.google.com/docs/crashlytics/) on Android, backed by native on-disk span persistence via [`firebase-telemetry-persistence`](https://github.com/firebase/firebase-telemetry-persistence).

## Prerequisites

This project depends on the [`firebase-telemetry-persistence`](https://github.com/firebase/firebase-telemetry-persistence) submodule in the `src/third_party` directory. Initialize it by running the following commands:

`git submodule init && git submodule update`

## Building

All Gradle commands should be run from the root of this repository.

`./gradlew :firebase-crashlytics-telemetry:assemble`

## Running Tests

Unit tests: `./gradlew :firebase-crashlytics-telemetry:test`

Integration tests, requiring a running and connected device (emulator or real):
`./gradlew :firebase-crashlytics-telemetry:connectedAndroidTest`

