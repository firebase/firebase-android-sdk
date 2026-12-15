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

import android.os.Build
import android.os.StrictMode
import android.os.strictmode.DiskReadViolation
import android.os.strictmode.DiskWriteViolation
import android.os.strictmode.NetworkViolation
import android.os.strictmode.Violation
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Instrumentation tests covering the threading models exercised by `firebase-crashlytics-telemetry`
 * on Android.
 */
@RunWith(AndroidJUnit4::class)
class CrashTelemetryThreadingTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private val storageRoot: File
    get() = tempFolder.root

  @Before
  fun setUp() {
    PersistenceContext.shutdown()
  }

  @After
  fun tearDown() {
    PersistenceContext.shutdown()
  }

  @SdkSuppress(minSdkVersion = Build.VERSION_CODES.P)
  @Test
  fun uploadPendingSessions_underBackgroundStrictModePolicy_hasNoViolations() {
    var nowMillis = BASE_TIMESTAMP_MILLIS
    val crashedStore = newOpenStore(clockMillis = { nowMillis })
    val crashedContext = crashedStore.openCurrentSession()
    crashedContext.addSpan(
      testSpan(id = 1, name = "crashed-checkout", attributes = mapOf("order.id" to "ord-101"))
    )
    PersistenceContext.shutdown()

    val finalizedStore = newFinalizedStore(clockMillis = { nowMillis })
    nowMillis += SESSION_STEP_MILLIS
    val olderId = TelemetrySessionId.create(nowMillis)
    check(
      finalizedStore.accept(
        TelemetrySession(
          olderId,
          listOf(testSpan(id = 2, name = "older-crash", attributes = mapOf("screen.id" to "home")))
        )
      )
    ) {
      "Failed to save finalized session $olderId"
    }
    nowMillis += SESSION_STEP_MILLIS
    val corruptId = TelemetrySessionId.create(nowMillis)
    File(storageRoot, "finalized-sessions/${corruptId.value}.spans").apply {
      parentFile?.mkdirs()
      writeText("{corrupt")
    }

    nowMillis += SESSION_STEP_MILLIS
    val launchStore = newOpenStore(clockMillis = { nowMillis })
    launchStore.markPreviousSessionCrashed()
    launchStore.openCurrentSession()

    val spanExporter = InMemorySpanExporter.create()
    // TODO: Pass a blocking dispatcher to OtlpSessionExporter once dispatchers are injected.
    val violations = captureBackgroundStrictModeViolations {
      CrashTelemetryUploader(
          launchStore,
          finalizedStore,
          OtlpSessionExporter(spanExporter),
          isCollectionEnabled = { true },
        )
        .uploadPendingSessions()
    }

    assertNoViolations("Unexpected background StrictMode violations", violations)
    assertThat(spanExporter.finishedSpanItems.map { it.name })
      .containsExactly("older-crash", "crashed-checkout")
    assertThat(finalizedFileNames()).isEmpty()
  }

  @Test
  fun concurrentUploadAndMultiThreadActiveWrites_preserveAllSpansWithoutCorruption() {
    var nowMillis = BASE_TIMESTAMP_MILLIS

    val crashCount = 3
    val expectedCrashedNames = mutableListOf<String>()
    repeat(crashCount) { crashIndex ->
      nowMillis += SESSION_STEP_MILLIS
      val store = newOpenStore(clockMillis = { nowMillis })
      if (crashIndex > 0) {
        store.markPreviousSessionCrashed()
      }
      val context = store.openCurrentSession()
      val spanName = "prior-crash-$crashIndex"
      context.addSpan(
        testSpan(
          id = crashIndex + 1,
          name = spanName,
          attributes = mapOf("crash.seq" to "seq-$crashIndex")
        )
      )
      expectedCrashedNames += spanName
      PersistenceContext.shutdown()
    }

    nowMillis += SESSION_STEP_MILLIS
    val activeStore = newOpenStore(clockMillis = { nowMillis })
    activeStore.markPreviousSessionCrashed()
    val activeContext = activeStore.openCurrentSession()
    val finalizedStore = newFinalizedStore(clockMillis = { nowMillis })
    val spanExporter = InMemorySpanExporter.create()

    val writerCount = 4
    val spansPerWriter = 15
    val startGate = CountDownLatch(1)
    val failure = AtomicReference<Throwable?>(null)
    fun recordFailure(error: Throwable) {
      if (!failure.compareAndSet(null, error)) {
        failure.get()?.addSuppressed(error)
      }
    }
    val workers = mutableListOf<Thread>()
    try {
      workers +=
        thread(name = "concurrent-uploader") {
          try {
            check(startGate.await(5, TimeUnit.SECONDS)) { "Timed out waiting to start uploader" }
            runBlocking {
              CrashTelemetryUploader(
                  activeStore,
                  finalizedStore,
                  OtlpSessionExporter(spanExporter),
                  isCollectionEnabled = { true },
                )
                .uploadPendingSessions()
            }
          } catch (t: Throwable) {
            recordFailure(t)
          }
        }
      repeat(writerCount) { writerIndex ->
        workers +=
          thread(name = "active-writer-$writerIndex") {
            try {
              check(startGate.await(5, TimeUnit.SECONDS)) {
                "Timed out waiting to start writer $writerIndex"
              }
              repeat(spansPerWriter) { itemIndex ->
                val span =
                  testSpan(
                    id = crashCount + 1 + writerIndex * spansPerWriter + itemIndex,
                    name = "writer-$writerIndex-item-$itemIndex",
                    attributes = mapOf("writer.tag" to "w$writerIndex-i$itemIndex"),
                  )
                activeContext.addSpan(span)
                activeContext.setAttributeOnSpan(span.spanId, "phase.tag", "updated-$itemIndex")
                if (itemIndex % 2 == 0) {
                  // Span does not expose endTime; still exercises concurrent endSpan calls.
                  activeContext.endSpan(span.spanId)
                }
              }
            } catch (t: Throwable) {
              recordFailure(t)
            }
          }
      }

      startGate.countDown()
      val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
      for (worker in workers) {
        val remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
        if (remainingMillis > 0) {
          worker.join(remainingMillis)
        }
      }
      val hungWorkers = workers.filter { it.isAlive }.map { it.name }
      assertWithMessage(
          "Workers did not finish before timeout (failure=${failure.get()}): $hungWorkers"
        )
        .that(hungWorkers)
        .isEmpty()
      assertThat(failure.get()).isNull()
    } finally {
      startGate.countDown()
      val liveWorkers = workers.filter { it.isAlive }
      liveWorkers.forEach(Thread::interrupt)
      liveWorkers.forEach { it.join(5_000) }
    }

    assertThat(spanExporter.finishedSpanItems.map { it.name })
      .containsExactlyElementsIn(expectedCrashedNames)
    assertThat(finalizedFileNames()).isEmpty()
    assertThat(openSessionDirNames()).containsExactly(activeStore.currentSessionId.value)

    PersistenceContext.shutdown()
    val recoveredAttributes =
      PersistenceContext.recoverSpans(activeStore.currentSpanFile().absolutePath).associate {
        it.name to it.attributes
      }
    val expectedAttributes = buildMap {
      for (writerIndex in 0 until writerCount) {
        for (itemIndex in 0 until spansPerWriter) {
          put(
            "writer-$writerIndex-item-$itemIndex",
            mapOf("writer.tag" to "w$writerIndex-i$itemIndex", "phase.tag" to "updated-$itemIndex"),
          )
        }
      }
    }
    assertThat(recoveredAttributes).containsExactlyEntriesIn(expectedAttributes)
  }

  @SdkSuppress(minSdkVersion = Build.VERSION_CODES.P)
  @Test
  fun openSessionStoreStartup_onMainThread_hasNoNetworkViolations() {
    var nowMillis = BASE_TIMESTAMP_MILLIS
    val previousStore = newOpenStore(clockMillis = { nowMillis })
    previousStore.openCurrentSession().addSpan(testSpan(id = 1, name = "prev-launch"))
    PersistenceContext.shutdown()

    nowMillis += SESSION_STEP_MILLIS
    val currentStore = newOpenStore(clockMillis = { nowMillis })
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val violations = Collections.synchronizedList(mutableListOf<Violation>())
    val previousPolicy = AtomicReference<StrictMode.ThreadPolicy>()
    try {
      instrumentation.runOnMainSync {
        previousPolicy.set(StrictMode.getThreadPolicy())
        val policy =
          StrictMode.ThreadPolicy.Builder()
            .detectAll()
            .penaltyListener(Runnable::run) { violation -> violations += violation }
            .build()
        StrictMode.setThreadPolicy(policy)
        currentStore.markPreviousSessionCrashed()
        currentStore.openCurrentSession()
      }
      // Keep the listener policy installed until the main Looper idle handler drains queued
      // thread-policy violations.
      instrumentation.waitForIdleSync()
    } finally {
      previousPolicy.get()?.let { saved ->
        instrumentation.runOnMainSync { StrictMode.setThreadPolicy(saved) }
      }
    }
    val telemetryViolations =
      violations.filter { violation ->
        violation.stackTrace.any { frame -> frame.className.startsWith(TELEMETRY_PACKAGE_PREFIX) }
      }
    val networkViolations = telemetryViolations.filterIsInstance<NetworkViolation>()
    val diskReads = telemetryViolations.count { it is DiskReadViolation }
    val diskWrites = telemetryViolations.count { it is DiskWriteViolation }
    // TODO: Assert zero main-thread disk violations once startup disk I/O moves off the main
    // thread in a follow-up PR.
    assertWithMessage("Expected synchronous startup disk I/O violations to be captured.")
      .that(diskReads + diskWrites)
      .isGreaterThan(0)
    assertNoViolations("Unexpected main-thread network StrictMode violations", networkViolations)
  }

  // Mirrors firebase-common's private ExecutorsRegistrar.bgPolicy() (network, resource mismatches,
  // and unbuffered I/O on API 26+).
  // TODO: Reuse Firebase's @Background executor or policy directly once exposed and wired in.
  private fun captureBackgroundStrictModeViolations(block: suspend () -> Unit): List<Violation> =
    runBlocking {
      val violations = Collections.synchronizedList(mutableListOf<Violation>())
      val executor = Executors.newSingleThreadExecutor()
      try {
        withContext(executor.asCoroutineDispatcher()) {
          val previousPolicy = StrictMode.getThreadPolicy()
          val policy =
            StrictMode.ThreadPolicy.Builder()
              .detectNetwork()
              .detectResourceMismatches()
              .detectUnbufferedIo()
              .penaltyListener(Runnable::run) { violation -> violations += violation }
              .build()
          StrictMode.setThreadPolicy(policy)
          try {
            block()
          } finally {
            StrictMode.setThreadPolicy(previousPolicy)
          }
        }
      } finally {
        executor.shutdownNow()
        executor.awaitTermination(5, TimeUnit.SECONDS)
      }
      violations.toList()
    }

  private fun assertNoViolations(message: String, violations: List<Violation>) {
    assertWithMessage("$message:\n" + violations.joinToString("\n") { Log.getStackTraceString(it) })
      .that(violations)
      .isEmpty()
  }

  private fun newOpenStore(clockMillis: () -> Long): OpenSessionStore =
    OpenSessionStore(
      storageRoot,
      openSession = { filePath -> PersistenceContext.initialize(filePath, MmapSize.SMALL) },
      clockMillis = clockMillis,
    )

  private fun newFinalizedStore(clockMillis: () -> Long): FinalizedSessionStore =
    FinalizedSessionStore(storageRoot, clockMillis = clockMillis)

  private fun openSessionDirNames(): List<String> =
    File(storageRoot, "open-sessions")
      .listFiles { file -> file.isDirectory }
      .orEmpty()
      .map { it.name }
      .sorted()

  private fun finalizedFileNames(): List<String> =
    File(storageRoot, "finalized-sessions").list().orEmpty().sorted()

  private fun testSpan(
    id: Int,
    name: String,
    attributes: Map<String, String> = emptyMap(),
  ): Span =
    Span(
      traceId = "aa%014xbb%014x".format(Locale.US, id, id),
      spanId = "cc%014x".format(Locale.US, id),
      parentSpanId = "0000000000000000",
      startTime = 1_000L + id,
      name = name,
      attributes = attributes,
    )

  private companion object {
    const val TELEMETRY_PACKAGE_PREFIX = "com.google.firebase.crashlytics.telemetry."
    const val SESSION_STEP_MILLIS = 1_000L
    val BASE_TIMESTAMP_MILLIS = TimeUnit.DAYS.toMillis(30)
  }
}
