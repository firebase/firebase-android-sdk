/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.firebase.crashlytics.telemetry

import com.google.common.truth.Truth.assertThat
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.sdk.common.CompletableResultCode
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SpanExporter
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CrashTelemetryUploaderTest {

  @TempDir lateinit var storageRoot: File

  private var nowMillis = 1_763_659_200_000L
  private val savedSpans = mutableMapOf<TelemetrySessionId, List<Span>>()

  @Test
  fun uploadPendingSessions_finalizesExportsAndDeletesFromBothStores(): Unit = runBlocking {
    val launch1 = launchOpenStore()
    savedSpans[launch1.currentSessionId] = listOf(testSpan("checkout"))

    nowMillis += 1_000L
    val launch2 = launchOpenStore(previousCrashed = true)
    val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
    val exporter = RecordingSessionExporter(shouldSucceed = true)

    CrashTelemetryUploader(launch2, finalizedStore, exporter, isCollectionEnabled = { true })
      .uploadPendingSessions()

    assertThat(exporter.exported.map { it.id }).containsExactly(launch1.currentSessionId)
    assertThat(exporter.exported.single().spans.map { it.name }).containsExactly("checkout")
    assertThat(openSessionDirNames()).containsExactly(launch2.currentSessionId.value)
    assertThat(finalizedFiles()).isEmpty()
  }

  @Test
  fun uploadPendingSessions_whenFinalizedSaveFails_retainsOpenFolderForNextLaunch(): Unit =
    runBlocking {
      val launch1 = launchOpenStore()
      savedSpans[launch1.currentSessionId] = listOf(testSpan("checkout"))

      nowMillis += 1_000L
      val launch2 = launchOpenStore(previousCrashed = true)
      // Block finalized-sessions directory creation so FinalizedSessionStore.save returns false.
      val blocker = File(storageRoot, "finalized-sessions").apply { createNewFile() }
      val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
      val exporter = RecordingSessionExporter(shouldSucceed = true)

      CrashTelemetryUploader(launch2, finalizedStore, exporter, isCollectionEnabled = { true })
        .uploadPendingSessions()

      assertThat(exporter.exported).isEmpty()
      assertThat(openSessionDirNames())
        .containsExactly(launch1.currentSessionId.value, launch2.currentSessionId.value)

      // Once storage recovers, the next run finalizes, exports, and deletes the open folder.
      blocker.delete()
      CrashTelemetryUploader(launch2, finalizedStore, exporter, isCollectionEnabled = { true })
        .uploadPendingSessions()

      assertThat(exporter.exported.map { it.id }).containsExactly(launch1.currentSessionId)
      assertThat(openSessionDirNames()).containsExactly(launch2.currentSessionId.value)
      assertThat(finalizedFiles()).isEmpty()
    }

  @Test
  fun uploadPendingSessions_whenSerializationFails_deletesBadOpenFolderAndContinues(): Unit =
    runBlocking {
      val badLaunch = launchOpenStore()
      val tooManyAttributes =
        (1..(MmapSize.LARGE.config.maxAttributes + 1)).associate { "k$it" to "v$it" }
      savedSpans[badLaunch.currentSessionId] =
        listOf(testSpan("invalid").copy(attributes = tooManyAttributes))

      nowMillis += 1_000L
      val goodLaunch = launchOpenStore(previousCrashed = true)
      savedSpans[goodLaunch.currentSessionId] = listOf(testSpan("valid"))

      nowMillis += 1_000L
      val currentLaunch = launchOpenStore(previousCrashed = true)
      val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
      val exporter = RecordingSessionExporter(shouldSucceed = true)

      CrashTelemetryUploader(
          currentLaunch,
          finalizedStore,
          exporter,
          isCollectionEnabled = { true },
        )
        .uploadPendingSessions()

      assertThat(exporter.exported.map { it.id }).containsExactly(goodLaunch.currentSessionId)
      assertThat(openSessionDirNames()).containsExactly(currentLaunch.currentSessionId.value)
      assertThat(finalizedFiles()).isEmpty()
    }

  @Test
  fun uploadPendingSessions_whenSaveThrowsUnexpectedException_rethrowsAndRetainsOpenFolder() {
    val crashedLaunch = launchOpenStore()
    savedSpans[crashedLaunch.currentSessionId] = listOf(testSpan("checkout"))
    nowMillis += 1_000L
    val currentLaunch = launchOpenStore(previousCrashed = true)
    val delegate = JsonSessionSerializer()
    val finalizedStore =
      FinalizedSessionStore(
        storageRoot,
        clockMillis = { nowMillis },
        serializer =
          object : SessionSerializer {
            override fun encode(session: TelemetrySession): ByteArray {
              throw IllegalStateException("unexpected bug")
            }

            override fun decode(bytes: ByteArray): TelemetrySession = delegate.decode(bytes)
          },
      )
    val exporter = RecordingSessionExporter(shouldSucceed = true)
    val uploader =
      CrashTelemetryUploader(
        currentLaunch,
        finalizedStore,
        exporter,
        isCollectionEnabled = { true },
      )

    assertThrows(IllegalStateException::class.java) {
      runBlocking { uploader.uploadPendingSessions() }
    }
    assertThat(exporter.exported).isEmpty()
    assertThat(openSessionDirNames())
      .containsExactly(crashedLaunch.currentSessionId.value, currentLaunch.currentSessionId.value)
  }

  @Test
  fun uploadPendingSessions_whenCrashedSessionHasNoSpans_deletesOpenFolderWithoutSavingOrExporting():
    Unit = runBlocking {
    launchOpenStore()
    nowMillis += 1_000L
    val launch2 = launchOpenStore(previousCrashed = true)
    val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
    val exporter = RecordingSessionExporter(shouldSucceed = true)

    CrashTelemetryUploader(launch2, finalizedStore, exporter, isCollectionEnabled = { true })
      .uploadPendingSessions()

    assertThat(exporter.exported).isEmpty()
    assertThat(openSessionDirNames()).containsExactly(launch2.currentSessionId.value)
    assertThat(finalizedFiles()).isEmpty()
  }

  @Test
  fun uploadPendingSessions_whenExportFails_keepsFinalizedFileAndRetriesOnNextLaunch(): Unit =
    runBlocking {
      val launch1 = launchOpenStore()
      savedSpans[launch1.currentSessionId] = listOf(testSpan("checkout"))

      nowMillis += 1_000L
      val launch2 = launchOpenStore(previousCrashed = true)
      val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
      val exporter = RecordingSessionExporter(shouldSucceed = false)

      CrashTelemetryUploader(launch2, finalizedStore, exporter, isCollectionEnabled = { true })
        .uploadPendingSessions()

      assertThat(openSessionDirNames()).containsExactly(launch2.currentSessionId.value)
      assertThat(exporter.exported.map { it.id }).containsExactly(launch1.currentSessionId)
      assertThat(finalizedFiles()).containsExactly("${launch1.currentSessionId.value}.spans")

      exporter.shouldSucceed = true
      CrashTelemetryUploader(launch2, finalizedStore, exporter, isCollectionEnabled = { true })
        .uploadPendingSessions()

      assertThat(exporter.exported.map { it.id })
        .containsExactly(launch1.currentSessionId, launch1.currentSessionId)
      assertThat(finalizedFiles()).isEmpty()
    }

  @Test
  fun uploadPendingSessions_partialExportFailure_deletesOnlySucceededSessions(): Unit =
    runBlocking {
      val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
      val ids =
        List(3) { index ->
          nowMillis += 1_000L
          TelemetrySessionId.create(nowMillis).also { id ->
            finalizedStore.accept(TelemetrySession(id, listOf(testSpan("crash-$index"))))
          }
        }
      val openStore = launchOpenStore()
      val attempted = mutableListOf<TelemetrySessionId>()
      val exporter = SessionExporter { session ->
        attempted += session.id
        session.id != ids[1]
      }

      CrashTelemetryUploader(openStore, finalizedStore, exporter, isCollectionEnabled = { true })
        .uploadPendingSessions()

      assertThat(attempted).containsExactly(ids[2], ids[1], ids[0]).inOrder()
      assertThat(finalizedFiles()).containsExactly("${ids[1].value}.spans")
    }

  @Test
  fun uploadPendingSessions_exportsFinalizedSessionsNewestFirst(): Unit = runBlocking {
    val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
    val ids =
      List(3) { index ->
        nowMillis += 1_000L
        TelemetrySessionId.create(nowMillis).also { id ->
          finalizedStore.accept(TelemetrySession(id, listOf(testSpan("crash-$index"))))
        }
      }
    val openStore = launchOpenStore()
    val exporter = RecordingSessionExporter(shouldSucceed = true)

    CrashTelemetryUploader(openStore, finalizedStore, exporter, isCollectionEnabled = { true })
      .uploadPendingSessions()

    assertThat(exporter.exported.map { it.id }).containsExactly(ids[2], ids[1], ids[0]).inOrder()
    assertThat(finalizedFiles()).isEmpty()
  }

  @Test
  fun uploadPendingSessions_whenCollectionDisabled_retainsValidFinalizedFileAndUploadsOnceEnabled():
    Unit = runBlocking {
    val launch1 = launchOpenStore()
    savedSpans[launch1.currentSessionId] = listOf(testSpan("checkout"))
    nowMillis += 1_000L
    val launch2 = launchOpenStore(previousCrashed = true)
    val finalizedStore = FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })
    File(storageRoot, "finalized-sessions").apply {
      mkdirs()
      File(this, "${TelemetrySessionId.create(nowMillis).value}.spans").writeText("{corrupt")
    }
    var collectionEnabled = false
    val exporter = RecordingSessionExporter(shouldSucceed = true)
    val uploader = CrashTelemetryUploader(launch2, finalizedStore, exporter) { collectionEnabled }

    uploader.uploadPendingSessions()
    assertThat(exporter.exported).isEmpty()
    assertThat(finalizedFiles()).containsExactly("${launch1.currentSessionId.value}.spans")

    collectionEnabled = true
    uploader.uploadPendingSessions()
    assertThat(exporter.exported.map { it.id }).containsExactly(launch1.currentSessionId)
    assertThat(finalizedFiles()).isEmpty()
  }

  @Test
  fun otlpSessionExporter_convertsSpansToSpanDataAndReturnsTrueOnSuccess(): Unit = runBlocking {
    val inMemoryExporter = InMemorySpanExporter.create()
    val sessionExporter = OtlpSessionExporter(inMemoryExporter)
    val span =
      Span(
        traceId = "11112222333344445555666677778888",
        spanId = "1122334455667788",
        parentSpanId = "8877665544332211",
        startTime = 98_765L,
        name = "checkout",
        attributes = mapOf("cart.items" to "3"),
      )

    val succeeded =
      sessionExporter.export(TelemetrySession(TelemetrySessionId.create(nowMillis), listOf(span)))

    assertThat(succeeded).isTrue()
    val exported = inMemoryExporter.finishedSpanItems.single()
    assertThat(exported.traceId).isEqualTo("11112222333344445555666677778888")
    assertThat(exported.spanId).isEqualTo("1122334455667788")
    assertThat(exported.parentSpanId).isEqualTo("8877665544332211")
    assertThat(exported.startEpochNanos).isEqualTo(98_765L)
    assertThat(exported.name).isEqualTo("checkout")
    assertThat(exported.attributes.get(stringKey("cart.items"))).isEqualTo("3")
  }

  @Test
  fun otlpSessionExporter_emptySpans_returnsTrueWithoutCallingSpanExporter(): Unit = runBlocking {
    var called = false
    val exporter =
      object : SpanExporter {
        override fun export(spans: Collection<SpanData>): CompletableResultCode {
          called = true
          return CompletableResultCode.ofFailure()
        }

        override fun flush(): CompletableResultCode = CompletableResultCode.ofSuccess()

        override fun shutdown(): CompletableResultCode = CompletableResultCode.ofSuccess()
      }

    val succeeded =
      OtlpSessionExporter(exporter)
        .export(TelemetrySession(TelemetrySessionId.create(nowMillis), emptyList()))

    assertThat(succeeded).isTrue()
    assertThat(called).isFalse()
  }

  @Test
  fun otlpSessionExporter_returnsFalseWhenSpanExporterFailsOrThrows(): Unit = runBlocking {
    val failingExporter =
      object : SpanExporter {
        override fun export(spans: Collection<SpanData>): CompletableResultCode =
          CompletableResultCode.ofFailure()

        override fun flush(): CompletableResultCode = CompletableResultCode.ofSuccess()

        override fun shutdown(): CompletableResultCode = CompletableResultCode.ofSuccess()
      }
    val throwingExporter =
      object : SpanExporter {
        override fun export(spans: Collection<SpanData>): CompletableResultCode {
          throw IllegalStateException("network unavailable")
        }

        override fun flush(): CompletableResultCode = CompletableResultCode.ofSuccess()

        override fun shutdown(): CompletableResultCode = CompletableResultCode.ofSuccess()
      }

    val session = TelemetrySession(TelemetrySessionId.create(nowMillis), listOf(testSpan("tap")))
    assertThat(OtlpSessionExporter(failingExporter).export(session)).isFalse()
    assertThat(OtlpSessionExporter(throwingExporter).export(session)).isFalse()
  }

  @Test
  fun otlpSessionExporter_awaitsAsyncCompletableResultCodeAndSupportsCancellation(): Unit =
    runBlocking {
      val pendingSuccess = CompletableResultCode()
      val successDeferred =
        async(start = CoroutineStart.UNDISPATCHED) {
          OtlpSessionExporter(returningExporter(pendingSuccess))
            .export(TelemetrySession(TelemetrySessionId.create(nowMillis), listOf(testSpan("ok"))))
        }
      assertThat(successDeferred.isActive).isTrue()
      pendingSuccess.succeed()
      assertThat(successDeferred.await()).isTrue()

      val pendingFailure = CompletableResultCode()
      val failureDeferred =
        async(start = CoroutineStart.UNDISPATCHED) {
          OtlpSessionExporter(returningExporter(pendingFailure))
            .export(
              TelemetrySession(TelemetrySessionId.create(nowMillis), listOf(testSpan("fail")))
            )
        }
      assertThat(failureDeferred.isActive).isTrue()
      pendingFailure.fail()
      assertThat(failureDeferred.await()).isFalse()

      val pendingCancelled = CompletableResultCode()
      val cancelledDeferred =
        async(start = CoroutineStart.UNDISPATCHED) {
          OtlpSessionExporter(returningExporter(pendingCancelled))
            .export(
              TelemetrySession(TelemetrySessionId.create(nowMillis), listOf(testSpan("cancel")))
            )
        }
      assertThat(cancelledDeferred.isActive).isTrue()
      cancelledDeferred.cancel()
      pendingCancelled.succeed()
      assertThat(cancelledDeferred.isCancelled).isTrue()
    }

  private fun returningExporter(result: CompletableResultCode): SpanExporter =
    object : SpanExporter {
      override fun export(spans: Collection<SpanData>): CompletableResultCode = result

      override fun flush(): CompletableResultCode = CompletableResultCode.ofSuccess()

      override fun shutdown(): CompletableResultCode = CompletableResultCode.ofSuccess()
    }

  private fun launchOpenStore(previousCrashed: Boolean = false): OpenSessionStore =
    OpenSessionStore(
        storageRoot,
        openSession = { path ->
          File(path).createNewFile()
          MutationContext(0L)
        },
        clockMillis = { nowMillis },
        recoverSpans = { path ->
          val sessionId = TelemetrySessionId.parse(File(path).parentFile!!.name)!!
          savedSpans[sessionId].orEmpty()
        },
      )
      .also { store ->
        if (previousCrashed) {
          store.markPreviousSessionCrashed()
        }
        store.openCurrentSession()
      }

  private fun openSessionDirNames(): List<String> =
    File(storageRoot, "open-sessions")
      .listFiles { file -> file.isDirectory }
      .orEmpty()
      .map { it.name }
      .sorted()

  private fun finalizedFiles(): List<String> =
    File(storageRoot, "finalized-sessions").list().orEmpty().sorted()

  private fun testSpan(name: String) =
    Span(
      traceId = "0123456789abcdef0123456789abcdef",
      spanId = "fedcba9876543210",
      parentSpanId = "0011223344556677",
      startTime = 1_000L,
      name = name,
      attributes = emptyMap(),
    )

  private class RecordingSessionExporter(var shouldSucceed: Boolean) : SessionExporter {
    val exported = mutableListOf<TelemetrySession>()

    override suspend fun export(session: TelemetrySession): Boolean {
      exported += session
      return shouldSucceed
    }
  }
}
