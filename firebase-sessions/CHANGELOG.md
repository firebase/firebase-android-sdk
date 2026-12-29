# Unreleased

- [fixed] Registered `FirebaseApp` deletion listener during initialization. (#8958)

# 4.0.3

- [fixed] Fixed ANRs during app startup caused by loading the `DataStore`
  native library on the main thread. (#8615)
- [changed] Updated `androidx.datastore` dependency to `1.2.1`, which
  requires Android Gradle plugin (AGP) 8.1.1 or later. (#8845)

# 4.0.2

- [fixed] Fixed a crash with an uncaught `IOException` when the SDK
  can't read its settings from disk, for example when its storage
  directory can't be created. (#8117)

# 4.0.1

- [unchanged] Updated to keep SDK versions aligned.

# 4.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 24 or higher. (#8638)

# 3.0.7

- [changed] Bumped internal dependencies.

# 3.0.6

- [fixed] Lazy loading kotlinx.coroutines in FirebaseSessionsDependencies.kt to fix (#7882)

# 3.0.5

- [changed] Bumped internal dependencies.

# 3.0.4

- [fixed] Fixed a bug when the app foregrounds before Sessions has initialized (#7519)
- [changed] Restore SessionLifecycleService as no-op

# 3.0.3

- [fixed] Made creating DataStore files more resilient (#7440)

# 3.0.2

- [changed] Bumped internal dependencies.

# 3.0.1

- [fixed] Bumped DataStore dependency to include the mitigation for `CorruptionException` released
  in version `1.1.5`. See Jetpacks' DataStore
  [release notes](https://developer.android.com/jetpack/androidx/releases/datastore#1.1.5).

# 3.0.0

- [changed] Added internal api for Crashlytics to notify Sessions of crash events
- [changed] Use multi-process DataStore instead of Preferences DataStore
- [changed] Update the heuristic to detect cold app starts
- [changed] **Breaking Change**: Updated minSdkVersion to API level 23 or higher.

# 2.1.1

- [unchanged] Updated to keep SDK versions aligned.

# 2.1.0

- [changed] Add warning for known issue b/328687152
- [changed] Use Dagger for dependency injection
- [changed] Updated datastore dependency to v1.1.3 to fix
  [CVE-2024-7254](https://github.com/advisories/GHSA-735f-pc8j-v9w8).

# 2.0.9

- [fixed] Make AQS resilient to background init in multi-process apps.

# 2.0.7

- [fixed] Removed extraneous logs that risk leaking internal identifiers.

# 2.0.6

- [changed] Updated protobuf dependency to `3.25.5` to fix
  [CVE-2024-7254](https://github.com/advisories/GHSA-735f-pc8j-v9w8).

# 2.0.5

- [unchanged] Updated to keep SDK versions aligned.

# 2.0.4

- [fixed] Handled datastore writes when device has full internal memory more gracefully. (GitHub
  [#5859](https://github.com/firebase/firebase-android-sdk/issues/5859))
- [fixed] Safely unbind malfunctioning session lifecycle service to release service connections.
  (GitHub [#5869](https://github.com/firebase/firebase-android-sdk/issues/5869))

# 1.2.3

- [fixed] Force validation or rotation of FIDs.

# 1.2.1

- [changed] Bump internal dependencies.
- [fixed] Handle corruption in DataStore Preferences more gracefully.

# 1.2.0

- [feature] Added support for accurate sessions on multi-process apps.

# 1.0.2

- [fixed] Made Sessions more resilient to the FirebaseApp instance being deleted.

# 1.0.1

- [fixed] Fixed NPE when no version name is set
  ([#5195](https://github.com/firebase/firebase-android-sdk/issues/5195)).
- [fixed] Populate DataCollectionStatus fields for Crashlytics and Perf.

# 1.0.0

- [feature] Initial Firebase sessions library.

