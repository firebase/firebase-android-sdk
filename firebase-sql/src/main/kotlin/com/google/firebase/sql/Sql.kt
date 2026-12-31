/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.firebase.sql

import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp

/**
 * Returns the [FirebaseSql] instance of the default [FirebaseApp] for the given [config], and
 * creates it with the given [settings] on the first call.
 *
 * It is a shorthand for [FirebaseSql.getInstance], which describes how the instances are cached,
 * and how [settings] are compared with the settings of an open instance: `null` returns the
 * instance as it is, equal settings return it too, and other settings throw a
 * [FirebaseSqlException] with the code `ALREADY_INITIALIZED`. The settings of an instance are fixed
 * for its life. See [FirebaseSqlSettings].
 *
 * **Example: the production service**
 *
 * ```kotlin
 * val sql = Firebase.sql(ServiceConfig(serviceId = "my-service", location = "us-central1"))
 * ```
 *
 * **Example: send a custom header with every request**
 *
 * ```kotlin
 * val sql =
 *   Firebase.sql(
 *     ServiceConfig(serviceId = "my-service", location = "us-central1"),
 *     FirebaseSqlSettings(headers = mapOf("X-App-Client" to "android")),
 *   )
 *
 * // Elsewhere: no settings, so the instance comes back as it is, with its header.
 * val same = Firebase.sql(ServiceConfig(serviceId = "my-service", location = "us-central1"))
 * ```
 *
 * @param config The service, and how to send it the requests. See [ServiceConfig].
 * @param settings The settings of the instance, or `null`, the default, to get the instance as it
 *   is, or to create it with `FirebaseSqlSettings()` when there is none. See [FirebaseSqlSettings].
 * @return The cached instance for this config, or a new instance.
 * @throws FirebaseSqlException With the category `CLIENT` and the code `RESERVED_HEADER` if
 *   [settings] has a header that the SDK reserves, or with the code `ALREADY_INITIALIZED` if the
 *   open instance for this config has settings that are not equal to [settings].
 * @throws IllegalArgumentException When a property of [config] breaks the constraint that
 *   [ServiceConfig] documents for it, when [settings] has a header name or value that HTTP does not
 *   allow, or when the options of the default app have no project ID.
 * @throws IllegalStateException When the default [FirebaseApp] is not initialized, or was deleted.
 */
public fun Firebase.sql(config: ServiceConfig, settings: FirebaseSqlSettings? = null): FirebaseSql =
  FirebaseSql.getInstance(config, settings)

/**
 * Returns the [FirebaseSql] instance of [app] for the given [config], and creates it with the given
 * [settings] on the first call.
 *
 * It is a shorthand for [FirebaseSql.getInstance], which describes how the instances are cached,
 * and how [settings] are compared with the settings of an open instance: `null` returns the
 * instance as it is, equal settings return it too, and other settings throw a
 * [FirebaseSqlException] with the code `ALREADY_INITIALIZED`. The settings of an instance are fixed
 * for its life. See [FirebaseSqlSettings].
 *
 * **Example: an app other than the default app**
 *
 * ```kotlin
 * val otherSql =
 *   Firebase.sql(otherApp, ServiceConfig(serviceId = "my-service", location = "us-central1"))
 * ```
 *
 * **Example: send a custom header with every request of an app other than the default app**
 *
 * ```kotlin
 * val otherSql =
 *   Firebase.sql(
 *     otherApp,
 *     ServiceConfig(serviceId = "my-service", location = "us-central1"),
 *     FirebaseSqlSettings(headers = mapOf("X-App-Client" to "android")),
 *   )
 * ```
 *
 * @param app The app whose project ID and tokens the instance uses.
 * @param config The service, and how to send it the requests. See [ServiceConfig].
 * @param settings The settings of the instance, or `null`, the default, to get the instance as it
 *   is, or to create it with `FirebaseSqlSettings()` when there is none. See [FirebaseSqlSettings].
 * @return The cached instance for this app and this config, or a new instance.
 * @throws FirebaseSqlException With the category `CLIENT` and the code `RESERVED_HEADER` if
 *   [settings] has a header that the SDK reserves, or with the code `ALREADY_INITIALIZED` if the
 *   open instance for this app and config has settings that are not equal to [settings].
 * @throws IllegalArgumentException When a property of [config] breaks the constraint that
 *   [ServiceConfig] documents for it, when [settings] has a header name or value that HTTP does not
 *   allow, or when the options of [app] have no project ID.
 * @throws IllegalStateException When [app] was deleted.
 */
public fun Firebase.sql(
  app: FirebaseApp,
  config: ServiceConfig,
  settings: FirebaseSqlSettings? = null,
): FirebaseSql = FirebaseSql.getInstance(app, config, settings)
