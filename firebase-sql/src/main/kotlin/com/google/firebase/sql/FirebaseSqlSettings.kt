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

/**
 * The settings of a [FirebaseSql] instance: the custom [headers] that every request of the instance
 * sends.
 *
 * Pass the settings to [FirebaseSql.getInstance] or `Firebase.sql()` when the app gets the instance
 * for the first time, for example where the app starts. They are fixed for the life of the
 * instance: it keeps the settings that created it until it is terminated, whatever the later calls
 * for the same app and config pass.
 * - A call without settings returns the instance, whatever its settings, so the other parts of the
 *   app can get it without knowing them.
 * - A call with equal settings returns the instance, so code that runs again, such as `onCreate()`
 *   after a rotation, can pass the same settings safely.
 * - A call with other settings throws a [FirebaseSqlException] with the category `CLIENT` and the
 *   code `ALREADY_INITIALIZED`, and the instance keeps its settings. The message of the error names
 *   the headers that differ, without their values. To use other settings, call
 *   [FirebaseSql.terminate] on the instance first: the next call creates a new instance with them.
 *
 * Two settings are equal when their headers are equal: the same names, in the same case, with the
 * same values, character for character, in any order. `FirebaseSqlSettings()`, without headers,
 * counts as settings too, not as the absence of settings: it is equal to the settings of an
 * instance that was created without settings, and not equal to the settings of an instance with
 * headers.
 *
 * A header that a request sets wins over the header with the same name here: a header set with
 * `setHeader()`, and the `Accept` header that the SDK computes for a request, for example for
 * `single()`. `Prefer` is merged instead: its preferences here are added after those of the
 * request, which the SDK computes, for example for a count, or which `setHeader()` sets, so that
 * the preferences of the request win. When a request is sent, the header names are compared
 * ignoring case, as HTTP does, so two names here that differ only in case give one header, with the
 * value of the last one.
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
 * // GET /products?select=* with the header X-App-Client: android
 * val products = sql.from("products").select().execute().decodeList<Product>()
 *
 * // Elsewhere: no settings, so the instance comes back as it is, with its header.
 * val same =
 *   FirebaseSql.getInstance(ServiceConfig(serviceId = "my-service", location = "us-central1"))
 * ```
 *
 * **Example: get the instance unless another part of the app created it with other settings**
 *
 * ```kotlin
 * val config = ServiceConfig(serviceId = "my-service", location = "us-central1")
 * val sql =
 *   try {
 *     Firebase.sql(config, FirebaseSqlSettings(headers = mapOf("X-App-Client" to "android")))
 *   } catch (e: FirebaseSqlException) {
 *     if (e.code != "ALREADY_INITIALIZED") throw e
 *     Log.w("Products", "The instance already exists with other settings", e)
 *     Firebase.sql(config)
 *   }
 * ```
 *
 * @param headers The custom headers, by name. The map is copied, so later changes to it have no
 *   effect. `Authorization`, `X-Firebase-Auth-Impersonate`, the headers that the SDK sets itself,
 *   and the headers that Firebase reserves are not allowed, in any case: the tokens
 *   (`x-firebase-auth-token` and `X-Firebase-AppCheck`), the schema (`Accept-Profile` and
 *   `Content-Profile`), the versions and the app ID (`x-goog-api-client`, `x-client-version`, and
 *   `x-firebase-gmpid`), `X-Retry-Count`, the routing headers (`x-firebase-sqlconnect-affinity` and
 *   `x-goog-request-params`), and the heartbeat headers (`x-firebase-client` and
 *   `x-firebase-client-log-type`). Choose the schema with [ServiceConfig.schemaName]. Nor are the
 *   names and the values that HTTP does not allow: an empty name, a name with a space or a
 *   character outside visible ASCII, or a value with a line break or a character outside ASCII,
 *   such as an accented letter. [FirebaseSql.getInstance] and `Firebase.sql()` check the headers
 *   before they look for the instance, and throw for these.
 */
public class FirebaseSqlSettings(headers: Map<String, String> = emptyMap()) {

  /**
   * The custom headers that every request of the instance sends, by name: a copy of the map that
   * the settings were created with, in its order. Empty by default.
   */
  public val headers: Map<String, String> = headers.toMap()

  /**
   * Compares these settings with another object.
   *
   * The comparison is exact: header names are case-sensitive here, even though HTTP compares them
   * ignoring case, and values are compared character for character, with their whitespace.
   *
   * @param other The object to compare with these settings.
   * @return `true` if, and only if, [other] is a [FirebaseSqlSettings] whose headers have the same
   *   names, in the same case, with the same values, in any order.
   */
  override fun equals(other: Any?): Boolean =
    other is FirebaseSqlSettings && other.headers == headers

  /** Returns a hash code of the headers, consistent with [equals]. */
  override fun hashCode(): Int = headers.hashCode()

  /**
   * Returns a text with the names of the headers, without their values, which can be secrets, for
   * debugging. Its format can change.
   */
  override fun toString(): String = "FirebaseSqlSettings(headerNames=${headers.keys})"
}

/**
 * Returns a copy of these settings, with the given properties changed.
 *
 * [FirebaseSql.getInstance] checks the copy like any other settings.
 *
 * **Example: the settings of the app, with one more header**
 *
 * ```kotlin
 * val settings = FirebaseSqlSettings(headers = mapOf("X-App-Client" to "android"))
 * val debugSettings = settings.copy(headers = settings.headers + ("X-Debug" to "1"))
 * ```
 *
 * @param headers The [FirebaseSqlSettings.headers] of the copy.
 * @return Settings with the given properties, and with the properties of these settings for the
 *   others.
 */
public fun FirebaseSqlSettings.copy(
  headers: Map<String, String> = this.headers
): FirebaseSqlSettings = FirebaseSqlSettings(headers = headers)
