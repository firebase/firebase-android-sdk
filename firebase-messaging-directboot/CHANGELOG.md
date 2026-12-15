# Unreleased

# 26.0.3

- [unchanged] Updated to keep messaging SDK versions aligned.

# 26.0.2

- [unchanged] Updated to keep messaging SDK versions aligned.

# 26.0.1

- [unchanged] Updated to keep messaging SDK versions aligned.

# 26.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 24 or higher. (#8638)

# 25.1.3

- [unchanged] Updated to keep messaging SDK versions aligned.

# 25.1.2

- [unchanged] Updated to keep messaging SDK versions aligned.

# 25.1.1

- [changed] Fixed re-registration invocation with FID change (#8338)

# 25.1.0

- [unchanged] Updated to keep messaging SDK versions aligned.

# 25.0.2

- [unchanged] Updated to keep messaging SDK versions aligned.

# 25.0.1

- [unchanged] Updated to keep messaging SDK versions aligned.

# 25.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 23 or higher.

# 24.1.2

- [unchanged] Updated to keep messaging SDK versions aligned.

# 24.1.1

- [unchanged] Updated to keep messaging SDK versions aligned.

# 24.1.0

- [unchanged] Updated to keep messaging SDK versions aligned.

# 24.0.3

- [changed] Updated protobuf dependency to `3.25.5` to fix
  [CVE-2024-7254](https://github.com/advisories/GHSA-735f-pc8j-v9w8).

# 24.0.2

- [unchanged] Updated to keep messaging SDK versions aligned.

# 24.0.1

- [unchanged] Updated to keep messaging SDK versions aligned.

# 24.0.0

- [changed] Bump internal dependencies

# 23.4.0

- [unchanged] Updated to keep messaging SDK versions aligned.

# 23.3.0

- [unchanged] Updated to keep messaging SDK versions aligned.

# 23.1.2

- [unchanged] Updated to keep messaging SDK versions aligned.

# 23.1.1

- [changed] Removed unused classes.

# 23.1.0

- [changed] Internal changes to ensure functionality alignment with other SDK releases.

# 23.0.8

- [changed] Updated dependency of `play-services-basement` to its latest version (v18.1.0).

# 23.0.7

- [changed] Updated `minSdkVersion` to 19 to match [messaging_longer] `minSdkVersion`.
- [changed] Updated `FirebaseMessagingDirectBootReceiver` to match [messaging_longer]
  `FirebaseInstanceIdReceiver`.
- [changed] Removed unused dependencies.

# 23.0.6

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v23.0.6 release notes](/support/release-notes/android#messaging_v23-0-6).

# 23.0.5

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v23.0.5 release notes](/support/release-notes/android#messaging_v23-0-5).

# 23.0.3

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v23.0.3 release notes](/support/release-notes/android#messaging_v23-0-3).

# 23.0.2

- [fixed] Fixed an issue where the messaging component in the [firebase_bom_long] leaked the
  `httpcomponents` transitive dependencies.

# 23.0.1

- [changed] Updated dependencies of `play-services-basement`, `play-services-base`, and
  `play-services-tasks` to their latest versions (v18.0.0, v18.0.1, and v18.0.1, respectively). For
  more information, see the [note](#basement18-0-0_base18-0-1_tasks18-0-1) at the top of this
  release entry.
- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v23.0.1 release note](/support/release-notes/android#messaging_v23-0-1).

# 23.0.0

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v23.0.0 release notes](/support/release-notes/android#messaging_v23-0-0).

# 22.0.0

- [changed] Internal changes to ensure functionality alignment with other SDK releases.
- [changed] Internal changes to support dynamic feature modules.
- [changed] Internal infrastructure improvements.

# 21.1.0

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v21.1.0 release notes](/support/release-notes/android#messaging_v21-1-0).

# 21.0.1

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v21.0.1 release note](/support/release-notes/android#messaging_v21-0-1).

# 21.0.0

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, refer to the
  [[messaging_longer] v21.0.0 release note](/support/release-notes/android#messaging_v21-0-0).

# 20.3.0

- [changed] Internal changes to the Google Play services interface to improve future development
  velocity.

# 20.2.4

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  information, refer to the
  [Firebase Installations v16.3.3 release notes](/support/release-notes/android#installations_v16-3-3).

# 20.2.3

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  details, see the
  [`firebase-messaging` v20.2.3 release note](/support/release-notes/android#messaging_v20-2-3).

# 20.2.2

Warning: **This version of `firebase-messaging-directboot` (v20.2.2) should not be used.** A related
library has a known issue (for more details, see
[`firebase-messaging` v20.2.2](/support/release-notes/android#messaging_v20-2-2)). A fix for this
issue was released on July 08, 2020 (see
[v20.2.3](/support/release-notes/android#messaging-directboot_v20-2-3)).

- [changed] Internal improvements.

# 20.2.1

- [changed] Internal changes to ensure functionality alignment with other SDK releases. For more
  information, refer to the
  [Firebase Instance ID v20.2.1 release notes](/support/release-notes/android#iid_v20-2-1).

# 20.2.0

- [feature] The Firebase Cloud Messaging Direct Boot SDK is now available and supports receiving FCM
  messages in Direct Boot mode. See
  [Receive FCM messages in direct boot mode](/docs/cloud-messaging/android/receive#receive_fcm_messages_in_direct_boot_mode)
  for more information.

