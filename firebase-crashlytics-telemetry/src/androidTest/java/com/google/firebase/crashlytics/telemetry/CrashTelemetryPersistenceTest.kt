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
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.trace.SdkTracerProvider
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end Android tests exercising [OpenSessionStore] and [FinalizedSessionStore] against the
 * real native [PersistenceContext] memory-mapped span store.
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
  fun crashedLaunch_recoversRealMmapSpansWhileNewLaunchWrites() {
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
    val launch2Context = launch2Store.openCurrentSession()
    launch2Context.addSpan(testSpan("launch-2-startup"))

    val finalizedStore = newFinalizedStore()
    launch2Store.markPreviousSessionCrashed()
    val recovered = launch2Store.recoverCrashedSessions()
    assertThat(recovered.map { it.telemetrySessionId })
      .containsExactly(launch1Store.currentTelemetrySessionId)
    for (session in recovered) {
      assertThat(finalizedStore.save(session)).isTrue()
      launch2Store.delete(session.telemetrySessionId)
    }

    assertThat(openSessionIds()).containsExactly(launch2Store.currentTelemetrySessionId)
    val saved = finalizedStore.loadSessions().single()
    assertThat(saved.telemetrySessionId).isEqualTo(launch1Store.currentTelemetrySessionId)
    val savedSpans = saved.spans.associateBy { it.name }
    assertThat(savedSpans.keys).containsExactly("checkout", "payment")
    assertThat(savedSpans.getValue("checkout").attributes["cart.items"]).isEqualTo("3")
    assertThat(savedSpans.getValue("payment").attributes["payment.method"]).isEqualTo("card")

    // Confirm Launch 2's active mmap kept accepting writes unaffected by recovery.
    launch2Context.addSpan(testSpan("launch-2-home"))
    PersistenceContext.shutdown()
    val launch2Mmap = sessionMmapFile(launch2Store.currentTelemetrySessionId)
    assertThat(PersistenceContext.recoverSpans(launch2Mmap.absolutePath).map { it.name })
      .containsExactly("launch-2-startup", "launch-2-home")
  }

  @Test
  fun crashedLaunch_processDiesBeforeFinalize_nextLaunchStillRecoversCrashedFolder() {
    val launch1Store = newOpenStore()
    launch1Store.openCurrentSession().addSpan(testSpan("before-second-crash"))
    PersistenceContext.shutdown()

    // Launch 2 marks Launch 1 as crashed before opening its own folder, then exits before
    // recoverCrashedSessions() or FinalizedSessionStore.save() runs.
    nowMillis += 1_000L
    val launch2Store = newOpenStore()
    launch2Store.markPreviousSessionCrashed()
    launch2Store.openCurrentSession().addSpan(testSpan("launch-2-healthy"))
    PersistenceContext.shutdown()

    // Launch 3 deletes healthy Launch 2 while still recovering Launch 1's marked folder.
    nowMillis += 1_000L
    val launch3Store = newOpenStore()
    launch3Store.openCurrentSession()
    val secondAttempt = launch3Store.recoverCrashedSessions()
    assertThat(secondAttempt.map { it.telemetrySessionId })
      .containsExactly(launch1Store.currentTelemetrySessionId)
    assertThat(secondAttempt.single().spans.map { it.name }).containsExactly("before-second-crash")
    assertThat(openSessionIds())
      .containsExactly(
        launch1Store.currentTelemetrySessionId,
        launch3Store.currentTelemetrySessionId,
      )
  }

  @Test
  fun separateProcesses_isolateStorageRootsAndResolveCurrentProcessName() {
    val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
    assertThat(resolveProcessName(targetContext)).isNotEmpty()

    val mainRoot = telemetryStorageRootDir(storageRoot, "com.example.app")
    val workerRoot = telemetryStorageRootDir(storageRoot, "com.example.app:worker")

    val mainLaunch1 = OpenSessionStore(mainRoot, MmapSize.SMALL, clockMillis = { nowMillis })
    mainLaunch1.openCurrentSession().addSpan(testSpan("main-live-span"))
    PersistenceContext.shutdown()

    // Worker process starts and prunes/recovers in its own root; main process's open folder must
    // stay intact.
    nowMillis += 1_000L
    val workerLaunch1 = OpenSessionStore(workerRoot, MmapSize.SMALL, clockMillis = { nowMillis })
    workerLaunch1.openCurrentSession().addSpan(testSpan("worker-span"))
    assertThat(workerLaunch1.recoverCrashedSessions()).isEmpty()
    PersistenceContext.shutdown()

    // Main process restarts after a crash and still recovers its own launch.
    nowMillis += 1_000L
    val mainLaunch2 = OpenSessionStore(mainRoot, MmapSize.SMALL, clockMillis = { nowMillis })
    mainLaunch2.markPreviousSessionCrashed()
    mainLaunch2.openCurrentSession()
    val recoveredMain = mainLaunch2.recoverCrashedSessions()
    assertThat(recoveredMain.map { it.telemetrySessionId })
      .containsExactly(mainLaunch1.currentTelemetrySessionId)
    assertThat(recoveredMain.single().spans.map { it.name }).containsExactly("main-live-span")
  }

  @Test
  fun finalizedCrash_savedBeforeOpenFolderDeleted_isIdempotentOnNextLaunch() {
    val launch1Store = newOpenStore()
    launch1Store.openCurrentSession().addSpan(testSpan("crash-1"))
    PersistenceContext.shutdown()

    val finalizedStore = newFinalizedStore()
    nowMillis += 1_000L
    val launch2Store = newOpenStore()
    launch2Store.openCurrentSession()
    launch2Store.markPreviousSessionCrashed()
    val recovered = launch2Store.recoverCrashedSessions().single()
    // Save to finalized-sessions/, then simulate dying before deleting the open folder.
    assertThat(finalizedStore.save(recovered)).isTrue()
    PersistenceContext.shutdown()

    nowMillis += 1_000L
    val launch3Store = newOpenStore()
    launch3Store.openCurrentSession()
    val retry = launch3Store.recoverCrashedSessions().single()
    assertThat(retry.telemetrySessionId).isEqualTo(launch1Store.currentTelemetrySessionId)
    assertThat(finalizedStore.save(retry)).isTrue()
    launch3Store.delete(retry.telemetrySessionId)

    assertThat(openSessionIds()).containsExactly(launch3Store.currentTelemetrySessionId)
    val pending = finalizedStore.loadSessions()
    assertThat(pending.map { it.telemetrySessionId })
      .containsExactly(launch1Store.currentTelemetrySessionId)
    assertThat(pending.single().spans.map { it.name }).containsExactly("crash-1")
  }

  @Test
  fun consecutiveCrashes_retainsFourNewestFinalizedCrashesNewestFirst() {
    val finalizedStore = newFinalizedStore()

    for (crashNumber in 1..5) {
      nowMillis += 1_000L
      val store = newOpenStore()
      val context = store.openCurrentSession()
      if (crashNumber > 1) {
        store.markPreviousSessionCrashed()
        for (session in store.recoverCrashedSessions()) {
          assertThat(finalizedStore.save(session)).isTrue()
          store.delete(session.telemetrySessionId)
        }
      }
      context.addSpan(testSpan("crash-$crashNumber"))
      PersistenceContext.shutdown()
    }

    nowMillis += 1_000L
    val recoveryStore = newOpenStore()
    recoveryStore.openCurrentSession()
    recoveryStore.markPreviousSessionCrashed()
    for (session in recoveryStore.recoverCrashedSessions()) {
      assertThat(finalizedStore.save(session)).isTrue()
      recoveryStore.delete(session.telemetrySessionId)
    }

    assertThat(finalizedStore.loadSessions().map { it.spans.single().name })
      .containsExactly("crash-5", "crash-4", "crash-3", "crash-2")
      .inOrder()
  }

  @Test
  fun corruptedEarlierMmap_isCleanedUpWithoutAffectingActiveLaunch() {
    val launch1Store = newOpenStore()
    launch1Store.openCurrentSession().addSpan(testSpan("valid-span"))
    PersistenceContext.shutdown()

    sessionMmapFile(launch1Store.currentTelemetrySessionId)
      .writeBytes("broken-mmap".toByteArray(Charsets.UTF_8))

    nowMillis += 1_000L
    val launch2Store = newOpenStore()
    val launch2Context = launch2Store.openCurrentSession()
    launch2Context.addSpan(testSpan("active-after-corruption"))

    launch2Store.markPreviousSessionCrashed()
    assertThat(launch2Store.recoverCrashedSessions()).isEmpty()
    assertThat(openSessionIds()).containsExactly(launch2Store.currentTelemetrySessionId)

    PersistenceContext.shutdown()
    val launch2Mmap = sessionMmapFile(launch2Store.currentTelemetrySessionId)
    assertThat(PersistenceContext.recoverSpans(launch2Mmap.absolutePath).map { it.name })
      .containsExactly("active-after-corruption")
  }

  @Test
  fun spanProcessor_rapidStartAttributeAndEnd_preservesAllAttributesInOrder() {
    val store = newOpenStore()
    val context = store.openCurrentSession()
    // Pass a multi-threaded dispatcher to verify CrashlyticsSpanProcessor serializes mutations.
    val processor = CrashlyticsSpanProcessor(context, Dispatchers.Default)
    val sdk =
      OpenTelemetrySdk.builder()
        .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(processor).build())
        .build()
    val delegate = CrashlyticsOpenTelemetryDelegate(sdk, processor)
    val tracer = delegate.getTracer("fifo-test")

    val spanCount = 50
    for (i in 1..spanCount) {
      val span = tracer.spanBuilder("span-$i").startSpan()
      span.setAttribute("dynamic.index", "$i")
      span.end()
    }

    assertThat(processor.forceFlush().join(5, TimeUnit.SECONDS).isSuccess).isTrue()
    PersistenceContext.shutdown()

    val currentMmap = sessionMmapFile(store.currentTelemetrySessionId)
    val recovered =
      PersistenceContext.recoverSpans(currentMmap.absolutePath).associateBy { it.name }
    assertThat(recovered).hasSize(spanCount)
    for (i in 1..spanCount) {
      assertThat(recovered.getValue("span-$i").attributes["dynamic.index"]).isEqualTo("$i")
    }
  }

  private fun newOpenStore(): OpenSessionStore =
    OpenSessionStore(storageRoot, MmapSize.SMALL, clockMillis = { nowMillis })

  private fun newFinalizedStore(): FinalizedSessionStore =
    FinalizedSessionStore(storageRoot, clockMillis = { nowMillis })

  private fun openSessionIds(): List<String> =
    File(storageRoot, "open-sessions").list().orEmpty().sorted()

  private fun sessionMmapFile(telemetrySessionId: String): File =
    File(storageRoot, "open-sessions/$telemetrySessionId/spans.mmap")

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
