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
@file:OptIn(ExperimentalKotest::class, DelicateKotest::class)

package com.google.firebase.dataconnect.core

import app.cash.turbine.test
import com.google.firebase.dataconnect.CachedDataNotFoundException
import com.google.firebase.dataconnect.DataConnectPathSegment
import com.google.firebase.dataconnect.FirebaseDataConnect.CallerSdkType
import com.google.firebase.dataconnect.QueryRef.FetchPolicy
import com.google.firebase.dataconnect.core.DataConnectGrpcRPCs.ExecuteQueryResult
import com.google.firebase.dataconnect.sqlite.DataConnectCacheDatabase.SqliteSequenceNumber
import com.google.firebase.dataconnect.sqlite.QueryResultArb
import com.google.firebase.dataconnect.sqlite.QueryResultArb.EntityRepeatPolicy.INTER_SAMPLE_MUTATED
import com.google.firebase.dataconnect.sqlite.hydratedStructWithMutatedEntityValuesFrom
import com.google.firebase.dataconnect.testutil.CleanupsScope
import com.google.firebase.dataconnect.testutil.DataConnectLogLevelRule
import com.google.firebase.dataconnect.testutil.DataConnectPath
import com.google.firebase.dataconnect.testutil.InProcessDataConnectGrpcStreamingServer
import com.google.firebase.dataconnect.testutil.OperationNameVariablesPair
import com.google.firebase.dataconnect.testutil.awaitCall
import com.google.firebase.dataconnect.testutil.awaitUntilInitStreamRequest
import com.google.firebase.dataconnect.testutil.cleanupsScope
import com.google.firebase.dataconnect.testutil.loopbackAddressForPort
import com.google.firebase.dataconnect.testutil.newMockLogger
import com.google.firebase.dataconnect.testutil.property.arbitrary.ProtoArb
import com.google.firebase.dataconnect.testutil.property.arbitrary.appCheckTokenResult
import com.google.firebase.dataconnect.testutil.property.arbitrary.authTokenResult
import com.google.firebase.dataconnect.testutil.property.arbitrary.dataConnect
import com.google.firebase.dataconnect.testutil.property.arbitrary.dataConnectGrpcMetadata
import com.google.firebase.dataconnect.testutil.property.arbitrary.distinctPair
import com.google.firebase.dataconnect.testutil.property.arbitrary.pair
import com.google.firebase.dataconnect.testutil.property.arbitrary.proto
import com.google.firebase.dataconnect.testutil.property.arbitrary.quadruple
import com.google.firebase.dataconnect.testutil.property.arbitrary.struct
import com.google.firebase.dataconnect.testutil.registerDataConnectKotestPrinters
import com.google.firebase.dataconnect.testutil.shouldBe
import com.google.firebase.dataconnect.testutil.shouldContainWithNonAbuttingText
import com.google.firebase.dataconnect.testutil.shouldContainWithNonAbuttingTextIgnoringCase
import com.google.firebase.dataconnect.testutil.toKotlinDuration
import com.google.firebase.dataconnect.util.IdStringGenerator
import com.google.firebase.dataconnect.util.ProtoUtil.toValueProto
import com.google.firebase.dataconnect.util.SequencedReference
import com.google.firebase.dataconnect.util.SequencedReference.Companion.nextSequenceNumber
import com.google.firebase.dataconnect.withAddedListIndex
import com.google.protobuf.Duration as DurationProto
import com.google.protobuf.ListValue as ListValueProto
import com.google.protobuf.Struct as StructProto
import google.firebase.dataconnect.proto.ConnectorServiceGrpc
import google.firebase.dataconnect.proto.ExecuteMutationRequest
import google.firebase.dataconnect.proto.ExecuteMutationResponse
import google.firebase.dataconnect.proto.ExecuteQueryRequest
import google.firebase.dataconnect.proto.ExecuteQueryResponse
import google.firebase.dataconnect.proto.GraphqlResponseExtensions
import google.firebase.dataconnect.proto.GraphqlResponseExtensions.DataConnectProperties
import google.firebase.dataconnect.proto.StreamRequest
import io.grpc.InsecureServerCredentials
import io.grpc.Metadata
import io.grpc.Server
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.okhttp.OkHttpServerBuilder
import io.grpc.stub.StreamObserver
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.print.print
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.DelicateKotest
import io.kotest.common.ExperimentalKotest
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.EdgeConfig
import io.kotest.property.PropTestConfig
import io.kotest.property.PropertyContext
import io.kotest.property.RandomSource
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.distinct
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.next
import io.kotest.property.arbitrary.of
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.pair
import io.kotest.property.checkAll
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.LongAdder
import kotlin.random.Random
import kotlin.time.Duration
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DataConnectGrpcRPCsUnitTest {

  @get:Rule val dataConnectLogLevelRule = DataConnectLogLevelRule()
  @get:Rule val temporaryFolder = TemporaryFolder()

  private val mockLogger = newMockLogger("s3nx74epqj")
  private val requestIdArb = Arb.dataConnect.requestId()
  private val streamIdArb = Arb.dataConnect.streamId()
  private val connectorResourceNameArb = Arb.dataConnect.connectorResourceName()
  private val operationNameVariablesPairArb = operationNameVariablesPairArb()
  private val callerSdkTypeArb = Arb.enum<CallerSdkType>()
  private val grpcMetadataArb = Arb.dataConnect.dataConnectGrpcMetadata()

  @Before
  fun registerPrinters() {
    registerDataConnectKotestPrinters()
  }

  @Test
  fun `REMINDER - add tests for various maxAge values, expired, not expired, 0, exact`() {
    assumeTrue("REMINDER - add tests for various maxAge values", false)
  }

  @Test
  fun `executeQuery(fetchPolicy=SERVER_ONLY) unconditionally returns results from server`() =
    runTest {
      val fetchPolicy1Arb = Arb.of(FetchPolicy.PREFER_CACHE, FetchPolicy.SERVER_ONLY)
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..5).pair(),
        fetchPolicy1Arb,
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler).orNull(nullProbability = 0.2),
      ) { (sample1, sample2), fetchPolicy1, authToken, appCheckToken, cache ->
        cleanupsScope {
          registerCleanup(cache)

          val response1 = sample1.hydratedStruct.toExecuteQueryResponse()
          val response2 = sample2.hydratedStruct.toExecuteQueryResponse()

          val server = startServer()
          registerCleanup(server)

          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache)
          registerCleanup(dataConnectGrpcRPCs)

          val request = operationNameVariablesPairArb.bind()

          server.nextResponse = response1
          dataConnectGrpcRPCs.executeQuery(
            requestIdArb.bind(),
            request.operationName,
            request.variables,
            callerSdkTypeArb.bind(),
            fetchPolicy1,
            authToken,
            appCheckToken,
          )
          server.nextResponse = response2
          val result2 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              FetchPolicy.SERVER_ONLY,
              authToken,
              appCheckToken,
            )

          result2.ref.shouldBeInstanceOf<ExecuteQueryResult.FromServer>().response shouldBe
            response2
          withClue("executeQueryInvocationCount") { server.executeQueryInvocationCount shouldBe 2 }
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy=SERVER_ONLY) should update cached entities`() = runTest {
    val fetchPolicy1Arb = Arb.of(FetchPolicy.PREFER_CACHE, FetchPolicy.SERVER_ONLY)
    val fetchPolicy2Arb = Arb.of(FetchPolicy.PREFER_CACHE, FetchPolicy.CACHE_ONLY)
    val fetchPoliciesArb = Arb.pair(fetchPolicy1Arb, fetchPolicy2Arb)
    checkAll(
      propTestConfig,
      fetchPoliciesArb,
      Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
      Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
      cacheArb(testScheduler),
    ) { (fetchPolicy1, fetchPolicy2), authToken, appCheckToken, cache ->
      cleanupsScope {
        registerCleanup(cache)
        val (sample1, sample2) =
          QueryResultArb(entityCountRange = 0..5, entityRepeatPolicy = INTER_SAMPLE_MUTATED)
            .pair()
            .bind()
        val (request1, request2) = operationNameVariablesPairArb.distinctPair().bind()

        val server = startServer()
        registerCleanup(server)
        val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache)
        registerCleanup(dataConnectGrpcRPCs)

        server.nextResponse = sample1.toExecuteQueryResponse()
        dataConnectGrpcRPCs.executeQuery(
          requestIdArb.bind(),
          request1.operationName,
          request1.variables,
          callerSdkTypeArb.bind(),
          fetchPolicy1,
          authToken,
          appCheckToken,
        )
        server.nextResponse = sample2.toExecuteQueryResponse()
        dataConnectGrpcRPCs.executeQuery(
          requestIdArb.bind(),
          request2.operationName,
          request2.variables,
          callerSdkTypeArb.bind(),
          FetchPolicy.SERVER_ONLY,
          authToken,
          appCheckToken,
        )
        val result =
          dataConnectGrpcRPCs.executeQuery(
            requestIdArb.bind(),
            request1.operationName,
            request1.variables,
            callerSdkTypeArb.bind(),
            fetchPolicy2,
            authToken,
            appCheckToken,
          )

        val expectedData = sample1.hydratedStructWithMutatedEntityValuesFrom(sample2)
        result.ref.shouldBeInstanceOf<ExecuteQueryResult.FromCache>().data shouldBe expectedData
      }
    }
  }

  @Test
  fun `executeQuery(fetchPolicy=CACHE_ONLY) throws if no cached data`() = runTest {
    checkAll(
      propTestConfig,
      Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
      Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
      cacheArb(testScheduler),
    ) { authToken, appCheckToken, cache ->
      cleanupsScope {
        registerCleanup(cache)
        val server = startServer()
        registerCleanup(server)
        val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache)
        registerCleanup(dataConnectGrpcRPCs)
        val request = operationNameVariablesPairArb.bind()

        val exception =
          shouldThrow<CachedDataNotFoundException> {
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              FetchPolicy.CACHE_ONLY,
              authToken,
              appCheckToken,
            )
          }

        assertSoftly {
          withClue("executeQueryInvocationCount") { server.executeQueryInvocationCount shouldBe 0 }
          exception.message shouldContainWithNonAbuttingText "cck6p3fmd5"
          exception.message shouldContainWithNonAbuttingTextIgnoringCase
            "not found in the local cache"
        }
      }
    }
  }

  @Test
  fun `executeQuery(fetchPolicy=CACHE_ONLY) with null cache throws CachedDataNotFoundException`() =
    runTest {
      checkAll(
        propTestConfig,
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
      ) { authToken, appCheckToken ->
        cleanupsScope {
          val server = startServer()
          registerCleanup(server)
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = null)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          val exception =
            shouldThrow<CachedDataNotFoundException> {
              dataConnectGrpcRPCs.executeQuery(
                requestIdArb.bind(),
                request.operationName,
                request.variables,
                callerSdkTypeArb.bind(),
                FetchPolicy.CACHE_ONLY,
                authToken,
                appCheckToken,
              )
            }

          assertSoftly {
            withClue("executeQueryInvocationCount") {
              server.executeQueryInvocationCount shouldBe 0
            }
            exception.message shouldContainWithNonAbuttingText "sz664hyg7t"
            exception.message shouldContainWithNonAbuttingTextIgnoringCase
              "FetchPolicy.CACHE_ONLY cannot be used"
            exception.message shouldContainWithNonAbuttingTextIgnoringCase
              "DataConnectSettings object with a non-null `cacheSettings`"
          }
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy!=SERVER_ONLY) returns non-normalized query results from cache`() =
    runTest {
      val fetchPolicy1Arb = Arb.of(FetchPolicy.PREFER_CACHE, FetchPolicy.SERVER_ONLY)
      val fetchPolicy2Arb = Arb.of(FetchPolicy.entries.filterNot { it == FetchPolicy.SERVER_ONLY })
      val fetchPoliciesArb = Arb.pair(fetchPolicy1Arb, fetchPolicy2Arb)
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..5),
        fetchPoliciesArb,
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler),
      ) { sample, (fetchPolicy1, fetchPolicy2), authToken, appCheckToken, cache ->
        cleanupsScope {
          registerCleanup(cache)
          val server = startServer()
          registerCleanup(server)
          val response = sample.hydratedStruct.toExecuteQueryResponse()
          server.nextResponse = response
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = cache)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          val result1 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy1,
              authToken,
              appCheckToken,
            )
          val result2 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy2,
              authToken,
              appCheckToken,
            )

          withClue("result1") {
            val response1 = result1.ref.shouldBeInstanceOf<ExecuteQueryResult.FromServer>().response
            response1 shouldBe response
          }
          withClue("result2") {
            val response2 = result2.ref.shouldBeInstanceOf<ExecuteQueryResult.FromCache>().data
            response2 shouldBe sample.hydratedStruct
          }
          withClue("executeQueryInvocationCount") { server.executeQueryInvocationCount shouldBe 1 }
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy!=SERVER_ONLY) returns normalized query results from cache`() =
    runTest {
      val fetchPolicy1Arb = Arb.of(FetchPolicy.PREFER_CACHE, FetchPolicy.SERVER_ONLY)
      val fetchPolicy2Arb = Arb.of(FetchPolicy.entries.filterNot { it == FetchPolicy.SERVER_ONLY })
      val fetchPoliciesArb =
        Arb.quadruple(fetchPolicy1Arb, fetchPolicy1Arb, fetchPolicy2Arb, fetchPolicy2Arb)
      checkAll(
        propTestConfig,
        fetchPoliciesArb,
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler),
      ) { (fetchPolicy1, fetchPolicy2, fetchPolicy3, fetchPolicy4), authToken, appCheckToken, cache
        ->
        cleanupsScope {
          registerCleanup(cache)
          val server = startServer()
          registerCleanup(server)
          val queryResultArb =
            QueryResultArb(entityCountRange = 0..5, entityRepeatPolicy = INTER_SAMPLE_MUTATED)
          val sample1 = queryResultArb.bind()
          val sample2 = queryResultArb.bind()
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache)
          registerCleanup(dataConnectGrpcRPCs)
          val distinctExecuteQueryRequestArb = operationNameVariablesPairArb.distinct()
          val request1 = distinctExecuteQueryRequestArb.bind()
          val request2 = distinctExecuteQueryRequestArb.bind()

          server.nextResponse = sample1.toExecuteQueryResponse()
          dataConnectGrpcRPCs.executeQuery(
            requestIdArb.bind(),
            request1.operationName,
            request1.variables,
            callerSdkTypeArb.bind(),
            fetchPolicy1,
            authToken,
            appCheckToken,
          )
          server.nextResponse = sample2.toExecuteQueryResponse()
          dataConnectGrpcRPCs.executeQuery(
            requestIdArb.bind(),
            request2.operationName,
            request2.variables,
            callerSdkTypeArb.bind(),
            fetchPolicy2,
            authToken,
            appCheckToken,
          )
          val result1 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request1.operationName,
              request1.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy3,
              authToken,
              appCheckToken,
            )
          val result2 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request2.operationName,
              request2.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy4,
              authToken,
              appCheckToken,
            )

          withClue("result1") {
            val response1 = result1.ref.shouldBeInstanceOf<ExecuteQueryResult.FromCache>().data
            response1 shouldBe sample1.hydratedStructWithMutatedEntityValuesFrom(sample2)
          }
          withClue("result2") {
            val response2 = result2.ref.shouldBeInstanceOf<ExecuteQueryResult.FromCache>().data
            response2 shouldBe sample2.hydratedStruct
          }
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy=PREFER_CACHE,SERVER_ONLY, cache=null) returns null SqliteSequenceNumber`() =
    runTest {
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..2),
        Arb.of(FetchPolicy.SERVER_ONLY, FetchPolicy.PREFER_CACHE),
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
      ) { sample, fetchPolicy, authToken, appCheckToken ->
        cleanupsScope {
          val response = sample.hydratedStruct.toExecuteQueryResponse()

          val server = startServer()
          registerCleanup(server)
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = null)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          server.nextResponse = response
          val queryResult =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy,
              authToken,
              appCheckToken,
            )

          queryResult.sqliteSequenceNumber.shouldBeNull()
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy=PREFER_CACHE,SERVER_ONLY, cachedData=false) returns correct SqliteSequenceNumber`() =
    runTest {
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..2),
        Arb.of(FetchPolicy.SERVER_ONLY, FetchPolicy.PREFER_CACHE),
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler),
      ) { sample, fetchPolicy, authToken, appCheckToken, cache ->
        cleanupsScope {
          registerCleanup(cache)
          val response = sample.hydratedStruct.toExecuteQueryResponse()

          val server = startServer()
          registerCleanup(server)
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = cache)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          server.nextResponse = response
          val queryResult =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy,
              authToken,
              appCheckToken,
            )

          val expectedSequenceNumber =
            cache.open().nextSequenceNumber().let { SqliteSequenceNumber(it.sequenceNumber - 1) }
          queryResult.sqliteSequenceNumber shouldBe expectedSequenceNumber
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy=SERVER_ONLY, cachedData=true) returns correct SqliteSequenceNumber`() =
    runTest {
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..2).pair(),
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler),
      ) { (sample1, sample2), authToken, appCheckToken, cache ->
        cleanupsScope {
          registerCleanup(cache)
          val response1 = sample1.hydratedStruct.toExecuteQueryResponse()
          val response2 = sample2.hydratedStruct.toExecuteQueryResponse()

          val server = startServer()
          registerCleanup(server)
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = cache)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          server.nextResponse = response1
          val queryResult1 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              FetchPolicy.SERVER_ONLY,
              authToken,
              appCheckToken,
            )
          server.nextResponse = response2
          val queryResult2 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              FetchPolicy.SERVER_ONLY,
              authToken,
              appCheckToken,
            )

          val sequenceNumber1 =
            withClue("sequenceNumber1") {
              queryResult1.sqliteSequenceNumber.shouldNotBeNull().sequenceNumber
            }
          val sequenceNumber2 =
            withClue("sequenceNumber2") {
              queryResult2.sqliteSequenceNumber.shouldNotBeNull().sequenceNumber
            }
          sequenceNumber2 shouldBe (sequenceNumber1 + 1)
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy=PREFER_CACHE,CACHE_ONLY, cachedData=true) returns correct SqliteSequenceNumber`() =
    runTest {
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..2),
        Arb.of(FetchPolicy.CACHE_ONLY, FetchPolicy.PREFER_CACHE),
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler),
      ) { sample, fetchPolicy, authToken, appCheckToken, cache ->
        cleanupsScope {
          registerCleanup(cache)
          val response = sample.hydratedStruct.toExecuteQueryResponse()

          val server = startServer()
          registerCleanup(server)
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = cache)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          server.nextResponse = response
          val serverOnlyQueryResult =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              FetchPolicy.SERVER_ONLY,
              authToken,
              appCheckToken,
            )
          val queryResult2 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy,
              authToken,
              appCheckToken,
            )

          checkNotNull(serverOnlyQueryResult.sqliteSequenceNumber)
          queryResult2.sqliteSequenceNumber shouldBe serverOnlyQueryResult.sqliteSequenceNumber
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy=PREFER_CACHE, cachedData=stale) returns correct SqliteSequenceNumber`() =
    runTest {
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..2),
        Arb.of(FetchPolicy.SERVER_ONLY, FetchPolicy.PREFER_CACHE),
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler, maxAge = Arb.constant(Duration.ZERO)), // always stale
      ) { sample, fetchPolicy1, authToken, appCheckToken, cache ->
        cleanupsScope {
          registerCleanup(cache)
          val response = sample.hydratedStruct.toExecuteQueryResponse()

          val server = startServer()
          registerCleanup(server)
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = cache)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          server.nextResponse = response
          val queryResult1 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy1,
              authToken,
              appCheckToken,
            )
          val preferCacheQueryResult =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              FetchPolicy.PREFER_CACHE,
              authToken,
              appCheckToken,
            )

          val sequenceNumber1 =
            withClue("sequenceNumber1") {
              queryResult1.sqliteSequenceNumber.shouldNotBeNull().sequenceNumber
            }
          val preferCacheSequenceNumber =
            withClue("preferCacheSequenceNumber") {
              preferCacheQueryResult.sqliteSequenceNumber.shouldNotBeNull().sequenceNumber
            }
          preferCacheSequenceNumber shouldBe (sequenceNumber1 + 1)
        }
      }
    }

  @Test
  fun `executeQuery(fetchPolicy=CACHE_ONLY, cachedData=stale) returns correct SqliteSequenceNumber`() =
    runTest {
      checkAll(
        propTestConfig,
        QueryResultArb(entityCountRange = 0..2),
        Arb.of(FetchPolicy.SERVER_ONLY, FetchPolicy.PREFER_CACHE),
        Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
        Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
        cacheArb(testScheduler, maxAge = Arb.constant(Duration.ZERO)), // always stale
      ) { sample, fetchPolicy1, authToken, appCheckToken, cache ->
        cleanupsScope {
          registerCleanup(cache)
          val response = sample.hydratedStruct.toExecuteQueryResponse()

          val server = startServer()
          registerCleanup(server)
          val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = cache)
          registerCleanup(dataConnectGrpcRPCs)
          val request = operationNameVariablesPairArb.bind()

          server.nextResponse = response
          val queryResult1 =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              fetchPolicy1,
              authToken,
              appCheckToken,
            )
          val cacheOnlyQueryResult =
            dataConnectGrpcRPCs.executeQuery(
              requestIdArb.bind(),
              request.operationName,
              request.variables,
              callerSdkTypeArb.bind(),
              FetchPolicy.CACHE_ONLY,
              authToken,
              appCheckToken,
            )

          checkNotNull(queryResult1.sqliteSequenceNumber)
          cacheOnlyQueryResult.sqliteSequenceNumber shouldBe queryResult1.sqliteSequenceNumber
        }
      }
    }

  @Test
  fun `connect() lazily sends init request on subscribe`() = runTest {
    checkAll(propTestConfig, cacheArb(testScheduler).orNull(nullProbability = 0.2)) { cache ->
      cleanupsScope {
        registerCleanup(cache)

        val server = InProcessDataConnectGrpcStreamingServer()
        registerCleanup(server)
        server.open()
        val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache)
        registerCleanup(dataConnectGrpcRPCs)
        val callerSdkType = Arb.enum<CallerSdkType>().bind()

        server.events.test {
          val stream = dataConnectGrpcRPCs.connect(randomSource())
          expectNoEvents()

          val subscriptionFlow =
            stream.subscribe(
              "req1",
              "opName",
              StructProto.getDefaultInstance(),
              callerSdkType,
            )
          expectNoEvents()

          val backgroundCollectJob =
            backgroundScope.launch(CallerSdkTypeElement(callerSdkType)) {
              subscriptionFlow.collect()
            }
          registerSuspendingCleanup { backgroundCollectJob.cancelAndJoin() }
          val streamRequest: StreamRequest = awaitUntilInitStreamRequest().streamRequest

          withClue("streamRequest=${streamRequest.print().value}") {
            withClue("requestId") { streamRequest.requestId shouldBe "init" }
            withClue("name") {
              streamRequest.name shouldBe dataConnectGrpcRPCs.connectorResourceName
            }
            withClue("requestKindCase") {
              streamRequest.requestKindCase shouldBe
                StreamRequest.RequestKindCase.REQUESTKIND_NOT_SET
            }
          }

          backgroundCollectJob.cancelAndJoin()
          cancelAndIgnoreRemainingEvents()
        }
      }
    }
  }

  @Test
  fun `executeQuery sends x-client-version header`() =
    testExecuteQuerySendsHeader(
      headerName = "x-client-version",
      getExpectedHeaderValue = { "android/${it.grpcMetadata.dataConnectSdkVersion}" },
    )

  @Test
  fun `executeMutation sends x-client-version header`() =
    testExecuteMutationSendsHeader(
      headerName = "x-client-version",
      getExpectedHeaderValue = { "android/${it.grpcMetadata.dataConnectSdkVersion}" },
    )

  @Test
  fun `connect sends x-client-version header`() =
    testConnectSendsHeader(
      headerName = "x-client-version",
      getExpectedHeaderValue = { "android/${it.grpcMetadata.dataConnectSdkVersion}" },
    )

  @Test
  fun `executeQuery sends x-firebase-sqlconnect-affinity header`() =
    testExecuteQuerySendsHeader(
      headerName = "x-firebase-sqlconnect-affinity",
      getExpectedHeaderValue = {
        "${it.grpcMetadata.projectId}${it.grpcMetadata.connectorServiceId}"
      },
    )

  @Test
  fun `executeMutation sends x-firebase-sqlconnect-affinity header`() =
    testExecuteMutationSendsHeader(
      headerName = "x-firebase-sqlconnect-affinity",
      getExpectedHeaderValue = {
        "${it.grpcMetadata.projectId}${it.grpcMetadata.connectorServiceId}"
      },
    )

  @Test
  fun `connect sends x-firebase-sqlconnect-affinity header`() =
    testConnectSendsHeader(
      headerName = "x-firebase-sqlconnect-affinity",
      getExpectedHeaderValue = {
        "${it.grpcMetadata.projectId}${it.grpcMetadata.connectorServiceId}"
      },
    )

  private fun testExecuteQuerySendsHeader(
    headerName: String,
    getExpectedHeaderValue: (DataConnectGrpcRPCs) -> String,
  ) = runTest {
    checkAll(
      propTestConfig,
      Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
      Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
    ) { authToken, appCheckToken ->
      cleanupsScope {
        val server = startServer()
        registerCleanup(server)
        val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = null)
        registerCleanup(dataConnectGrpcRPCs)
        val request = operationNameVariablesPairArb.bind()

        dataConnectGrpcRPCs.executeQuery(
          requestIdArb.bind(),
          request.operationName,
          request.variables,
          callerSdkTypeArb.bind(),
          FetchPolicy.SERVER_ONLY,
          authToken,
          appCheckToken,
        )

        val headerKey = Metadata.Key.of(headerName, Metadata.ASCII_STRING_MARSHALLER)
        server.lastReceivedHeaders?.get(headerKey) shouldBe
          getExpectedHeaderValue(dataConnectGrpcRPCs)
      }
    }
  }

  private fun testExecuteMutationSendsHeader(
    headerName: String,
    getExpectedHeaderValue: (DataConnectGrpcRPCs) -> String,
  ) = runTest {
    checkAll(
      propTestConfig,
      Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.3),
      Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.3),
    ) { authToken, appCheckToken ->
      cleanupsScope {
        val server = startServer()
        registerCleanup(server)
        val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache = null)
        registerCleanup(dataConnectGrpcRPCs)
        val request = operationNameVariablesPairArb.bind()

        dataConnectGrpcRPCs.executeMutation(
          requestIdArb.bind(),
          request.operationName,
          request.variables,
          callerSdkTypeArb.bind(),
          authToken,
          appCheckToken,
        )

        val headerKey = Metadata.Key.of(headerName, Metadata.ASCII_STRING_MARSHALLER)
        server.lastReceivedHeaders?.get(headerKey) shouldBe
          getExpectedHeaderValue(dataConnectGrpcRPCs)
      }
    }
  }

  private fun testConnectSendsHeader(
    headerName: String,
    getExpectedHeaderValue: (DataConnectGrpcRPCs) -> String,
  ) = runTest {
    checkAll(propTestConfig, cacheArb(testScheduler).orNull(nullProbability = 0.2)) { cache ->
      cleanupsScope {
        registerCleanup(cache)

        val server = InProcessDataConnectGrpcStreamingServer()
        registerCleanup(server)
        server.open()
        val dataConnectGrpcRPCs = newDataConnectGrpcRPCs(testScheduler, server, cache)
        registerCleanup(dataConnectGrpcRPCs)
        val callerSdkType = Arb.enum<CallerSdkType>().bind()

        server.events.test {
          val stream = dataConnectGrpcRPCs.connect(randomSource())
          val subscriptionFlow =
            stream.subscribe(
              "req1",
              "opName",
              StructProto.getDefaultInstance(),
              callerSdkType,
            )

          val backgroundCollectJob =
            backgroundScope.launch(CallerSdkTypeElement(callerSdkType)) {
              subscriptionFlow.collect()
            }
          registerSuspendingCleanup { backgroundCollectJob.cancelAndJoin() }

          val callEvent = awaitCall()
          val headerKey = Metadata.Key.of(headerName, Metadata.ASCII_STRING_MARSHALLER)
          callEvent.headers.get(headerKey) shouldBe getExpectedHeaderValue(dataConnectGrpcRPCs)

          backgroundCollectJob.cancelAndJoin()
          cancelAndIgnoreRemainingEvents()
        }
      }
    }
  }

  private suspend fun DataConnectGrpcRPCs.connect(rs: RandomSource): DataConnectBidiConnectStream {
    val dataConnectAuth: DataConnectAuth =
      mockk(name = "DataConnectAuth@xjk254qsb3") {
        val authToken = Arb.dataConnect.authTokenResult().orNull(nullProbability = 0.2).next(rs)
        val authTokenStateFlow = MutableStateFlow(authToken.sequenced())
        every { token } returns authTokenStateFlow
        coEvery { getToken(any()) } answers
          {
            authTokenStateFlow.updateAndGet { authToken.sequenced() }
          }
      }

    val dataConnectAppCheck: DataConnectAppCheck =
      mockk(name = "DataConnectAppCheck@tye4ewtjzz") {
        val token = Arb.dataConnect.appCheckTokenResult().orNull(nullProbability = 0.2).next(rs)
        coEvery { getToken(any()) } answers { token.sequenced() }
      }

    return connect(
      streamId = streamIdArb.next(rs),
      Arb.enum<CallerSdkType>().next(rs),
      dataConnectAuth,
      dataConnectAppCheck,
      IdStringGenerator(Random.Default),
    )
  }

  private fun newDbFile() = File(temporaryFolder.newFolder(), "db.sqlite")

  private class StartServerResult(
    private val grpcServer: Server,
    private val connectorServiceImpl: ConnectorServiceImpl,
    private val headerInterceptor: HeaderCapturingServerInterceptor,
  ) : AutoCloseable {

    val port = grpcServer.port

    val executeQueryInvocationCount: Long
      get() = connectorServiceImpl.executeQueryInvocationCount.sum()

    val lastReceivedHeaders: Metadata?
      get() = headerInterceptor.lastHeaders.get()

    var nextResponse: ExecuteQueryResponse
      get() = connectorServiceImpl.nextResponse.get()
      set(value) {
        connectorServiceImpl.nextResponse.set(value)
      }

    override fun close() {
      grpcServer.shutdownNow()
      grpcServer.awaitTermination(10, TimeUnit.SECONDS)
    }
  }

  private class HeaderCapturingServerInterceptor : ServerInterceptor {
    val lastHeaders = AtomicReference<Metadata?>(null)

    override fun <ReqT, RespT> interceptCall(
      call: ServerCall<ReqT, RespT>,
      headers: Metadata,
      next: ServerCallHandler<ReqT, RespT>,
    ): ServerCall.Listener<ReqT> {
      lastHeaders.set(headers)
      return next.startCall(call, headers)
    }
  }

  private fun startServer(): StartServerResult {
    val connectorServiceImpl = ConnectorServiceImpl()
    val headerInterceptor = HeaderCapturingServerInterceptor()
    val grpcServer =
      OkHttpServerBuilder.forPort(loopbackAddressForPort(0), InsecureServerCredentials.create())
        .addService(connectorServiceImpl)
        .intercept(headerInterceptor)
        .build()

    grpcServer.start()

    return StartServerResult(grpcServer, connectorServiceImpl, headerInterceptor)
  }

  private class ConnectorServiceImpl : ConnectorServiceGrpc.ConnectorServiceImplBase() {

    val executeQueryInvocationCount = LongAdder()
    val nextResponse = AtomicReference(ExecuteQueryResponse.getDefaultInstance())
    val nextMutationResponse = AtomicReference(ExecuteMutationResponse.getDefaultInstance())

    override fun executeQuery(
      request: ExecuteQueryRequest,
      responseObserver: StreamObserver<ExecuteQueryResponse>,
    ) {
      executeQueryInvocationCount.add(1)
      responseObserver.onNext(nextResponse.get())
      responseObserver.onCompleted()
    }

    override fun executeMutation(
      request: ExecuteMutationRequest,
      responseObserver: StreamObserver<ExecuteMutationResponse>,
    ) {
      responseObserver.onNext(nextMutationResponse.get())
      responseObserver.onCompleted()
    }
  }

  private fun PropertyContext.newDataConnectGrpcRPCs(
    testScheduler: TestCoroutineScheduler,
    server: StartServerResult,
    cache: DataConnectCache?,
  ): DataConnectGrpcRPCs =
    newDataConnectGrpcRPCsForLocalhostServerOnPort(testScheduler, server.port, cache)

  private fun PropertyContext.newDataConnectGrpcRPCs(
    testScheduler: TestCoroutineScheduler,
    server: InProcessDataConnectGrpcStreamingServer,
    cache: DataConnectCache?,
  ): DataConnectGrpcRPCs =
    newDataConnectGrpcRPCsForLocalhostServerOnPort(testScheduler, server.port, cache)

  private fun PropertyContext.newDataConnectGrpcRPCsForLocalhostServerOnPort(
    testScheduler: TestCoroutineScheduler,
    port: Int,
    cache: DataConnectCache?,
  ): DataConnectGrpcRPCs {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return DataConnectGrpcRPCs(
      context = RuntimeEnvironment.getApplication(),
      host = "127.0.0.1:$port",
      sslEnabled = false,
      connectorResourceName = connectorResourceNameArb.bind(),
      nonBlockingCoroutineDispatcher = dispatcher,
      blockingCoroutineDispatcher = dispatcher,
      grpcMetadata = grpcMetadataArb.bind(),
      cache = cache,
      parentLogger = mockLogger,
      networkConnectivityRestoredFlow = emptyFlow(),
      random = Random.Default,
    )
  }

  private fun cacheArb(
    testScheduler: TestCoroutineScheduler,
    maxAge: Arb<Duration> =
      Arb.dataConnect.maxAge(min = oneHourDuration).map { it.toKotlinDuration() },
  ): Arb<DataConnectCache> = arbitrary {
    DataConnectCache(newDbFile(), maxAge.bind(), StandardTestDispatcher(testScheduler), mockLogger)
  }
}

private val oneHourDuration = DurationProto.newBuilder().setSeconds(3600).build()

private val propTestConfig =
  PropTestConfig(iterations = 50, edgeConfig = EdgeConfig(edgecasesGenerationProbability = 0.2))

private fun operationNameVariablesPairArb(
  operationName: Arb<String> = Arb.dataConnect.operationName(),
  variables: Arb<ProtoArb.StructInfo> = Arb.proto.struct(),
): Arb<OperationNameVariablesPair<StructProto>> =
  Arb.bind(operationName, variables.map { it.struct }, ::OperationNameVariablesPair)

private fun StructProto.toExecuteQueryResponse(): ExecuteQueryResponse =
  ExecuteQueryResponse.newBuilder().setData(this@toExecuteQueryResponse).build()

private fun QueryResultArb.Sample.toExecuteQueryResponse(): ExecuteQueryResponse {
  val builder = ExecuteQueryResponse.newBuilder()
  builder.setData(hydratedStruct)
  toGraphqlResponseExtensions()?.let { builder.setExtensions(it) }
  return builder.build()
}

private fun QueryResultArb.Sample.toGraphqlResponseExtensions(): GraphqlResponseExtensions? {
  val builder = GraphqlResponseExtensions.newBuilder()

  entityByPath.entries.forEach { (path, entity) ->
    val lastSegment = path.lastOrNull()
    if (lastSegment is DataConnectPathSegment.Field) {
      builder.addDataConnect(
        DataConnectProperties.newBuilder()
          .setPath(listValueFromPath(path))
          .setEntityId(entity.entityId)
          .build()
      )
    }
  }

  entityListPaths.forEach { entityListPath ->
    val propertiesBuilder = DataConnectProperties.newBuilder()
    propertiesBuilder.setPath(listValueFromPath(entityListPath))

    var index = 0
    while (true) {
      val entityListElementPath = entityListPath.withAddedListIndex(index++)
      val entity = entityByPath[entityListElementPath] ?: break
      propertiesBuilder.addEntityIds(entity.entityId)
    }

    builder.addDataConnect(propertiesBuilder.build())
  }

  return if (builder.dataConnectCount > 0) builder.build() else null
}

private fun listValueFromPath(path: DataConnectPath): ListValueProto {
  val builder = ListValueProto.newBuilder()
  path.forEach { segment ->
    builder.addValues(
      when (segment) {
        is DataConnectPathSegment.Field -> segment.field.toValueProto()
        is DataConnectPathSegment.ListIndex -> segment.index.toValueProto()
      }
    )
  }
  return builder.build()
}

private fun <T> T.sequenced(): SequencedReference<T> =
  SequencedReference(nextSequenceNumber(), this)

private fun CleanupsScope.registerCleanup(cache: DataConnectCache?) = registerSuspendingCleanup {
  cache?.close()
}

private fun CleanupsScope.registerCleanup(dataConnectGrpcRPCs: DataConnectGrpcRPCs) =
  registerSuspendingCleanup {
    dataConnectGrpcRPCs.close()
  }
