# Unreleased

# 5.0.1

- [fixed] Fixed an issue where network errors while sending log batches were
  treated as invalid payload errors instead of transient network errors. (#8815)

# 5.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 24 or higher. (#8638)

# 4.1.1

- [feature] Support callback when the pseudonymous id was updated

# 4.1.0

- [feature] Support multiple encrypted experiment IDs.

# 4.0.0

- [changed] Updated protobuf dependency to `3.25.5` to fix
  [CVE-2024-7254](https://nvd.nist.gov/vuln/detail/CVE-2024-7254).

## Kotlin

The Kotlin extensions library transitively includes the updated `transport-backend-cct` library. The
Kotlin extensions library has no additional updates.

# 3.3.0

- [feature] Added support for additional event context.

# 3.2.0

- [feature] Added support for product id.

