# Unreleased

- [changed] Stopped attaching the `x-firebase-client` header to requests when
  its value is empty, for example when default data collection is disabled
  through `FirebaseApp.setDataCollectionDefaultEnabled()`. (#8957)

# 20.0.1

- [fixed] Fixed an issue where `getToken()` never completed if the server
  returned an auth token that was missing, empty, expired, or about to expire,
  or that had an invalid expiration time. The task now fails with an error.
  (#8781)

# 20.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 24 or higher. (#8638)

# 19.1.2

- [changed] Migrated from SharedPreferences to DataStore (#8355)

# 19.1.1

- [fixed] Addressed FidListener not getting invoked when a FID is created.

# 19.1.0

- [fixed] Mitigated FIS ID duplication issue from backup data. (#7025)

# 19.0.1

- [changed] Bumped internal dependencies.

# 19.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 23 or higher.
- [removed] **Breaking Change**: Stopped releasing the deprecated Kotlin extensions (KTX) module and
  removed it from the Firebase Android BoM. Instead, use the KTX APIs from the main module. For
  details, see the
  [FAQ about this initiative](https://firebase.google.com/docs/android/kotlin-migration).

# 18.0.0

- [changed] Bump internal dependencies

## Kotlin

The Kotlin extensions library transitively includes the updated `firebase-installations` library.
The Kotlin extensions library has no additional updates.

# 17.2.0

- [changed] Added Kotlin extensions (KTX) APIs from `com.google.firebase:firebase-installations-ktx`
  to `com.google.firebase:firebase-installations` under the `com.google.firebase.installations`
  package. For details, see the
  [FAQ about this initiative](https://firebase.google.com/docs/android/kotlin-migration)
- [deprecated] All the APIs from `com.google.firebase:firebase-installations-ktx` have been added to
  `com.google.firebase:firebase-installations` under the `com.google.firebase.installations`
  package, and all the Kotlin extensions (KTX) APIs in
  `com.google.firebase:firebase-installations-ktx` are now deprecated. As early as April 2024, we'll
  no longer release KTX modules. For details, see the
  [FAQ about this initiative](https://firebase.google.com/docs/android/kotlin-migration)

## Kotlin

The Kotlin extensions library transitively includes the updated `firebase-installations` library.
The Kotlin extensions library has no additional updates.

# 17.1.3

- [changed] Internal changes to improve startup time

# 17.1.2

- [fixed] Updated `firebase-common` to its latest version (v20.3.0) to fix an issue that was causing
  a nondeterministic crash on startup.

# 17.1.0

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [Firebase Instance ID v21.1.0 release notes](/support/release-notes/android#iid_v21-1-0).

