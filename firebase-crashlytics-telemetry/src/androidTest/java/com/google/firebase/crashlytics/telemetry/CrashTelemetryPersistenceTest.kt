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

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end Android tests exercising [OpenSessionStore], [FinalizedSessionStore], and
 * [CrashTelemetryUploader] against the real native [PersistenceContext] memory-mapped span store.
 */
@RunWith(AndroidJUnit4::class)
class CrashTelemetryPersistenceTest {

  private lateinit var storageRoot: File
  private var nowMillis = 1_700_000_000_000L
  private var nextSpanNumber = 1

  @Before
  fun setUp() {
    PersistenceContext.shutdown()
    val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
    storageRoot = File(targetContext.cacheDir, "crash-telemetry-test-${UUID.randomUUID()}")
    storageRoot.mkdirs()
  }

  @After
  fun tearDown() {
    PersistenceContext.shutdown()
    storageRoot.deleteRecursively()
  }

  @Test
  fun crashedLaunch_recoversRealMmapSpansWhileNewLaunchWrites(): Unit = runBlocking {
    val launch1Store = newOpenStore()
    val launch1Context = launch1Store.openCurrentSession()
    val checkout = testSpan("checkout", attributes = mapOf("cart.items" to "3"))
    val payment = testSpan("payment")
    launch1Context.addSpan(checkout)
    launch1Context.endSpan(checkout.spanId)
    launch1Context.addSpan(payment)
    launch1Context.setAttributeOnSpan(payment.spanId, "payment.method", "card")
    // Leave payment un-ended and shut down to simulate process death mid-span.
    PersistenceContext.shutdown()

    nowMillis += 1_000L
    val launch2Store = newOpenStore()
    launch2Store.markPreviousSessionCrashed()
    val launch2Context = launch2Store.openCurrentSession()
    launch2Context.addSpan(testSpan("launch-2-startup"))

    val finalizedStore = newFinalizedStore()
    val spanExporter = InMemorySpanExporter.create()
    CrashTelemetryUploader(
        launch2Store,
        finalizedStore,
        OtlpSessionExporter(spanExporter),
        isCollectionEnabled = { true },
      )
      .uploadPendingSessions()

    assertThat(openSessionDirNames()).containsExactly(launch2Store.currentSessionId.value)
    assertThat(finalizedStore.pruneAndReadSessions()).isEmpty()
    val exportedSpans = spanExporter.finishedSpanItems.associateBy { it.name }
    assertThat(exportedSpans.keys).containsExactly("checkout", "payment")
    assertThat(exportedSpans.getValue("checkout").attributes.get(stringKey("cart.items")))
      .isEqualTo("3")
    assertThat(exportedSpans.getValue("payment").attributes.get(stringKey("payment.method")))
      .isEqualTo("card")

    // Confirm Launch 2's active mmap kept accepting writes unaffected by recovery.
    launch2Context.addSpan(testSpan("launch-2-home"))
    PersistenceContext.shutdown()
    val launch2Mmap = launch2Store.currentSpanFile()
    assertThat(PersistenceContext.recoverSpans(launch2Mmap.absolutePath).map { it.name })
      .containsExactly("launch-2-startup", "launch-2-home")
  }

  @Test
  fun crashedLaunch_processDiesBeforeFinalize_nextLaunchStillRecoversCrashedFolder() {
    val launch1Store = newOpenStore()
    launch1Store.openCurrentSession().addSpan(testSpan("before-second-crash"))
    PersistenceContext.shutdown()

    // Launch 2 marks Launch 1 as crashed before opening its own folder, then exits before
    // recovery runs.
    nowMillis += 1_000L
    val launch2Store = newOpenStore()
    launch2Store.markPreviousSessionCrashed()
    launch2Store.openCurrentSession().addSpan(testSpan("launch-2-healthy"))
    PersistenceContext.shutdown()

    // Launch 3 deletes healthy Launch 2 while still recovering Launch 1's marked folder.
    nowMillis += 1_000L
    val launch3Store = newOpenStore()
    launch3Store.openCurrentSession()
    launch3Store.prune()
    val recovered = launch3Store.readCrashedSessions()

    assertThat(recovered.map { it.id }).containsExactly(launch1Store.currentSessionId)
    assertThat(recovered.single().spans.map { it.name }).containsExactly("before-second-crash")
    assertThat(openSessionDirNames())
      .containsExactly(launch1Store.currentSessionId.value, launch3Store.currentSessionId.value)
  }

  @Test
  fun separateProcesses_isolateStorageRootsAndResolveCurrentProcessName() {
    val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
    assertThat(resolveProcessName(targetContext)).isNotEmpty()

    val mainRoot = telemetryStorageRootDir(storageRoot, "com.example.app")
    val workerRoot = telemetryStorageRootDir(storageRoot, "com.example.app:worker")

    val mainLaunch1 = newOpenStore(mainRoot)
    mainLaunch1.openCurrentSession().addSpan(testSpan("main-live-span"))
    PersistenceContext.shutdown()

    // Worker process starts and prunes/recovers in its own root; main process's open folder must
    // stay intact.
    nowMillis += 1_000L
    val workerLaunch1 = newOpenStore(workerRoot)
    workerLaunch1.openCurrentSession().addSpan(testSpan("worker-span"))
    workerLaunch1.prune()
    assertThat(workerLaunch1.readCrashedSessions()).isEmpty()
    PersistenceContext.shutdown()

    // Main process restarts after a crash and still recovers its own launch.
    nowMillis += 1_000L
    val mainLaunch2 = newOpenStore(mainRoot)
    mainLaunch2.markPreviousSessionCrashed()
    mainLaunch2.openCurrentSession()
    mainLaunch2.prune()
    val recoveredMain = mainLaunch2.readCrashedSessions()
    assertThat(recoveredMain.map { it.id }).containsExactly(mainLaunch1.currentSessionId)
    assertThat(recoveredMain.single().spans.map { it.name }).containsExactly("main-live-span")
  }

  @Test
  fun finalizedCrash_savedBeforeOpenFolderDeleted_isIdempotentOnNextLaunch(): Unit = runBlocking {
    val launch1Store = newOpenStore()
    launch1Store.openCurrentSession().addSpan(testSpan("crash-1"))
    PersistenceContext.shutdown()

    val finalizedStore = newFinalizedStore()
    nowMillis += 1_000L
    val launch2Store = newOpenStore()
    launch2Store.markPreviousSessionCrashed()
    launch2Store.openCurrentSession()
    // Save to finalized-sessions/, then simulate dying before deleting the open folder.
    launch2Store.prune()
    val firstRecovered = launch2Store.readCrashedSessions().single()
    assertThat(finalizedStore.accept(firstRecovered)).isTrue()
    PersistenceContext.shutdown()

    nowMillis += 1_000L
    val launch3Store = newOpenStore()
    launch3Store.openCurrentSession()
    CrashTelemetryUploader(
        launch3Store,
        finalizedStore,
        SessionExporter { false },
        isCollectionEnabled = { true },
      )
      .uploadPendingSessions()

    assertThat(openSessionDirNames()).containsExactly(launch3Store.currentSessionId.value)
    val pending = finalizedStore.pruneAndReadSessions()
    assertThat(pending.map { it.id }).containsExactly(launch1Store.currentSessionId)
    assertThat(pending.single().spans.map { it.name }).containsExactly("crash-1")
  }

  @Test
  fun consecutiveCrashes_retainsFourNewestFinalizedCrashesNewestFirst(): Unit = runBlocking {
    val finalizedStore = newFinalizedStore()
    val neverExport = SessionExporter { false }

    for (crashNumber in 1..5) {
      nowMillis += 1_000L
      val store = newOpenStore()
      if (crashNumber > 1) {
        store.markPreviousSessionCrashed()
      }
      val context = store.openCurrentSession()
      if (crashNumber > 1) {
        CrashTelemetryUploader(
            store,
            finalizedStore,
            neverExport,
            isCollectionEnabled = { true },
          )
          .uploadPendingSessions()
      }
      context.addSpan(testSpan("crash-$crashNumber"))
      PersistenceContext.shutdown()
    }

    nowMillis += 1_000L
    val recoveryStore = newOpenStore()
    recoveryStore.markPreviousSessionCrashed()
    recoveryStore.openCurrentSession()
    CrashTelemetryUploader(
        recoveryStore,
        finalizedStore,
        neverExport,
        isCollectionEnabled = { true },
      )
      .uploadPendingSessions()

    assertThat(finalizedStore.pruneAndReadSessions().map { it.spans.single().name })
      .containsExactly("crash-5", "crash-4", "crash-3", "crash-2")
      .inOrder()
  }

  @Test
  fun corruptedEarlierMmap_isCleanedUpWithoutAffectingActiveLaunch(): Unit = runBlocking {
    val launch1Store = newOpenStore()
    launch1Store.openCurrentSession().addSpan(testSpan("valid-span"))
    PersistenceContext.shutdown()

    launch1Store.currentSpanFile().writeBytes("broken-mmap".toByteArray(Charsets.UTF_8))

    nowMillis += 1_000L
    val launch2Store = newOpenStore()
    launch2Store.markPreviousSessionCrashed()
    val launch2Context = launch2Store.openCurrentSession()
    launch2Context.addSpan(testSpan("active-after-corruption"))

    val finalizedStore = newFinalizedStore()
    val spanExporter = InMemorySpanExporter.create()
    CrashTelemetryUploader(
        launch2Store,
        finalizedStore,
        OtlpSessionExporter(spanExporter),
        isCollectionEnabled = { true },
      )
      .uploadPendingSessions()

    assertThat(spanExporter.finishedSpanItems).isEmpty()
    assertThat(openSessionDirNames()).containsExactly(launch2Store.currentSessionId.value)
    assertThat(finalizedStore.pruneAndReadSessions()).isEmpty()

    PersistenceContext.shutdown()
    val launch2Mmap = launch2Store.currentSpanFile()
    assertThat(PersistenceContext.recoverSpans(launch2Mmap.absolutePath).map { it.name })
      .containsExactly("active-after-corruption")
  }

  private fun newOpenStore(root: File = storageRoot): OpenSessionStore =
    OpenSessionStore(
      root,
      openSession = { filePath -> PersistenceContext.initialize(filePath, MmapSize.SMALL) },
      clockMillis = { nowMillis },
    )

  private fun newFinalizedStore(): FinalizedSessionStore =
    FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })

  private fun openSessionDirNames(): List<String> =
    File(storageRoot, "open-sessions")
      .listFiles { file -> file.isDirectory }
      .orEmpty()
      .map { it.name }
      .sorted()

  private fun testSpan(
    name: String,
    startTime: Long = 1_000L,
    attributes: Map<String, String> = emptyMap(),
  ): Span {
    val id = nextSpanNumber++
    return Span(
      traceId = "%032x".format(Locale.US, id),
      spanId = "%016x".format(Locale.US, id),
      parentSpanId = "0000000000000000",
      startTime = startTime,
      name = name,
      attributes = attributes,
    )
  }
}
