# Unreleased

- [feature] Added the Firebase SQL SDK, with a Kotlin query builder that
  reads and writes the rows of a Cloud SQL for PostgreSQL database, and calls
  its functions, through PostgREST. Each request sends the Firebase
  Authentication and Firebase App Check tokens of the app. (#8839)

- [fixed] Fixed `FirebaseSqlException.details` to return `null` instead of
  HTTP status text when the server provides no error details.

