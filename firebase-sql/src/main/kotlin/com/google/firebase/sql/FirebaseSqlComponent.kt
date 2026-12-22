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

import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.interop.InteropAppCheckTokenProvider
import com.google.firebase.auth.internal.InternalAuthProvider
import com.google.firebase.inject.Deferred
import com.google.firebase.sql.core.ALREADY_INITIALIZED_CODE
import com.google.firebase.sql.core.OkHttpNetworkClient
import com.google.firebase.sql.core.OperationsExecutor
import com.google.firebase.sql.core.newOkHttpClient
import com.google.firebase.sql.core.requireNotReservedHeader
import com.google.firebase.sql.core.requireValidHeader
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Creates and caches the [FirebaseSql] instances of one [FirebaseApp], each with the settings of
 * the call that created it, and closes them when that app is deleted.
 *
 * Every instance uses the project ID and the Firebase Authentication and Firebase App Check
 * providers of that app, and the instances share one [OkHttpClient], so that they share its threads
 * and connections.
 *
 * @param blockingDispatcher Looks up the token providers of the instances, which can read the disk,
 *   and shuts down the [OkHttpClient] after the app is deleted.
 * @param nonBlockingDispatcher Runs the token requests of the instances.
 */
internal class FirebaseSqlComponent(
  private val app: FirebaseApp,
  private val authDeferred: Deferred<InternalAuthProvider>,
  private val appCheckDeferred: Deferred<InteropAppCheckTokenProvider>,
  private val blockingDispatcher: CoroutineDispatcher,
  private val nonBlockingDispatcher: CoroutineDispatcher,
) {

  init {
    app.addLifecycleEventListener { _, _ -> close() }
  }

  /**
   * The key of a cached instance, with its text fields in lowercase, so that configs that name the
   * same service and schema in different ways or cases share an instance.
   */
  private data class FirebaseSqlInstanceKey(
    val appName: String,
    val schemaName: String?,
    val restUrl: HttpUrl,
  )

  private sealed interface State {
    /**
     * The app is alive. [instances] are the cached instances, and [okHttpClient] is the client that
     * they share, which is created with the first instance.
     */
    data class Open(
      val instances: Map<FirebaseSqlInstanceKey, FirebaseSqlImpl>,
      val okHttpClient: OkHttpClient?,
    ) : State

    /**
     * The app was deleted, and [instances] are the instances that it had. [shutdownJob] waits for
     * their requests to end, and then shuts down their [OkHttpClient].
     */
    data class Closing(val instances: List<FirebaseSqlImpl>, val shutdownJob: Job) : State

    /** The app was deleted, and the threads and the connections of its instances are released. */
    data object Closed : State
  }

  private val state =
    MutableStateFlow<State>(State.Open(instances = emptyMap(), okHttpClient = null))

  /**
   * The client with which every instance sends its requests, or `null` before the first instance
   * and after the app is deleted. Tests read it.
   */
  internal val okHttpClient: OkHttpClient?
    get() = (state.value as? State.Open)?.okHttpClient

  /**
   * The job that shuts down the client after the app is deleted, or `null` before that, and once it
   * has completed. Tests wait for it.
   */
  internal val shutdownJob: Job?
    get() = (state.value as? State.Closing)?.shutdownJob

  /**
   * Returns the instance for the given [config], and creates it with [settings] on the first call.
   *
   * The project ID of the service is always the one in the options of the [app]. Configs that
   * resolve to the same URL and schema, ignoring case, give the same instance, for example a config
   * without a host and a config with the production host. The instance keeps the schema and the URL
   * of the config that created it, and its settings, which never change:
   * - Without an instance, the call creates one with [settings], or with `FirebaseSqlSettings()`
   *   when [settings] is `null`.
   * - With an instance, `null` settings return it as it is, whatever its settings, and equal
   *   settings return it too. Other settings throw, and the instance keeps its settings.
   *
   * The headers of [settings] are checked first, so that an invalid header throws its own error
   * whether or not an instance exists, and creates nothing. Then the cache is checked, and the new
   * instance is added to it, in one atomic step: the compare-and-set of the [state]. When two calls
   * with different settings race, one adds its instance, and the other finds that instance in its
   * next iteration, and throws.
   *
   * @throws FirebaseSqlException With the category `CLIENT` and the code `RESERVED_HEADER` when
   *   [settings] has a header that the SDK reserves, or with the code `ALREADY_INITIALIZED` when
   *   the instance exists with settings that are not equal to [settings].
   * @throws IllegalArgumentException When [settings] has a header that HTTP does not allow, when
   *   the config does not name a valid service, or has an empty schema name, or when the options of
   *   the [app] have no project ID.
   * @throws IllegalStateException When the [app] was deleted.
   */
  fun get(config: ServiceConfig, settings: FirebaseSqlSettings? = null): FirebaseSqlImpl {
    settings?.let { requireValidHeaders(it) }
    val schemaName = config.schemaName
    require(schemaName == null || schemaName.isNotEmpty()) {
      "ServiceConfig.schemaName must not be empty; use null to send no schema header"
    }
    val projectId = projectIdOfApp()
    val restUrl = serviceUrlOf(config, projectId)
    val keyUrl =
      serviceUrlOf(
        config.copy(
          serviceId = config.serviceId.lowercase(Locale.ROOT),
          location = config.location.lowercase(Locale.ROOT),
        ),
        projectId.lowercase(Locale.ROOT),
      )
    val key =
      FirebaseSqlInstanceKey(
        app.name.lowercase(Locale.ROOT),
        schemaName?.lowercase(Locale.ROOT),
        keyUrl,
      )

    while (true) {
      val current = state.value
      check(current is State.Open) { "FirebaseApp has been deleted" }
      // The cached instance keeps the schema and the URL of its config, and its settings.
      current.instances[key]?.let { cached ->
        if (settings != null && settings != cached.settings) {
          throw alreadyInitializedError(cached.settings, settings)
        }
        return cached
      }

      val okHttpClient = current.okHttpClient ?: newOkHttpClient()
      val newInstance =
        newInstance(config, settings ?: FirebaseSqlSettings(), restUrl, okHttpClient)
      val newState = State.Open(current.instances + (key to newInstance), okHttpClient)
      if (state.compareAndSet(current, newState)) {
        return newInstance
      }
      // Another call changed the state first, so the new instance was never returned: it is
      // terminated, and the next iteration sees the change, for example the instance that another
      // call created, maybe with other settings. A client created for it needs no shutdown: before
      // its first call, it has no threads and no connections.
      newInstance.terminate()
    }
  }

  private fun newInstance(
    config: ServiceConfig,
    settings: FirebaseSqlSettings,
    restUrl: HttpUrl,
    okHttpClient: OkHttpClient,
  ): FirebaseSqlImpl {
    val executor =
      OperationsExecutor(
        // Without a schema, no Accept-Profile or Content-Profile header is sent.
        schemaName = config.schemaName,
        serviceUrl = restUrl,
        authDeferred = authDeferred,
        appCheckDeferred = appCheckDeferred,
        networkClient = OkHttpNetworkClient(okHttpClient),
        // The settings never change, so every request sends the same headers.
        headers = settings.headers,
        appId = app.options.applicationId,
        blockingDispatcher = blockingDispatcher,
        nonBlockingDispatcher = nonBlockingDispatcher,
      )
    return FirebaseSqlImpl(this, app, config.schemaName, restUrl.toString(), settings, executor)
  }

  /**
   * Removes [instance] from the cache, so that [get] creates another instance for its config, with
   * the settings of that call.
   */
  fun remove(instance: FirebaseSqlImpl) {
    state.update { current ->
      if (current !is State.Open) return@update current
      val keys = current.instances.filterValues { it === instance }.keys
      check(keys.size <= 1) {
        "internal error: FirebaseSql instance $instance maps to ${keys.size} keys, but expected at " +
          "most 1"
      }
      if (keys.isEmpty()) current else current.copy(instances = current.instances - keys.single())
    }
  }

  /**
   * Terminates the instances, and returns once the shutdown of their client has started. Every call
   * does both, so that calls on several threads all return in the same state.
   */
  private fun close() {
    while (true) {
      val open =
        when (val current = state.value) {
          is State.Open -> current
          is State.Closing -> {
            for (instance in current.instances) {
              instance.terminate()
            }
            current.shutdownJob.start()
            return
          }
          State.Closed -> return
        }

      val instances = open.instances.values.toList()
      val okHttpClient = open.okHttpClient
      if (instances.isEmpty() && okHttpClient == null) {
        state.compareAndSet(open, State.Closed)
        continue
      }

      // Once the requests of the instances have ended, the threads and the connections of the
      // client are released in the background, because closing a connection can write to the
      // network.
      @OptIn(DelicateCoroutinesApi::class)
      val shutdownJob =
        GlobalScope.launch(blockingDispatcher, start = CoroutineStart.LAZY) {
          for (instance in instances) {
            instance.suspendingTerminate()
          }
          if (okHttpClient != null) {
            okHttpClient.dispatcher.executorService.shutdown()
            okHttpClient.connectionPool.evictAll()
          }
        }
      val onCompletion = shutdownJob.invokeOnCompletion { state.value = State.Closed }
      if (!state.compareAndSet(open, State.Closing(instances, shutdownJob))) {
        // Another call changed the state first, so this job never starts.
        onCompletion.dispose()
        shutdownJob.cancel()
      }
    }
  }

  /**
   * Returns the project ID in the options of the [app], which names the project of every service
   * that the instances of this component send their requests to.
   *
   * @throws IllegalArgumentException When the options have no project ID, or a blank one.
   */
  private fun projectIdOfApp(): String {
    val projectId = app.options.projectId
    require(!projectId.isNullOrBlank()) {
      "The FirebaseOptions of the FirebaseApp named '${app.name}' must have a project ID, but " +
        "FirebaseOptions.projectId is ${projectId?.let { "'$it'" }}; add the project ID to " +
        "google-services.json, or set it with FirebaseOptions.Builder.setProjectId()"
    }
    return projectId
  }
}

/**
 * Checks the headers of [settings] like `setHeader()` checks the header of a request, so that no
 * instance has a header that the SDK reserves, or that OkHttp would reject on every request.
 *
 * @throws FirebaseSqlException With the category `CLIENT` and the code `RESERVED_HEADER` if a
 *   header is reserved.
 * @throws IllegalArgumentException If HTTP does not allow the name or the value of a header, with
 *   the message of OkHttp.
 */
private fun requireValidHeaders(settings: FirebaseSqlSettings) {
  // Settings without headers, such as FirebaseSqlSettings(), have nothing to check.
  if (settings.headers.isEmpty()) return
  // One builder for all the headers: the check runs on every call of getInstance(), also when it
  // returns a cached instance.
  val builder = Headers.Builder()
  for ((name, value) in settings.headers) {
    requireNotReservedHeader(name)
    requireValidHeader(name, value, builder)
  }
}

/**
 * Returns the error of a call whose [requested] settings are not equal to the [existing] settings
 * of the instance: a [FirebaseSqlException] with the category `CLIENT` and the code
 * `ALREADY_INITIALIZED`, whose message names the headers that differ, in order, without their
 * values, which can be secrets.
 */
private fun alreadyInitializedError(
  existing: FirebaseSqlSettings,
  requested: FirebaseSqlSettings,
): FirebaseSqlException {
  // The names that only one of the settings has, or that have another value, compared exactly,
  // like the settings.
  val differentHeaders =
    (existing.headers.keys + requested.headers.keys)
      .filter { existing.headers[it] != requested.headers[it] }
      .sorted()
  return FirebaseSqlException(
    "A FirebaseSql instance for this app and config already exists with other settings; these " +
      "headers differ: ${differentHeaders.joinToString(", ")}. Pass the same settings, pass null " +
      "settings to get the instance as it is, or call terminate() on the instance first to " +
      "create it again with these settings.",
    FirebaseSqlExceptionCategory.CLIENT,
    code = ALREADY_INITIALIZED_CODE,
  )
}

/** The host of the production service. */
private const val PROD_HOST = "firebasedataconnect.googleapis.com"

/**
 * Returns the URL of the service that the [config] names in the project [projectId]:
 * `<scheme>://<host>[:<port>]` followed by
 * `/v1/projects/<projectId>/locations/<location>/services/<serviceId>/postgrest`.
 *
 * - Without a host, the production host is used. OkHttp parses `<scheme>://<host>`, and the host
 *   must give only a host name or an IP address, with an optional port.
 * - The scheme is `http` when [ServiceConfig.sslEnabled] is `false`, and `https` otherwise. `http`
 *   is not allowed with the production host, because it would send the tokens in plain text.
 * - The port, when set, replaces the port of the host.
 *
 * Each ID is percent-encoded as one path segment.
 *
 * @throws IllegalArgumentException When the config does not name a valid service, or turns SSL off
 *   for the production host.
 */
internal fun serviceUrlOf(config: ServiceConfig, projectId: String): HttpUrl {
  require(config.serviceId.isNotEmpty()) { "ServiceConfig.serviceId must not be empty" }
  require(config.location.isNotEmpty()) { "ServiceConfig.location must not be empty" }

  val host = config.host ?: PROD_HOST
  require(host.isNotEmpty()) {
    "ServiceConfig.host must not be empty; use null for the production host"
  }
  val scheme = if (config.sslEnabled == false) "http" else "https"
  // OkHttp parses the host and its port. The parsed URL must have nothing else, because a URL
  // parser reads a scheme in the host as a host: `https://my.proxy` would be the host `https`.
  val base =
    "$scheme://$host".toHttpUrlOrNull()?.takeIf {
      it.encodedPath == "/" &&
        it.query == null &&
        it.fragment == null &&
        it.username.isEmpty() &&
        it.password.isEmpty()
    }
  requireNotNull(base) {
    "ServiceConfig.host must be a host name or an IP address with an optional port, for " +
      "example $PROD_HOST or 10.0.2.2:9399, without a scheme, a path, a query, or a fragment, " +
      "but is '$host'; ServiceConfig.sslEnabled chooses between https and http"
  }
  // OkHttp gives the host in lowercase. A trailing dot names the same host.
  require(config.sslEnabled != false || base.host.removeSuffix(".") != PROD_HOST) {
    "ServiceConfig.sslEnabled must not be false for the production host $PROD_HOST, because " +
      "http would send the Firebase Authentication and Firebase App Check tokens in plain text; " +
      "turn SSL off only for a local server, and set ServiceConfig.host to its address"
  }

  // The backend serves the tables and functions of a service under its `postgrest` path.
  val builder = base.newBuilder()
  // OkHttp rejects a port that is not from 1 to 65535 with an IllegalArgumentException.
  config.port?.let { builder.port(it) }
  // addPathSegment() replaces the empty path segment of the base URL.
  return builder
    .addPathSegment("v1")
    .addPathSegment("projects")
    .addPathSegment(projectId)
    .addPathSegment("locations")
    .addPathSegment(config.location)
    .addPathSegment("services")
    .addPathSegment(config.serviceId)
    .addPathSegment("postgrest")
    .build()
}
