# Working on the Firebase SQL Android SDK (`firebase-sql`)

This guide is for AI agents and developers who change the code of this module. It adds the details
of `firebase-sql` to the [repository guide](../AGENTS.md), which covers the setup, the build, and
the conventions of every SDK in this repository. To write app code that uses the SDK, use the KDoc
of each public class and method instead.

## What the SDK does

A Firebase SQL service serves a Cloud SQL for PostgreSQL database through a
[PostgREST](https://docs.postgrest.org/en/stable/references/api.html) API. In the SDK, a builder
chain such as `sql.from("products").select().eq("id", 1)` describes one PostgREST request.
`execute()` sends it with the Firebase Authentication and Firebase App Check tokens of the app,
retries reads after transient failures, and returns an `OperationResult`, or throws a
`FirebaseSqlException` when the server answers with an error.

## Layout

- `src/main/kotlin/com/google/firebase/sql/`:
  - The public API: `FirebaseSql`, `Firebase.sql()` in `Sql.kt`, `ServiceConfig`,
    `FirebaseSqlSettings`, `OperationResult`, the exceptions, and the classes of constants.
  - `FirebaseSqlComponent.kt`: creates and reuses the `FirebaseSql` instances of one `FirebaseApp`,
    compares the settings of each call with those of the instance, and closes the instances when
    that app is deleted. `FirebaseSqlRegistrar.kt` registers it.
  - `builders/`: `QueryBuilder`, `FilterBuilder`, and `TransformBuilder`, which
    `OperationBuilderImpl` implements. `PostgrestSyntax.kt` formats the values of the query string.
  - `core/`: `OperationsExecutor` (headers, tokens, retries, timeouts, and cancellation),
    `NetworkClient` (OkHttp and error responses), the token managers, `QueryRequest`, and the JSON
    encoding of values.
- `src/test/`: unit tests, which run with Robolectric. `MockServerEndToEndTest` runs the whole SDK
  against a `MockWebServer`.
- `src/androidTest/`: `CloudSqlEndToEndTest`, which runs against a live service, and the SQL of its
  tables in `src/androidTest/sql/`.
- `api.txt`: the public API, which the build checks.

## Checks

Run these commands from the root of the repository after a change:

```bash
./gradlew :firebase-sql:spotlessApply
./gradlew :firebase-sql:check
```

- When the public API changes, update `api.txt` with `./gradlew :firebase-sql:generateApiTxtFile`.
- When a change is visible to developers, add an entry to [CHANGELOG.md](CHANGELOG.md), as the
  repository guide describes.

## Conventions

- **Public API:** `FirebaseSql`, `ServiceConfig`, `FirebaseSqlSettings`, `OperationResult`,
  `FirebaseSqlException`, `FirebaseSqlExceptionCategory`, `Count`, `Order`, `TextSearchType`,
  `RpcMethod`, `FilterOperator`, `ExplainFormat`, `builders/QueryBuilder`, `builders/FilterBuilder`,
  and `builders/TransformBuilder`. The other classes are internal.
- **Instances:** `FirebaseSqlComponent` caches one instance for each app, PostgREST URL, and schema,
  so every property of `ServiceConfig` identifies the instance. The other settings are not part of
  the config: they are in the `FirebaseSqlSettings` that `getInstance()` and `Firebase.sql()` take,
  and they are fixed for the life of the instance. The call that creates the instance gives them,
  or `FirebaseSqlSettings()` when it passes `null`. A later call with `null` returns the instance
  as it is, a call with equal settings returns it too, and a call with other settings throws a
  `FirebaseSqlException` with the code `ALREADY_INITIALIZED`, whose message names the headers that
  differ, never their values. Settings are compared exactly with `equals()`: header names are
  case-sensitive there, and values are not trimmed, even though the requests send the headers with
  the case-insensitive names of HTTP. The headers of the settings are checked first, like the
  header of `setHeader()`, so that an invalid header throws its own error, and creates nothing.
  The component then checks the cache and adds the new instance in one atomic step, the
  compare-and-set of its state, so that of two calls with different settings, one creates the
  instance, and the other throws. After `terminate()`, the next call creates a new instance with
  the settings of that call. A new setting is a property of `FirebaseSqlSettings` with a default
  value, which `equals()` and `hashCode()` compare, which `toString()` describes without secrets,
  and which the `ALREADY_INITIALIZED` message names when it differs.
- **Kotlin only:** the API is built on coroutines and kotlinx.serialization, and is not designed to
  be called from Java. `execute()` is a suspend function.
- **Public interfaces:** `FirebaseSql` and the three builders are marked
  `@SubclassOptInRequired(InternalForInheritanceFirebaseApi::class)`, so that apps can't implement
  them without an opt-in, and minor versions can add methods to them. The module opts in for its
  own implementations in `firebase-sql.gradle.kts`. Give a new public interface the same
  annotation.
- **Public constants:** `Count`, `FilterOperator`, `FirebaseSqlExceptionCategory`, `RpcMethod`,
  `TextSearchType`, and `ExplainFormat` are classes with a private constructor and their constants
  in the companion object, not enums, so that minor versions can add constants. Each constant holds
  the value that the SDK sends in `rawValue`, which `toString()` returns. Give a new set of
  constants the same form. Only a set that can never grow, such as `Order`, is an enum.
- **Documentation:** every public declaration has KDoc that a reader can use without other
  documentation: what it does, the PostgREST request that it produces, its errors, and examples
  that compile. KDoc and comments describe the behavior itself, and do not refer to other SDKs;
  PostgREST and PostgreSQL are fine.

## Run the tests against a live service

`CloudSqlEndToEndTest` runs the SDK on a device or emulator against a live Firebase SQL service
that you use only for these tests, through `Firebase.sql()` like an app. The service must not
enforce App Check, because the tests send no App Check token. `testMultipleSchemas` is ignored,
because the service exposes only its own schema.
`customPreferHeaderIsMergedWithTheComputedPreferences` and `testExplain` need the settings that
`e2e_setup.sql` puts in `postgrest.pre_config()`.

`e2e_setup.sql` lets requests without a token read and change the test tables, and replaces
`postgrest.pre_config()`, so it refuses a database that is in use: one that has other tables, or
test tables without the `firebase-sql-e2e` comment that it gives them. A database that is only for
these tests, but whose test tables come from an earlier version of the script, needs
`ADOPT_TEST_TABLES=true ./firebase-sql/run_cloud_tests.sh` once.

### Prerequisites

```bash
brew install cloud-sql-proxy libpq
gcloud auth login
firebase login
```

`run_cloud_tests.sh` creates the test tables as your Google account, which needs the owner role of
the database of the service once. Run this from a directory with the `firebase.json` and
`dataconnect.yaml` of the service:

```bash
firebase dataconnect:sql:grant -R owner -E <your email> --service <service ID> --location <location>
```

### Configuration

The test resources are not hard-coded:

- **The project** comes from a `google-services.json` file. Set `FIREBASE_GOOGLE_SERVICES_PATH` to
  the file of the project of the service, or put it at the root of the repository. The build copies
  it into this directory with the package name of the module, so the file does not need to be
  edited. The copy is kept until it is deleted; `run_cloud_tests.sh` replaces it when
  `FIREBASE_GOOGLE_SERVICES_PATH` is set.
- **The service** comes from the required Gradle properties `targetServiceId` and
  `targetLocation`, which the build passes to the tests as instrumentation arguments, so that no
  build of the library contains them. `run_cloud_tests.sh` reads the environment variables
  `FIREBASE_SQL_SERVICE_ID` and `FIREBASE_SQL_LOCATION`, and passes them on.
- **The Cloud SQL instance and database** of the service are looked up by `run_cloud_tests.sh` with
  `firebase dataconnect:services:list`.

### Run the tests

When the test tables already exist in the database, run `connectedCheck` from the root of the
repository:

```bash
./gradlew :firebase-sql:connectedCheck -PtargetServiceId=my-service -PtargetLocation=us-east4
```

To create the test tables in the database first, or to create them and run `connectedCheck` in one
step, run [`run_cloud_tests.sh`](run_cloud_tests.sh):

```bash
FIREBASE_SQL_SERVICE_ID=my-service FIREBASE_SQL_LOCATION=us-east4 ./firebase-sql/run_cloud_tests.sh
```

### Run the tests from Android Studio

Add the Gradle properties to your `~/.gradle/gradle.properties`, which is not part of the
repository:

```properties
targetServiceId=my-service
targetLocation=us-east4
```

Then click the run icon next to `CloudSqlEndToEndTest`. The results show up in the test tree of the
**Run** window.

If the test tables do not exist yet, create them once from the terminal with
`RUN_TESTS=false ./firebase-sql/run_cloud_tests.sh`, with `FIREBASE_SQL_SERVICE_ID` and
`FIREBASE_SQL_LOCATION` set.

### Run the tests on CI

The **Instrumentation Tests (:firebase-sql)** job of
[`ci_integration_tests.yml`](../.github/workflows/ci_integration_tests.yml)
runs `deviceCheck` for every pull request that affects this module, and after every merge to
`main`. This module enables `testLab`, so `deviceCheck` runs `CloudSqlEndToEndTest` on a Firebase
Test Lab device. Pull requests from forks skip the job, because they cannot read the secrets. The
project comes from the `INTEG_TESTS_GOOGLE_SERVICES` secret, and the service from the
`FIREBASE_SQL_SERVICE_ID` and `FIREBASE_SQL_LOCATION` secrets, which the job passes as the
`targetServiceId` and `targetLocation` Gradle properties.

CI does not create the test tables. When a change adds to `src/androidTest/sql/`, apply it to the
database of the CI service with `RUN_TESTS=false ./firebase-sql/run_cloud_tests.sh`, so that CI
passes.
