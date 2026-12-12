# Unreleased

- [fixed] Prevented pending uploads from retaining destroyed job services.
  (#8919)
- [fixed] Fixed an issue where transient upload failures bypassed priority
  backoff delays when retrying pending events. (#8815)

# 5.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 24 or higher. (#8638)

# 4.1.1

- [changed] Bumped internal dependencies.
- [feature] Support callback when the pseudonymous id was updated

# 4.1.0

- [feature] Support multiple encrypted experiment IDs.

# 4.0.0

- [changed] Updated protobuf dependency to `3.25.5` to fix
  [CVE-2024-7254](https://nvd.nist.gov/vuln/detail/CVE-2024-7254).

## Kotlin

The Kotlin extensions library transitively includes the updated `transport-runtime` library. The
Kotlin extensions library has no additional updates.

# 3.3.0

- [feature] Added support for additional event context.

# 3.2.0

- [unchanged] Updated internal Dagger dependency.
- [feature] Added support for product id.

