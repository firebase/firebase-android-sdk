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

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.interop.InteropAppCheckTokenProvider
import com.google.firebase.auth.internal.InternalAuthProvider
import com.google.firebase.inject.Deferred
import com.google.firebase.platforminfo.UserAgentPublisher
import com.google.firebase.sql.builders.OperationBuilderImpl
import com.google.firebase.sql.core.QueryRequest
import com.google.firebase.sql.core.RESERVED_HEADERS
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Tests how [FirebaseSql] instances are created, cached, validated, and terminated, how the
 * settings of a call are compared with the settings of the instance, the headers that the instances
 * send, and the URLs that their requests go to.
 *
 * Robolectric provides the Android `Context` that [FirebaseApp] needs.
 */
@RunWith(RobolectricTestRunner::class)
class FirebaseSqlTest {

  private lateinit var app: FirebaseApp
  private lateinit var component: FirebaseSqlComponent

  @Before
  fun setUp() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    FirebaseApp.clearInstancesForTest()

    val options =
      FirebaseOptions.Builder()
        .setProjectId("sql-test-project")
        .setApplicationId("1:1234567890:android:321abc")
        .setApiKey("fake-api-key")
        .build()

    app = FirebaseApp.initializeApp(context, options)
    val dummyAuth = Deferred<InternalAuthProvider> { handler -> handler.handle { null } }
    val dummyAppCheck =
      Deferred<InteropAppCheckTokenProvider> { handler -> handler.handle { null } }

    component =
      FirebaseSqlComponent(app, dummyAuth, dummyAppCheck, Dispatchers.IO, Dispatchers.Default)
  }

  @After
  fun tearDown() {
    FirebaseApp.clearInstancesForTest()
  }

  // --- Defaults and the URL of the service ---

  @Test
  fun theInstanceHasTheSchemaAndTheUrlOfItsConfig() {
    val fsql = component.get(ServiceConfig(serviceId = SERVICE_ID, location = LOCATION))

    // Without a host and a schema: the production host, and the default schema of the service.
    assertThat(fsql.schemaName).isNull()
    assertThat(fsql.restUrl)
      .isEqualTo(
        "https://firebasedataconnect.googleapis.com/v1/projects/sql-test-project/locations/$LOCATION/" +
          "services/$SERVICE_ID/postgrest"
      )
  }

  @Test
  fun theUrlOfTheInstanceHasTheSchemeTheHostAndThePortOfItsConfig() {
    val fsql =
      component.get(
        config(host = "10.0.2.2", port = 9399, sslEnabled = false, schemaName = "inventory")
      )

    assertThat(fsql.schemaName).isEqualTo("inventory")
    assertThat(fsql.restUrl)
      .isEqualTo(
        "http://10.0.2.2:9399/v1/projects/sql-test-project/locations/$LOCATION/services/$SERVICE_ID/" +
          "postgrest"
      )
  }

  @Test
  fun theDefaultsNameTheProductionService() {
    val url = serviceUrlOf(ServiceConfig(serviceId = SERVICE_ID, location = LOCATION), PROJECT)

    assertThat(url.toString()).isEqualTo("https://firebasedataconnect.googleapis.com$PATH")
  }

  @Test
  fun theHostThePortAndSslGiveTheBaseUrl() {
    val baseUrls =
      mapOf(
        config(host = "127.0.0.1", port = 9399, sslEnabled = null) to "https://127.0.0.1:9399",
        config(host = "127.0.0.1", port = 9399, sslEnabled = false) to "http://127.0.0.1:9399",
        config(host = "127.0.0.1:9399", sslEnabled = true) to "https://127.0.0.1:9399",
        config(host = "localhost", sslEnabled = false) to "http://localhost",
        // Host names are case-insensitive, so the URL has them in lowercase.
        config(host = "Emulator.Local:8080", sslEnabled = null) to "https://emulator.local:8080",
        config(host = "[::1]", port = 9399, sslEnabled = null) to "https://[::1]:9399",
        config(host = "[::1]:9399", sslEnabled = false) to "http://[::1]:9399",
        config(host = null, port = 8443, sslEnabled = null) to
          "https://firebasedataconnect.googleapis.com:8443",
        // The port replaces the port of the host.
        config(host = "127.0.0.1:8080", port = 9399, sslEnabled = false) to "http://127.0.0.1:9399",
      )

    for ((config, baseUrl) in baseUrls) {
      assertWithMessage("$config")
        .that(serviceUrlOf(config, PROJECT).toString())
        .isEqualTo("$baseUrl$PATH")
    }
  }

  @Test
  fun sslCannotBeTurnedOffForTheProductionHost() {
    // http would send the Firebase Authentication and Firebase App Check tokens in plain text.
    val configs =
      listOf(
        config(host = null, sslEnabled = false),
        config(host = null, port = 8080, sslEnabled = false),
        config(host = "FirebaseDataConnect.googleapis.com", sslEnabled = false),
        config(host = "firebasedataconnect.googleapis.com.:80", sslEnabled = false),
      )

    for (config in configs) {
      val error =
        assertThrows("$config", IllegalArgumentException::class.java) {
          serviceUrlOf(config, PROJECT)
        }
      assertWithMessage("$config")
        .that(error)
        .hasMessageThat()
        .contains("must not be false for the production host")
    }
  }

  @Test
  fun theIdsAreEncodedAsPathSegments() {
    val config = ServiceConfig(serviceId = "my service", location = "us/central1")

    val url = serviceUrlOf(config, "my project")

    assertThat(url.pathSegments)
      .containsExactly(
        "v1",
        "projects",
        "my project",
        "locations",
        "us/central1",
        "services",
        "my service",
        "postgrest",
      )
      .inOrder()
  }

  // --- Caching ---

  @Test
  fun configsThatNameTheSameServiceShareAnInstance() {
    // An unset property and its default value give the same instance.
    val base = ServiceConfig(serviceId = SERVICE_ID, location = LOCATION)
    val instance = component.get(base)
    val equivalents =
      listOf(
        base.copy(sslEnabled = true),
        base.copy(host = "firebasedataconnect.googleapis.com"),
        base.copy(host = "FirebaseDataConnect.googleapis.com"),
        base.copy(port = 443),
        base.copy(),
      )

    for (equivalent in equivalents) {
      assertWithMessage("$equivalent").that(component.get(equivalent)).isSameInstanceAs(instance)
    }
  }

  @Test
  fun instanceCacheKeyIsCaseInsensitive() {
    val base =
      ServiceConfig(
        serviceId = "My-Service",
        location = "US-Central1",
        schemaName = "Inventory",
        host = "Custom.Example.Com",
      )
    val instance = component.get(base)
    val equivalents =
      listOf(
        base.copy(serviceId = "my-service"),
        base.copy(serviceId = "MY-SERVICE"),
        base.copy(location = "us-central1"),
        base.copy(schemaName = "inventory"),
        base.copy(schemaName = "INVENTORY"),
        base.copy(host = "custom.example.com"),
        ServiceConfig(
          serviceId = "my-service",
          location = "us-central1",
          schemaName = "inventory",
          host = "custom.example.com",
        ),
      )

    for (equivalent in equivalents) {
      assertWithMessage("$equivalent").that(component.get(equivalent)).isSameInstanceAs(instance)
    }
    // The instance keeps the schema and the URL of the config that created it. OkHttp gives the
    // host in lowercase.
    assertThat(instance.schemaName).isEqualTo("Inventory")
    assertThat(instance.restUrl)
      .isEqualTo(
        "https://custom.example.com/v1/projects/sql-test-project/locations/US-Central1/services/" +
          "My-Service/postgrest"
      )
  }

  @Test
  fun configsThatDifferGiveDifferentInstances() {
    val instance = component.get(config())
    val others =
      mapOf(
        "schemaName" to config(schemaName = "other_schema"),
        "host" to config(host = "other.url"),
        "port" to config(port = 8080),
        "sslEnabled" to config(sslEnabled = true),
        "location" to config(location = "europe-west1"),
        "serviceId" to config(serviceId = "other-service"),
      )

    for ((property, other) in others) {
      assertWithMessage(property).that(component.get(other)).isNotSameInstanceAs(instance)
    }
  }

  @Test
  fun theCachedInstanceKeepsItsSettings() =
    runBlocking<Unit> {
      // The settings are not part of the config, so a later call with an equal config and no
      // settings gets the instance with the settings that created it.
      withServer { server, host ->
        val instance = component.get(config(host = host), FirebaseSqlSettings(CUSTOM))

        val cached = component.get(config(host = host))
        cached.from("t").select().execute()

        assertThat(cached).isSameInstanceAs(instance)
        assertThat(cached.settings).isEqualTo(FirebaseSqlSettings(CUSTOM))
        assertThat(server.takeRequestOrFail().getHeader("X-Custom")).isEqualTo("1")
      }
    }

  // --- terminate() ---

  @Test
  fun aTerminatedInstanceCannotStartARequest() {
    val fsql = FirebaseSql.getInstance(app, config())

    fsql.terminate()

    val errors =
      listOf(
        assertThrows(FirebaseSqlException::class.java) { fsql.from("products") },
        assertThrows(FirebaseSqlException::class.java) { fsql.rpc("my_function") },
        assertThrows(FirebaseSqlException::class.java) {
          fsql.rpc("my_function", mapOf("a" to 1), method = RpcMethod.GET)
        },
      )
    for (error in errors) {
      assertTerminatedError(error)
    }
  }

  @Test
  fun theBuildersOfATerminatedInstanceCannotBeExecuted() =
    runBlocking<Unit> {
      withServer { server, host ->
        val fsql = FirebaseSql.getInstance(app, config(host = host))
        // Builders of each kind, created before terminate().
        val builders =
          mapOf(
            "select" to fsql.from("products").select(),
            "insert" to fsql.from("products").insert(mapOf("id" to 1)),
            "update" to fsql.from("products").update(mapOf("name" to "x")).eq("id", 1),
            "delete" to fsql.from("products").delete().eq("id", 1),
            "rpc" to fsql.rpc("my_function"),
            "retry" to fsql.from("products").select().retry(false),
          )

        fsql.terminate()

        for ((kind, builder) in builders) {
          val error =
            assertThrows(kind, FirebaseSqlException::class.java) {
              runBlocking { builder.execute() }
            }
          assertTerminatedError(error, kind)
        }
        assertThat(server.requestCount).isEqualTo(0)
      }
    }

  @Test
  fun aBuilderThatWorkedStopsWorkingAfterTerminate() =
    runBlocking<Unit> {
      withServer { server, host ->
        val fsql = FirebaseSql.getInstance(app, config(host = host))
        val query = fsql.from("products").select()
        assertThat(query.execute().data).isEqualTo("[]")

        fsql.terminate()

        val error =
          assertThrows(FirebaseSqlException::class.java) { runBlocking { query.execute() } }
        assertTerminatedError(error)
        assertThat(server.requestCount).isEqualTo(1)
      }
    }

  @Test
  fun terminateStopsARequestInFlight() =
    runBlocking<Unit> {
      val server = MockWebServer()
      // The server reads the request and never answers, so the request is in flight when the
      // instance is terminated.
      server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
      server.start()
      try {
        val fsql = component.get(config(host = "${server.hostName}:${server.port}"))
        val result =
          async(Dispatchers.Default) { runCatching { fsql.from("products").select().execute() } }
        server.takeRequestOrFail()

        fsql.terminate()

        assertTerminatedError(withTimeout(5_000) { result.await() }.exceptionOrNull())
      } finally {
        server.shutdown()
      }
    }

  @Test
  fun terminateCanBeCalledTwice() {
    val fsql = FirebaseSql.getInstance(app, config())

    fsql.terminate()
    fsql.terminate()

    assertTerminatedError(assertThrows(FirebaseSqlException::class.java) { fsql.from("products") })
  }

  @Test
  fun getInstanceAfterTerminateReturnsANewInstanceThatWorks() =
    runBlocking<Unit> {
      withServer { server, host ->
        val terminated = FirebaseSql.getInstance(app, config(host = host))
        terminated.terminate()

        val fsql = FirebaseSql.getInstance(app, config(host = host))
        val result = fsql.from("products").select().execute()

        assertThat(fsql).isNotSameInstanceAs(terminated)
        assertThat(result.data).isEqualTo("[]")
        assertThat(server.requestCount).isEqualTo(1)
      }
    }

  @Test
  fun terminatingAnOldInstanceAgainKeepsItsReplacement() {
    val old = FirebaseSql.getInstance(app, config())
    old.terminate()
    val replacement = FirebaseSql.getInstance(app, config())

    // The cache removes an instance by identity, so the replacement is not removed.
    old.terminate()

    assertThat(FirebaseSql.getInstance(app, config())).isSameInstanceAs(replacement)
    replacement.from("products")
  }

  @Test
  fun terminatingAnInstanceDoesNotTerminateTheOthers() =
    runBlocking<Unit> {
      withServer { server, host ->
        val terminated = FirebaseSql.getInstance(app, config(host = host, schemaName = "inventory"))
        val other = FirebaseSql.getInstance(app, config(host = host))

        terminated.terminate()

        val result = other.from("products").select().execute()
        assertThat(result.data).isEqualTo("[]")
        assertThat(server.requestCount).isEqualTo(1)
      }
    }

  @Test
  fun appDeleteTerminatesAllInstances() {
    val instances = listOf("us-east1", "europe-west1").map { component.get(config(location = it)) }
    val queries = instances.map { it.from("products").select() }
    val okHttpClient = component.okHttpClient!!

    // Deleting the app fires the lifecycle listener, which terminates the component and all its
    // instances.
    app.delete()

    for (instance in instances) {
      assertTerminatedError(
        assertThrows(FirebaseSqlException::class.java) { instance.from("products") }
      )
    }
    for (query in queries) {
      assertTerminatedError(
        assertThrows(FirebaseSqlException::class.java) { runBlocking { query.execute() } }
      )
    }
    // Subsequent calls fail because the component is terminated: the app was deleted.
    assertThrows(IllegalStateException::class.java) { component.get(config()) }
    // Once the requests of the instances have ended, the shared client stops its threads.
    runBlocking { component.shutdownJob?.join() }
    assertThat(okHttpClient.dispatcher.executorService.isShutdown).isTrue()
  }

  @Test
  fun appDeleteWithoutInstancesHasNothingToShutDown() {
    app.delete()

    assertThat(component.shutdownJob).isNull()
    assertThrows(IllegalStateException::class.java) { component.get(config()) }
  }

  @Test
  fun concurrentCallsWithTheSameConfigGetOneInstance() =
    runBlocking<Unit> {
      val instances = List(16) { async(Dispatchers.Default) { component.get(config()) } }.awaitAll()

      assertThat(instances.toSet()).hasSize(1)
      // The instances that lost the race were terminated, and the cache kept the one that won.
      assertThat(component.get(config())).isSameInstanceAs(instances.first())
    }

  @Test
  fun theInstancesThatLostTheRaceLeaveNoThreadBehind() =
    runBlocking<Unit> {
      val threadsBefore = Thread.getAllStackTraces().keys

      List(16) { async(Dispatchers.Default) { component.get(config()) } }.awaitAll()

      // Each call that found no client created one, and only the client of the instance that won
      // is kept. A client that sent no request has started no thread and opened no connection, so
      // the dropped clients need no shutdown.
      val newThreads = Thread.getAllStackTraces().keys - threadsBefore
      assertThat(newThreads.map { it.name }.filter { it.startsWith("OkHttp") }).isEmpty()
      assertThat(component.okHttpClient!!.connectionPool.connectionCount()).isEqualTo(0)
    }

  @Test
  fun suspendingTerminateTerminatesTheInstance() =
    runBlocking<Unit> {
      val fsql = component.get(config())

      fsql.suspendingTerminate()

      assertTerminatedError(
        assertThrows(FirebaseSqlException::class.java) { fsql.from("products") }
      )
      assertThat(component.get(config())).isNotSameInstanceAs(fsql)
    }

  @Test
  fun theInstancesShareOneHttpClient() =
    runBlocking<Unit> {
      withServer { server, host ->
        val first = component.get(config(host = host))
        val second = component.get(config(host = host, schemaName = "inventory"))

        first.from("products").select().execute()
        second.from("products").select().execute()

        assertThat(server.takeRequest().sequenceNumber).isEqualTo(0)
        // The second instance reuses the connection of the first one, which its client keeps.
        assertThat(server.takeRequest().sequenceNumber).isEqualTo(1)
      }
    }

  @Test
  fun terminatingAnInstanceKeepsTheSharedClientForTheOthers() =
    runBlocking<Unit> {
      withServer { _, host ->
        val terminated = component.get(config(host = host, schemaName = "inventory"))
        val other = component.get(config(host = host))
        terminated.suspendingTerminate()

        val result = other.from("products").select().execute()

        assertThat(result.data).isEqualTo("[]")
        assertThat(component.okHttpClient!!.dispatcher.executorService.isShutdown).isFalse()
      }
    }

  // --- rpc() ---

  @Test
  fun rpcEncodesAnObjectWithTheSerializerOfItsType() {
    val fsql = component.get(config())
    val limit = PriceLimit(maxPrice = 10.0)

    val post = request(fsql.rpc("products_under", limit))
    val get = request(fsql.rpc("products_under", limit, method = RpcMethod.GET))

    assertThat(post.body.toString()).isEqualTo("""{"max_price":10.0}""")
    assertThat(get.queryParams).containsExactly("max_price" to "10.0")
    assertThat(request(fsql.rpc("products_under", limit, PriceLimit.serializer()))).isEqualTo(post)
  }

  @Test
  fun rpcWithANullObjectSendsNoArguments() {
    val fsql = component.get(config())
    val noLimit: PriceLimit? = null

    assertThat(request(fsql.rpc("products_under", noLimit)).body.toString()).isEqualTo("{}")
    assertThat(request(fsql.rpc("products_under", noLimit, method = RpcMethod.GET)).queryParams)
      .isEmpty()
  }

  @Test
  fun rpcRejectsAnObjectThatIsNotEncodedAsAJsonObject() {
    val fsql = component.get(config())

    assertThrows(IllegalArgumentException::class.java) {
      fsql.rpc("products_under", listOf(PriceLimit(1.0), PriceLimit(2.0)))
    }
  }

  @Test
  fun rpcRejectsAStringOrBytes() {
    val fsql = component.get(config())

    // The rpc extension function encodes them to a JSON string and to a list, so neither is an
    // object of arguments.
    assertThrows(IllegalArgumentException::class.java) { fsql.rpc("echo", "one two") }
    assertThrows(IllegalArgumentException::class.java) { fsql.rpc("store", byteArrayOf(1, 2)) }
  }

  @Test
  fun rpcWithoutArgumentsSendsAnEmptyObject() {
    val fsql = component.get(config())

    assertThat(request(fsql.rpc("my_function")).body.toString()).isEqualTo("{}")
    assertThat(request(fsql.rpc("my_function", emptyMap())))
      .isEqualTo(request(fsql.rpc("my_function")))
  }

  private fun request(builder: Any): QueryRequest = (builder as OperationBuilderImpl).toRequest()

  @Serializable data class PriceLimit(@SerialName("max_price") val maxPrice: Double)

  // --- Settings ---

  @Test
  fun theHeadersOfTheSettingsAreSentWithEveryRequest() =
    runBlocking<Unit> {
      withServer { server, host ->
        val fsql =
          component.get(
            config(host = host, schemaName = "inventory"),
            FirebaseSqlSettings(mapOf("X-Custom-Header" to "custom-value")),
          )

        fsql.from("products").select().execute()
        fsql.rpc("my_function").execute()

        val read = server.takeRequestOrFail()
        val call = server.takeRequestOrFail()
        assertThat(read.path).isEqualTo("/${SERVICE_PATH.joinToString("/")}/products?select=*")
        assertThat(read.getHeader("X-Custom-Header")).isEqualTo("custom-value")
        assertThat(read.getHeader("Accept-Profile")).isEqualTo("inventory")
        assertThat(call.getHeader("X-Custom-Header")).isEqualTo("custom-value")
        assertThat(call.getHeader("Content-Profile")).isEqualTo("inventory")
      }
    }

  @Test
  fun anInstanceCreatedWithoutSettingsSendsNoCustomHeader() =
    runBlocking<Unit> {
      withServer { server, host ->
        // An instance with the same URL in another schema, created with headers, is another
        // instance with its own settings.
        component.get(config(host = host, schemaName = "inventory"), FirebaseSqlSettings(CUSTOM))
        val fsql = component.get(config(host = host))

        fsql.from("products").select().execute()

        assertThat(fsql.settings).isEqualTo(FirebaseSqlSettings())
        assertThat(server.takeRequestOrFail().getHeader("X-Custom")).isNull()
      }
    }

  @Test
  fun equalSettingsReturnTheInstance() =
    runBlocking<Unit> {
      // Code that runs again, such as onCreate() after a rotation, passes equal settings again,
      // also once the instance is in use.
      withServer { server, host ->
        val instance =
          component.get(
            config(host = host),
            FirebaseSqlSettings(mapOf("X-Custom" to "value", "X-Other" to "other")),
          )
        instance.from("products").select().execute()

        // Another map, with the same headers in another order.
        val again =
          component.get(
            config(host = host),
            FirebaseSqlSettings(mapOf("X-Other" to "other", "X-Custom" to "value")),
          )
        again.rpc("my_function").execute()

        assertThat(again).isSameInstanceAs(instance)
        for (request in listOf(server.takeRequestOrFail(), server.takeRequestOrFail())) {
          assertThat(request.getHeader("X-Custom")).isEqualTo("value")
          assertThat(request.getHeader("X-Other")).isEqualTo("other")
        }
      }
    }

  @Test
  fun otherSettingsThrowAndTheInstanceKeepsItsHeaders() =
    runBlocking<Unit> {
      withServer { server, host ->
        val fsql = component.get(config(host = host), FirebaseSqlSettings(mapOf("X-Custom" to "1")))
        val query = fsql.from("products").select()

        val others =
          listOf(
            mapOf("X-Custom" to "2"),
            mapOf("X-Custom" to "1", "X-Other" to "1"),
            mapOf("X-Other" to "1"),
            emptyMap(),
          )
        for (other in others) {
          val error =
            assertThrows("$other", FirebaseSqlException::class.java) {
              component.get(config(host = host), FirebaseSqlSettings(other))
            }
          assertWithMessage("$other").that(error.code).isEqualTo("ALREADY_INITIALIZED")
        }

        // The instance is still cached, with its headers.
        assertThat(component.get(config(host = host))).isSameInstanceAs(fsql)
        assertThat(fsql.settings).isEqualTo(FirebaseSqlSettings(mapOf("X-Custom" to "1")))
        query.execute()
        assertThat(server.takeRequestOrFail().getHeader("X-Custom")).isEqualTo("1")
      }
    }

  @Test
  fun otherSettingsAreAClientErrorWithItsCode() {
    component.get(config(), FirebaseSqlSettings(CUSTOM))

    val error =
      assertThrows(FirebaseSqlException::class.java) {
        component.get(config(), FirebaseSqlSettings(mapOf("X-Custom" to "2")))
      }

    assertThat(error.category).isEqualTo(FirebaseSqlExceptionCategory.CLIENT)
    assertThat(error.code).isEqualTo("ALREADY_INITIALIZED")
    assertThat(error.status).isNull()
  }

  @Test
  fun theErrorOfOtherSettingsNamesTheHeadersThatDifferWithoutTheirValues() {
    component.get(
      config(),
      FirebaseSqlSettings(
        mapOf("X-Debug" to "debug-secret", "X-Same" to "same-secret", "X-App-Client" to "secret-1")
      ),
    )

    val error =
      assertThrows(FirebaseSqlException::class.java) {
        component.get(
          config(),
          FirebaseSqlSettings(
            mapOf(
              "X-Same" to "same-secret",
              "X-App-Client" to "secret-2",
              "X-Extra" to "extra-secret",
            )
          ),
        )
      }

    // The names that only one of the settings has, or that have another value, in order. Not
    // X-Same, which has the same value in both.
    assertThat(error).hasMessageThat().contains("already exists with other settings")
    assertThat(error)
      .hasMessageThat()
      .contains("these headers differ: X-App-Client, X-Debug, X-Extra.")
    assertThat(error).hasMessageThat().contains("terminate()")
    // The values can be secrets.
    assertThat(error).hasMessageThat().doesNotContain("secret")
  }

  @Test
  fun defaultSettingsThrowForAnInstanceWithHeaders() {
    // FirebaseSqlSettings() is settings without headers, not the absence of settings.
    component.get(config(), FirebaseSqlSettings(CUSTOM))

    val error =
      assertThrows(FirebaseSqlException::class.java) {
        component.get(config(), FirebaseSqlSettings())
      }

    assertThat(error.code).isEqualTo("ALREADY_INITIALIZED")
    assertThat(error).hasMessageThat().contains("these headers differ: X-Custom.")
  }

  @Test
  fun settingsWithHeadersThrowForAnInstanceWithTheDefaultSettings() {
    // The reverse of defaultSettingsThrowForAnInstanceWithHeaders: an instance that was created
    // without settings, or with FirebaseSqlSettings(), has the default settings, and keeps them.
    val createdWithoutSettings = component.get(config())
    val createdWithDefaults = component.get(config(schemaName = "inventory"), FirebaseSqlSettings())

    val errors =
      listOf(config(), config(schemaName = "inventory")).map { instanceConfig ->
        assertThrows(FirebaseSqlException::class.java) {
          component.get(instanceConfig, FirebaseSqlSettings(CUSTOM))
        }
      }

    for (error in errors) {
      assertThat(error.code).isEqualTo("ALREADY_INITIALIZED")
      assertThat(error).hasMessageThat().contains("these headers differ: X-Custom.")
    }
    assertThat(createdWithoutSettings.settings).isEqualTo(FirebaseSqlSettings())
    assertThat(createdWithDefaults.settings).isEqualTo(FirebaseSqlSettings())
    assertThat(component.get(config())).isSameInstanceAs(createdWithoutSettings)
    assertThat(component.get(config(schemaName = "inventory")))
      .isSameInstanceAs(createdWithDefaults)
  }

  @Test
  fun defaultSettingsReturnAnInstanceWithTheDefaultSettings() {
    val createdWithoutSettings = component.get(config())
    val createdWithDefaults = component.get(config(schemaName = "inventory"), FirebaseSqlSettings())

    assertThat(component.get(config(), FirebaseSqlSettings()))
      .isSameInstanceAs(createdWithoutSettings)
    assertThat(component.get(config(), FirebaseSqlSettings(emptyMap())))
      .isSameInstanceAs(createdWithoutSettings)
    assertThat(component.get(config(schemaName = "inventory")))
      .isSameInstanceAs(createdWithDefaults)
  }

  @Test
  fun settingsAreComparedExactly() {
    // HTTP ignores the case of the names and the whitespace around the values, but the settings
    // are compared with equals(), which does not.
    component.get(config(), FirebaseSqlSettings(mapOf("X-Custom" to "value")))
    val others =
      listOf(
        mapOf("x-custom" to "value"),
        mapOf("X-CUSTOM" to "value"),
        mapOf("X-Custom" to " value"),
        mapOf("X-Custom" to "value\t"),
      )

    for (other in others) {
      val error =
        assertThrows("$other", FirebaseSqlException::class.java) {
          component.get(config(), FirebaseSqlSettings(other))
        }
      assertWithMessage("$other").that(error.code).isEqualTo("ALREADY_INITIALIZED")
    }
  }

  @Test
  fun namesThatDifferOnlyInCaseAreSentAsOneHeader() =
    runBlocking<Unit> {
      // HTTP header names are case-insensitive, so the instance sends one header, with the last
      // value.
      withServer { server, host ->
        val fsql =
          component.get(
            config(host = host),
            FirebaseSqlSettings(mapOf("X-Custom" to "1", "x-custom" to "2")),
          )

        fsql.from("products").select().execute()

        assertThat(server.takeRequestOrFail().headers.values("X-Custom")).containsExactly("2")
        // The settings keep both names, so only settings with both are equal to them.
        val same = FirebaseSqlSettings(mapOf("X-Custom" to "1", "x-custom" to "2"))
        assertThat(component.get(config(host = host), same)).isSameInstanceAs(fsql)
        val error =
          assertThrows(FirebaseSqlException::class.java) {
            component.get(config(host = host), FirebaseSqlSettings(mapOf("X-Custom" to "2")))
          }
        assertThat(error.code).isEqualTo("ALREADY_INITIALIZED")
      }
    }

  @Test
  fun theSettingsCannotHaveAReservedHeader() {
    // The names are compared ignoring case, like HTTP header names.
    val reservedHeaders =
      listOf(
        "X-Firebase-Auth-Token",
        "x-firebase-appcheck",
        "X-Goog-Api-Client",
        "x-client-version",
        "X-FIREBASE-GMPID",
        "Accept-Profile",
        "CONTENT-PROFILE",
        "authorization",
        "x-retry-count",
        "x-firebase-sqlconnect-affinity",
        "X-Goog-Request-Params",
        "x-firebase-client",
        "X-Firebase-Client-Log-Type",
        "X-Firebase-Auth-Impersonate",
        "prefer",
        "Accept",
        "CONTENT-TYPE",
        "Range",
        "range-unit",
      )
    // The list above covers every reserved header.
    assertThat(reservedHeaders.map { it.lowercase() }).containsExactlyElementsIn(RESERVED_HEADERS)

    for (name in reservedHeaders) {
      val error =
        assertThrows(name, FirebaseSqlException::class.java) {
          component.get(config(), FirebaseSqlSettings(mapOf("X-Custom" to "1", name to "value")))
        }
      assertWithMessage(name).that(error.code).isEqualTo("RESERVED_HEADER")
      assertWithMessage(name)
        .that(error)
        .hasMessageThat()
        .isEqualTo("The header '$name' is reserved by the SDK.")
    }
    // No instance was created, so the first valid settings create it.
    assertThat(component.okHttpClient).isNull()
    assertThat(component.get(config(), FirebaseSqlSettings(CUSTOM)).settings)
      .isEqualTo(FirebaseSqlSettings(CUSTOM))
  }

  @Test
  fun aReservedHeaderIsAClientErrorWithItsCode() {
    val error =
      assertThrows(FirebaseSqlException::class.java) {
        component.get(config(), FirebaseSqlSettings(mapOf("Authorization" to "Bearer token")))
      }

    assertThat(error.category).isEqualTo(FirebaseSqlExceptionCategory.CLIENT)
    assertThat(error.code).isEqualTo("RESERVED_HEADER")
    assertThat(error.status).isNull()
  }

  @Test
  fun theSettingsCannotHaveAHeaderThatHttpDoesNotAllow() {
    // OkHttp would reject such a header on every request of the instance.
    val invalidHeaders =
      listOf(
        mapOf("" to "value"),
        mapOf("X Custom" to "value"),
        mapOf("X-Custom" to "line\nbreak"),
        mapOf("X-Custom" to "Jos\u00e9"),
      )

    for (headers in invalidHeaders) {
      assertThrows("$headers", IllegalArgumentException::class.java) {
        component.get(config(), FirebaseSqlSettings(headers))
      }
    }
    // No instance was created, so the first valid settings create it.
    assertThat(component.okHttpClient).isNull()
    assertThat(component.get(config(), FirebaseSqlSettings(CUSTOM)).settings)
      .isEqualTo(FirebaseSqlSettings(CUSTOM))
  }

  @Test
  fun invalidSettingsThrowTheirOwnErrorAlsoWhenTheInstanceExists() =
    runBlocking<Unit> {
      // The headers are checked before the cache, so an invalid header is not reported as other
      // settings, and the instance keeps its own.
      withServer { server, host ->
        val fsql = component.get(config(host = host), FirebaseSqlSettings(mapOf("X-Custom" to "1")))

        val reserved =
          assertThrows(FirebaseSqlException::class.java) {
            component.get(
              config(host = host),
              FirebaseSqlSettings(mapOf("X-Custom" to "2", "Authorization" to "Bearer token")),
            )
          }
        assertThrows(IllegalArgumentException::class.java) {
          component.get(config(host = host), FirebaseSqlSettings(mapOf("X Custom" to "value")))
        }
        fsql.from("products").select().execute()

        assertThat(reserved.code).isEqualTo("RESERVED_HEADER")
        assertThat(reserved).hasMessageThat().contains("Authorization")
        assertThat(server.takeRequestOrFail().getHeader("X-Custom")).isEqualTo("1")
      }
    }

  @Test
  fun afterTerminateOtherSettingsCreateANewInstanceWithThem() =
    runBlocking<Unit> {
      withServer { server, host ->
        val first = FirebaseSqlSettings(mapOf("X-Custom" to "1"))
        val terminated = component.get(config(host = host), first)
        val suspendingTerminated =
          component.get(config(host = host, schemaName = "inventory"), first)
        terminated.from("products")
        terminated.terminate()
        suspendingTerminated.suspendingTerminate()

        val second = FirebaseSqlSettings(mapOf("X-Custom" to "2"))
        val replacement = component.get(config(host = host), second)
        val suspendingReplacement =
          component.get(config(host = host, schemaName = "inventory"), second)
        replacement.from("products").select().execute()
        suspendingReplacement.from("products").select().execute()

        assertThat(replacement).isNotSameInstanceAs(terminated)
        assertThat(suspendingReplacement).isNotSameInstanceAs(suspendingTerminated)
        assertThat(server.takeRequestOrFail().getHeader("X-Custom")).isEqualTo("2")
        assertThat(server.takeRequestOrFail().getHeader("X-Custom")).isEqualTo("2")
      }
    }

  @Test
  fun afterTerminateACallWithoutSettingsCreatesAnInstanceWithTheDefaultSettings() =
    runBlocking<Unit> {
      withServer { server, host ->
        component.get(config(host = host), FirebaseSqlSettings(CUSTOM)).terminate()

        val replacement = component.get(config(host = host))
        replacement.from("products").select().execute()

        assertThat(replacement.settings).isEqualTo(FirebaseSqlSettings())
        assertThat(server.takeRequestOrFail().getHeader("X-Custom")).isNull()
      }
    }

  @Test
  fun concurrentCallsWithDifferentSettingsCreateOneInstance() {
    // Each call checks the cache and adds its instance in one step, so of the calls that race for
    // a config with different settings, one creates the instance, and the others throw.
    val threads = Executors.newFixedThreadPool(RACING_CALLS)
    try {
      repeat(50) { iteration ->
        // Another config in each iteration, so that each iteration races for a new instance.
        val config = config(location = "location-$iteration")
        val start = CyclicBarrier(RACING_CALLS)
        val results =
          List(RACING_CALLS) { call ->
              threads.submit(
                Callable {
                  start.await()
                  runCatching {
                    component.get(config, FirebaseSqlSettings(mapOf("X-Call" to "$call")))
                  }
                }
              )
            }
            .map { it.get() }

        val instances = results.mapNotNull { it.getOrNull() }
        val errors = results.mapNotNull { it.exceptionOrNull() }
        assertWithMessage("iteration $iteration").that(instances).hasSize(1)
        for (error in errors) {
          assertWithMessage("iteration $iteration")
            .that((error as? FirebaseSqlException)?.code)
            .isEqualTo("ALREADY_INITIALIZED")
        }
        // The cache kept the instance that won, with its settings.
        assertWithMessage("iteration $iteration")
          .that(component.get(config))
          .isSameInstanceAs(instances.single())
      }
    } finally {
      threads.shutdownNow()
    }
  }

  // --- The header of the schema ---

  @Test
  fun noSchemaHeaderIsSentByDefault() =
    runBlocking<Unit> {
      // Without a schema header, the server uses its default schema.
      withServer { server, host ->
        val fsql = component.get(config(host = host))

        fsql.from("products").select().execute()
        fsql.from("products").insert(mapOf("id" to 1)).execute()

        for (request in listOf(server.takeRequestOrFail(), server.takeRequestOrFail())) {
          assertWithMessage(request.method).that(request.getHeader("Accept-Profile")).isNull()
          assertWithMessage(request.method).that(request.getHeader("Content-Profile")).isNull()
        }
      }
    }

  @Test
  fun thePublicSchemaAndNoSchemaGiveDifferentInstances() =
    runBlocking<Unit> {
      // Without a schema header, PostgREST uses the first schema that it exposes, which is not
      // always public, so naming public sends other requests.
      withServer { server, host ->
        val noSchema = component.get(config(host = host))
        val publicSchema = component.get(config(host = host, schemaName = "public"))

        noSchema.from("products").select().execute()
        publicSchema.from("products").select().execute()

        assertThat(publicSchema).isNotSameInstanceAs(noSchema)
        assertThat(server.takeRequestOrFail().getHeader("Accept-Profile")).isNull()
        assertThat(server.takeRequestOrFail().getHeader("Accept-Profile")).isEqualTo("public")
      }
    }

  // --- Validation of the config ---

  @Test
  fun theHostMustNameAHost() {
    val invalidHosts = listOf("", " ", "not a url", "custom.url:port", "[::1")
    for (host in invalidHosts) {
      val error =
        assertThrows(IllegalArgumentException::class.java) { component.get(config(host = host)) }

      assertWithMessage(host).that(error).hasMessageThat().contains("ServiceConfig.host")
    }
  }

  @Test
  fun anInvalidPortThrows() {
    for (port in listOf(0, -1, 65536)) {
      assertThrows(IllegalArgumentException::class.java) { component.get(config(port = port)) }
    }
  }

  @Test
  fun theHostMustNotHaveASchemeOrAPath() {
    // A URL parser reads `https://custom.url` as the host `https`, so the parsed URL is checked.
    val withScheme =
      listOf("https://custom.url", "http://10.0.2.2:9399", "HTTP://localhost", "ftp://custom.url")
    for (host in withScheme) {
      val error =
        assertThrows(IllegalArgumentException::class.java) { component.get(config(host = host)) }

      assertWithMessage(host).that(error).hasMessageThat().contains("ServiceConfig.sslEnabled")
    }
    val withMoreThanAHost =
      listOf(
        "custom.url/prefix",
        "custom.url\\prefix",
        "custom.url?key=value",
        "custom.url#top",
        "user@custom.url",
      )
    for (host in withMoreThanAHost) {
      val error =
        assertThrows(IllegalArgumentException::class.java) { component.get(config(host = host)) }

      assertWithMessage(host).that(error).hasMessageThat().contains("ServiceConfig.host")
    }
  }

  @Test
  fun theSchemaNameMustNotBeEmpty() {
    val error =
      assertThrows(IllegalArgumentException::class.java) { component.get(config(schemaName = "")) }

    assertThat(error).hasMessageThat().contains("ServiceConfig.schemaName")
  }

  @Test
  fun theLocationAndTheServiceIdMustNotBeEmpty() {
    val location =
      assertThrows(IllegalArgumentException::class.java) { component.get(config(location = "")) }
    val service =
      assertThrows(IllegalArgumentException::class.java) { component.get(config(serviceId = "")) }

    assertThat(location).hasMessageThat().contains("ServiceConfig.location")
    assertThat(service).hasMessageThat().contains("ServiceConfig.serviceId")
  }

  @Test
  fun whitespaceInTheNamesIsKept() {
    // Only empty names are rejected. The server answers with an error for a name that it does not
    // know.
    val config = config(serviceId = "my service ", location = " us-central1", schemaName = " ")

    val fsql = component.get(config)

    assertThat(fsql.schemaName).isEqualTo(" ")
    assertThat(serviceUrlOf(config, PROJECT).pathSegments)
      .containsAtLeast(" us-central1", "my service ")
      .inOrder()
  }

  @Test
  fun theAppMustHaveAProjectId() {
    // FirebaseOptions do not require a project ID, for example when they are built in code.
    val withoutProject =
      FirebaseOptions.Builder()
        .setApplicationId("1:1234567890:android:321abc")
        .setApiKey("fake-api-key")
        .build()
    val optionsByAppName =
      mapOf(
        "no-project" to withoutProject,
        "blank-project" to FirebaseOptions.Builder(withoutProject).setProjectId(" ").build(),
      )

    for ((name, options) in optionsByAppName) {
      val appWithoutProject = FirebaseApp.initializeApp(app.applicationContext, options, name)

      val error =
        assertThrows(IllegalArgumentException::class.java) {
          FirebaseSql.getInstance(appWithoutProject, config())
        }

      assertWithMessage(name).that(error).hasMessageThat().contains("FirebaseOptions.projectId")
      assertWithMessage(name).that(error).hasMessageThat().contains("'$name'")
    }
  }

  // --- FirebaseSql.getInstance(), which gets the component that FirebaseSqlRegistrar registers ---

  @Test
  fun getInstanceReturnsOneInstancePerAppAndConfig() {
    val otherApp = FirebaseApp.initializeApp(app.applicationContext, app.options, "other")

    val instance = FirebaseSql.getInstance(app, config())

    assertThat(instance.app).isSameInstanceAs(app)
    // An equal config, which is another object, gets the same instance.
    assertThat(FirebaseSql.getInstance(app, config())).isSameInstanceAs(instance)
    assertThat(FirebaseSql.getInstance(otherApp, config())).isNotSameInstanceAs(instance)
  }

  @Test
  fun theProjectIdComesFromTheGivenApp() =
    runBlocking<Unit> {
      withServer { server, host ->
        // An app other than the default app must not use the project of the default app.
        val options = FirebaseOptions.Builder(app.options).setProjectId("other-project").build()
        val otherApp = FirebaseApp.initializeApp(app.applicationContext, options, "other")

        FirebaseSql.getInstance(otherApp, config(host = host)).from("products").select().execute()

        assertThat(server.takeRequestOrFail().path)
          .isEqualTo(
            "/v1/projects/other-project/locations/$LOCATION/services/$SERVICE_ID/postgrest/" +
              "products?select=*"
          )
      }
    }

  @Test
  fun theFirebaseSqlExtensionsReturnTheInstancesOfGetInstance() {
    val otherApp = FirebaseApp.initializeApp(app.applicationContext, app.options, "other")

    assertThat(Firebase.sql(config())).isSameInstanceAs(FirebaseSql.getInstance(config()))
    assertThat(Firebase.sql(otherApp, config()))
      .isSameInstanceAs(FirebaseSql.getInstance(otherApp, config()))
    assertThat(Firebase.sql(otherApp, config())).isNotSameInstanceAs(Firebase.sql(config()))
  }

  @Test
  fun theFirebaseSqlExtensionsTakeSettingsLikeGetInstance() {
    val otherApp = FirebaseApp.initializeApp(app.applicationContext, app.options, "other")
    val settings = FirebaseSqlSettings(CUSTOM)
    val other = FirebaseSqlSettings(mapOf("X-Custom" to "2"))

    val instance = Firebase.sql(config(), settings)
    val otherAppInstance = Firebase.sql(otherApp, config(), other)

    // Each app has its own instance, with its own settings, which getInstance() returns too.
    assertThat((instance as FirebaseSqlImpl).settings).isEqualTo(settings)
    assertThat((otherAppInstance as FirebaseSqlImpl).settings).isEqualTo(other)
    assertThat(FirebaseSql.getInstance(config(), settings)).isSameInstanceAs(instance)
    assertThat(FirebaseSql.getInstance(app, config())).isSameInstanceAs(instance)
    assertThat(FirebaseSql.getInstance(otherApp, config(), other))
      .isSameInstanceAs(otherAppInstance)
    assertThat(Firebase.sql(otherApp, config())).isSameInstanceAs(otherAppInstance)
    // Other settings and a reserved header throw, as with getInstance().
    val errors =
      listOf(
        assertThrows(FirebaseSqlException::class.java) { Firebase.sql(config(), other) },
        assertThrows(FirebaseSqlException::class.java) {
          Firebase.sql(otherApp, config(), settings)
        },
      )
    for (error in errors) {
      assertThat(error.code).isEqualTo("ALREADY_INITIALIZED")
    }
    val reserved =
      assertThrows(FirebaseSqlException::class.java) {
        Firebase.sql(
          config(schemaName = "inventory"),
          FirebaseSqlSettings(mapOf("Authorization" to "Bearer token")),
        )
      }
    assertThat(reserved.code).isEqualTo("RESERVED_HEADER")
  }

  @Test
  fun getInstanceWithoutAnAppUsesTheDefaultApp() {
    val fsql = FirebaseSql.getInstance(config())

    assertThat(fsql.app).isSameInstanceAs(app)
    assertThat(fsql).isSameInstanceAs(FirebaseSql.getInstance(app, config()))
  }

  @Test
  fun getInstanceWithoutAnAppThrowsWhenThereIsNoDefaultApp() {
    FirebaseApp.clearInstancesForTest()

    assertThrows(IllegalStateException::class.java) { FirebaseSql.getInstance(config()) }
    assertThrows(IllegalStateException::class.java) { Firebase.sql(config()) }
    assertThrows(IllegalStateException::class.java) {
      FirebaseSql.getInstance(config(), FirebaseSqlSettings(CUSTOM))
    }
    assertThrows(IllegalStateException::class.java) {
      Firebase.sql(config(), FirebaseSqlSettings(CUSTOM))
    }
  }

  @Test
  fun getInstanceSendsTheRequestsToTheServiceOfTheProject() =
    runBlocking<Unit> {
      withServer { server, host ->
        FirebaseSql.getInstance(app, config(host = host)).from("products").select().execute()

        val request = server.takeRequestOrFail()
        assertThat(request.path).isEqualTo("/${SERVICE_PATH.joinToString("/")}/products?select=*")
        // The app has neither Firebase Authentication nor App Check, so no token is sent.
        assertThat(request.getHeader("x-firebase-auth-token")).isNull()
        assertThat(request.getHeader("X-Firebase-AppCheck")).isNull()
      }
    }

  @Test
  fun theLibraryVersionIsRegisteredForPlatformLogging() {
    // FirebaseApp reports every SDK that registers a LibraryVersionComponent in its user agent.
    val userAgent = app.get(UserAgentPublisher::class.java).userAgent

    assertThat(userAgent).contains("fire-sql/${BuildConfig.VERSION_NAME}")
  }

  // --- Names of tables and functions ---

  @Test
  fun tableAndFunctionNamesAreSentAsOnePathSegment() =
    runBlocking<Unit> {
      withServer { server, host ->
        val fsql = FirebaseSql.getInstance(app, config(host = host))
        for (name in NAMES_WITH_URL_CHARACTERS) {
          fsql.from(name).select().execute()

          val tableUrl = server.takeRequestOrFail().requestUrl!!
          assertWithMessage(name).that(tableUrl.pathSegments).isEqualTo(SERVICE_PATH + name)
          assertWithMessage(name).that(tableUrl.queryParameterNames).containsExactly("select")

          fsql.rpc(name).execute()

          val functionUrl = server.takeRequestOrFail().requestUrl!!
          assertWithMessage(name)
            .that(functionUrl.pathSegments)
            .isEqualTo(SERVICE_PATH + "rpc" + name)
          assertWithMessage(name).that(functionUrl.queryParameterNames).isEmpty()
        }
      }
    }

  /**
   * Returns a config for the service [SERVICE_ID] in [LOCATION], with the given values. SSL is off
   * by default, because [MockWebServer] serves plain http.
   */
  private fun config(
    host: String? = "custom.url",
    port: Int? = null,
    sslEnabled: Boolean? = false,
    location: String = LOCATION,
    serviceId: String = SERVICE_ID,
    schemaName: String? = null,
  ) =
    ServiceConfig(
      serviceId = serviceId,
      location = location,
      schemaName = schemaName,
      host = host,
      port = port,
      sslEnabled = sslEnabled,
    )

  /**
   * Runs [block] with a server that answers every request with an empty list. The host is the
   * `<host>:<port>` of the server, without a scheme.
   */
  private inline fun withServer(block: (server: MockWebServer, host: String) -> Unit) {
    val server = MockWebServer()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = MockResponse().setBody("[]")
      }
    server.start()
    try {
      block(server, "${server.hostName}:${server.port}")
    } finally {
      server.shutdown()
    }
  }

  private companion object {
    const val LOCATION = "us-central1"
    const val SERVICE_ID = "my-service"
    const val PROJECT = "my-project"

    /** Custom headers that are not reserved. */
    val CUSTOM = mapOf("X-Custom" to "1")

    /** How many calls race for one instance, each on its own thread. */
    const val RACING_CALLS = 8

    /** The path of the service of [PROJECT], which comes after the base URL. */
    const val PATH = "/v1/projects/$PROJECT/locations/$LOCATION/services/$SERVICE_ID/postgrest"

    /** The path of the service of the test project, which comes before the table name. */
    val SERVICE_PATH =
      listOf(
        "v1",
        "projects",
        "sql-test-project",
        "locations",
        LOCATION,
        "services",
        SERVICE_ID,
        "postgrest",
      )

    /**
     * Names with characters that have a meaning in a URL. PostgREST reads the name from one path
     * segment, so these characters must not change the URL: `a?b=1` must not add a query parameter,
     * `../products` must not leave the path of the service, and a table named `rpc/x` must not call
     * the function `x`.
     */
    val NAMES_WITH_URL_CHARACTERS =
      listOf("my table", "a?b=1", "a#b", "../products", "a%20b", "rpc/x")
  }
}
