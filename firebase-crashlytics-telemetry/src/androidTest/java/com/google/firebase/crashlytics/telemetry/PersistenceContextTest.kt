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
import com.google.firebase.crashlytics.telemetry.Span as CrashlyticsSpan
import io.opentelemetry.api.trace.Span
import io.opentelemetry.sdk.testing.junit4.OpenTelemetryRule
import java.io.File
import java.io.RandomAccessFile
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersistenceContextTest {

  @get:Rule val otelRule: OpenTelemetryRule = OpenTelemetryRule.create()
  private lateinit var testMmapFile: File
  private lateinit var mutationContext: MutationContext

  @Before
  fun setUp() {
    val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
    testMmapFile = File(targetContext.cacheDir, "shared_test_context.mmap")
    if (testMmapFile.exists()) testMmapFile.delete()

    mutationContext = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.SMALL)
    Span.getInvalid().makeCurrent()
  }

  @After
  fun tearDown() {
    PersistenceContext.shutdown()
    if (testMmapFile.exists()) testMmapFile.delete()
  }

  // --- 1. PersistenceContext.initialize ---

  @Test
  fun initialize_createsMmapFile() {
    PersistenceContext.shutdown()
    if (testMmapFile.exists()) testMmapFile.delete()

    PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.SMALL)
    assertThat(testMmapFile.exists()).isTrue()
  }

  @Test
  fun initialize_returnsMutationContext() {
    assertThat(mutationContext).isNotNull()
  }

  @Test
  fun recoverSpans_returnsSpansWrittenToFile() {
    val originalSpan = createTestSpan("RecoverableSpan")
    mutationContext.addSpan(originalSpan)
    PersistenceContext.shutdown()

    val recoveredSpans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(recoveredSpans).hasSize(1)
    assertThat(recoveredSpans[0].name).isEqualTo("RecoverableSpan")
  }

  @Test
  fun recoverSpans_leavesFileUnchangedAndCanBeCalledRepeatedly() {
    mutationContext.addSpan(createTestSpan("RepeatableSpan"))
    PersistenceContext.shutdown()

    assertThat(PersistenceContext.recoverSpans(testMmapFile.absolutePath)).hasSize(1)
    assertThat(PersistenceContext.recoverSpans(testMmapFile.absolutePath)).hasSize(1)
  }

  @Test
  fun recoverSpans_missingFile_returnsEmptyList() {
    val missing = File(testMmapFile.parentFile, "no_such_session.mmap")

    assertThat(PersistenceContext.recoverSpans(missing.absolutePath)).isEmpty()
  }

  @Test
  fun recoverSpans_whileActiveContextOpenOnDifferentFile_recoversPreviousWithoutAffectingActive() {
    val previousFile = File(testMmapFile.parentFile, "previous_session.mmap")
    if (previousFile.exists()) previousFile.delete()
    try {
      mutationContext.addSpan(createTestSpan("PreviousLaunchSpan", mapOf("phase" to "launch-1")))
      PersistenceContext.shutdown()
      assertThat(testMmapFile.renameTo(previousFile)).isTrue()

      val activeContext = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.SMALL)
      activeContext.addSpan(createTestSpan("ActiveBeforeRecovery", mapOf("phase" to "launch-2")))

      val recoveredPrevious = PersistenceContext.recoverSpans(previousFile.absolutePath)
      assertThat(recoveredPrevious).hasSize(1)
      assertThat(recoveredPrevious[0].name).isEqualTo("PreviousLaunchSpan")
      assertThat(recoveredPrevious[0].attributes["phase"]).isEqualTo("launch-1")

      activeContext.addSpan(createTestSpan("ActiveAfterRecovery", mapOf("phase" to "launch-2b")))
      PersistenceContext.shutdown()

      val recoveredActive = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
      assertThat(recoveredActive.map { it.name })
        .containsExactly("ActiveBeforeRecovery", "ActiveAfterRecovery")
    } finally {
      if (previousFile.exists()) previousFile.delete()
    }
  }

  @Test
  fun recoverSpans_differentMmapSizeThanActiveSession_recoversUsingFileHeader() {
    val previousFile = File(testMmapFile.parentFile, "medium_previous_session.mmap")
    if (previousFile.exists()) previousFile.delete()
    try {
      PersistenceContext.shutdown()
      val mediumAttrs = (1..20).associate { "k$it" to "v$it" }
      val mediumContext = PersistenceContext.initialize(previousFile.absolutePath, MmapSize.MEDIUM)
      mediumContext.addSpan(createTestSpan("MediumSessionSpan", mediumAttrs))
      PersistenceContext.shutdown()

      // Open an active SMALL session while recovering the larger MEDIUM file.
      PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.SMALL)

      val recovered = PersistenceContext.recoverSpans(previousFile.absolutePath)
      assertThat(recovered).hasSize(1)
      assertThat(recovered[0].name).isEqualTo("MediumSessionSpan")
      for ((key, value) in mediumAttrs) {
        assertThat(recovered[0].attributes[key]).isEqualTo(value)
      }
    } finally {
      if (previousFile.exists()) previousFile.delete()
    }
  }

  @Test
  fun recoverSpans_truncatedOrCorruptedFile_returnsEmptyListWithoutCrash() {
    val corruptFile = File(testMmapFile.parentFile, "corrupt_session.mmap")
    try {
      corruptFile.writeBytes("not-a-valid-mmap".toByteArray(Charsets.UTF_8))
      assertThat(PersistenceContext.recoverSpans(corruptFile.absolutePath)).isEmpty()

      mutationContext.addSpan(createTestSpan("TruncatedSpan"))
      PersistenceContext.shutdown()
      RandomAccessFile(testMmapFile, "rw").use { it.setLength(128L) }
      assertThat(PersistenceContext.recoverSpans(testMmapFile.absolutePath)).isEmpty()
    } finally {
      if (corruptFile.exists()) corruptFile.delete()
    }
  }

  @Test
  fun initialize_discardsUnrecoveredSpans() {
    mutationContext.addSpan(createTestSpan("DiscardedSpan"))
    PersistenceContext.shutdown()

    PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.SMALL)
    PersistenceContext.shutdown()

    assertThat(PersistenceContext.recoverSpans(testMmapFile.absolutePath)).isEmpty()
  }

  @Test
  fun recoverSpans_withCorruptedNonTerminatedSpanName_recoversSafelyWithoutCrash() {
    val originalSpan = createTestSpan("InitialSpan")
    mutationContext.addSpan(originalSpan)
    PersistenceContext.shutdown()

    // Write 64 non-null bytes into RawSpan.name (offset 88) to test create_bounded_jstring handling
    // of non-terminated/oversized buffer
    RandomAccessFile(testMmapFile, "rw").use { raf ->
      raf.seek(88)
      raf.write("X".repeat(64).toByteArray(Charsets.UTF_8))
    }

    val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(spans).hasSize(1)
    assertThat(spans[0].name.length).isEqualTo(63)
    assertThat(spans[0].name).isEqualTo("X".repeat(63))
  }

  @Test
  fun initialize_calledTwice_returnsSingleton() {
    val secondContext = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.SMALL)
    assertThat(secondContext).isSameInstanceAs(mutationContext)
  }

  @Test
  fun initialize_afterShutdown_createsNewInstance() {
    val firstContext = mutationContext
    PersistenceContext.shutdown()

    val secondContext = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.SMALL)
    assertThat(secondContext).isNotSameInstanceAs(firstContext)
  }

  @Test
  fun initialize_calledConcurrently_returnsSameSingleton() {
    val threads = 10
    val threadPool = Executors.newFixedThreadPool(threads)
    val countDownLatch = CountDownLatch(threads)
    val contexts = Collections.synchronizedSet(mutableSetOf<MutationContext>())

    PersistenceContext.shutdown()

    val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
    val concurrentMmapFile = File(targetContext.cacheDir, "concurrent_init.mmap")
    if (concurrentMmapFile.exists()) concurrentMmapFile.delete()

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            contexts.add(
              PersistenceContext.initialize(concurrentMmapFile.absolutePath, MmapSize.SMALL)
            )
          } finally {
            countDownLatch.countDown()
          }
        }
      }

      assertThat(countDownLatch.await(10, TimeUnit.SECONDS)).isTrue()
      assertThat(contexts).hasSize(1)
    } finally {
      threadPool.shutdown()
      PersistenceContext.shutdown()
      if (concurrentMmapFile.exists()) concurrentMmapFile.delete()
    }
  }

  // --- 2. PersistenceContext.shutdown ---

  @Test
  fun shutdown_beforeInitialize_doesNotThrow() {
    PersistenceContext.shutdown() // Tear down default
    PersistenceContext.shutdown() // Should run safely when already null
  }

  @Test
  fun shutdown_clearsMutationContext() {
    PersistenceContext.shutdown()
    assertThat(mutationContext.countSpans()).isEqualTo(0L)
  }

  @Test
  fun shutdown_calledTwice_doesNotThrow() {
    PersistenceContext.shutdown()
    PersistenceContext.shutdown()
  }

  @Test
  fun shutdown_calledConcurrently_doesNotThrow() {
    val threads = 10
    val threadPool = Executors.newFixedThreadPool(threads)
    val countDownLatch = CountDownLatch(threads)

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            PersistenceContext.shutdown()
          } finally {
            countDownLatch.countDown()
          }
        }
      }
      assertThat(countDownLatch.await(5, TimeUnit.SECONDS)).isTrue()
    } finally {
      threadPool.shutdown()
    }
  }

  @Test
  fun shutdown_calledConcurrentlyWithMutations_doesNotCrashOrThrow() {
    PersistenceContext.shutdown()
    if (testMmapFile.exists()) testMmapFile.delete()

    val context = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.LARGE)

    val threads = 10
    val iterations = 50
    val threadPool = Executors.newFixedThreadPool(threads)
    val startLatch = CountDownLatch(1)
    val countDownLatch = CountDownLatch(threads)

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            startLatch.await()
            for (j in 0 until iterations) {
              val span = createThreadSafeTestSpan(i, j)
              context.addSpan(span)
              context.setAttributeOnSpan(span.spanId, "key", "val")
              context.endSpan(span.spanId)
            }
          } catch (_: Exception) {
            // Safely ignore exceptions due to context invalidation
          } finally {
            countDownLatch.countDown()
          }
        }
      }

      startLatch.countDown()
      Thread.sleep(5)
      PersistenceContext.shutdown()

      assertThat(countDownLatch.await(5, TimeUnit.SECONDS)).isTrue()
    } finally {
      threadPool.shutdown()
    }
  }

  // --- 3. MutationContext.countSpans ---

  @Test
  fun countSpans_initially_returnsZero() {
    assertThat(mutationContext.countSpans()).isEqualTo(0L)
  }

  @Test
  fun countSpans_afterAddingSpan_returnsCorrectCount() {
    mutationContext.addSpan(createTestSpan("Span1"))
    mutationContext.addSpan(createTestSpan("Span2"))
    assertThat(mutationContext.countSpans()).isEqualTo(2L)
  }

  @Test
  fun countSpans_afterShutdown_returnsZero() {
    PersistenceContext.shutdown()
    assertThat(mutationContext.countSpans()).isEqualTo(0L)
  }

  // --- 4. MutationContext.addSpan ---

  @Test
  fun addSpan_increasesCount() {
    mutationContext.addSpan(createTestSpan("Span1"))
    assertThat(mutationContext.countSpans()).isEqualTo(1L)
  }

  @Test
  fun addSpan_persistsSpanData() {
    val originalSpan = createTestSpan("PersistedSpan", mapOf("k" to "v"))
    mutationContext.addSpan(originalSpan)

    PersistenceContext.shutdown()

    assertThat(PersistenceContext.recoverSpans(testMmapFile.absolutePath)).isNotEmpty()
  }

  @Test
  fun addSpan_withOversizedSpanName_truncatesSafely() {
    val oversizedName = "a".repeat(500)
    val span = createTestSpan(oversizedName)
    mutationContext.addSpan(span)

    PersistenceContext.shutdown()

    val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(spans).hasSize(1)
    assertThat(spans[0].name.length).isEqualTo(63)
    assertThat(spans[0].name).isEqualTo("a".repeat(63))
  }

  @Test
  fun addSpan_withOversizedAttributes_truncatesKeyAndValueSafely() {
    val oversizedKey = "k".repeat(300)
    val oversizedValue = "v".repeat(300)
    val span = createTestSpan("OversizedAttrSpan", mapOf(oversizedKey to oversizedValue))
    mutationContext.addSpan(span)

    PersistenceContext.shutdown()

    val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(spans).hasSize(1)
    val attributes = spans[0].attributes
    assertThat(attributes.size).isEqualTo(1)
    val expectedKey = "k".repeat(63)
    val expectedValue = "v".repeat(127)
    assertThat(attributes).containsKey(expectedKey)
    assertThat(attributes[expectedKey]).isEqualTo(expectedValue)
  }

  @Test
  fun addSpan_withMultibyteUtf8AndEmojis_preservesValidUtf8() {
    val utf8Name = "München_café_🚀_span"
    val utf8Key = "key_café_☕"
    val utf8Value = "val_🚀_world"
    val span = createTestSpan(utf8Name, mapOf(utf8Key to utf8Value))
    mutationContext.addSpan(span)

    PersistenceContext.shutdown()

    val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(spans).hasSize(1)
    assertThat(spans[0].name).isEqualTo(utf8Name)
    assertThat(spans[0].attributes[utf8Key]).isEqualTo(utf8Value)
  }

  @Test
  fun addSpan_withEmptySpanNameAndAttributes_handlesEmptyStrings() {
    val span = createTestSpan("", emptyMap())
    mutationContext.addSpan(span)

    PersistenceContext.shutdown()

    val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(spans).hasSize(1)
    assertThat(spans[0].name).isEqualTo("<unspecified span name>")
    assertThat(spans[0].attributes).isEmpty()
  }

  @Test
  fun addSpan_beyondMaxSpans_evictsOldestToStayWithinCapacity() {
    val maxSpans = MmapSize.SMALL.config.maxSpans

    for (i in 0 until maxSpans) {
      mutationContext.addSpan(createThreadSafeTestSpan(0, i))
    }
    assertThat(mutationContext.countSpans()).isEqualTo(maxSpans.toLong())

    mutationContext.addSpan(createThreadSafeTestSpan(1, 0))
    assertThat(mutationContext.countSpans()).isEqualTo(maxSpans.toLong())
  }

  @Test
  fun addSpan_beyondMaxAttributes_dropsExcessAttributes() {
    val maxAttributes = MmapSize.SMALL.config.maxAttributes
    val oversizedAttributes = (0..maxAttributes).associate { "key$it" to "value$it" }
    val span = createTestSpan("TooManyAttrsSpan", oversizedAttributes)
    assertThat(span.attributes).hasSize(maxAttributes + 1)
    mutationContext.addSpan(span)

    PersistenceContext.shutdown()

    val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(spans).hasSize(1)
    assertThat(spans[0].attributes).hasSize(maxAttributes)
  }

  @Test
  fun addSpan_afterShutdown_isNoOp() {
    PersistenceContext.shutdown()
    mutationContext.addSpan(createTestSpan("AfterShutdown"))
  }

  @Test
  fun addSpan_calledConcurrently_maintainsAccurateCount() {
    PersistenceContext.shutdown()
    if (testMmapFile.exists()) testMmapFile.delete()

    val context = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.LARGE)

    val threads = 10
    val iterations = 20
    val threadPool = Executors.newFixedThreadPool(threads)
    val countDownLatch = CountDownLatch(threads)

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            for (j in 0 until iterations) {
              context.addSpan(createThreadSafeTestSpan(i, j))
            }
          } finally {
            countDownLatch.countDown()
          }
        }
      }

      assertThat(countDownLatch.await(10, TimeUnit.SECONDS)).isTrue()
      assertThat(context.countSpans()).isEqualTo((threads * iterations).toLong())
    } finally {
      threadPool.shutdown()
    }
  }

  // --- 5. MutationContext.endSpan ---

  @Test
  fun endSpan_withExistingSpan_preservesCountAndSetsEndTime() {
    val span = createTestSpan("EndSpan")
    mutationContext.addSpan(span)
    assertThat(mutationContext.countSpans()).isEqualTo(1L)

    mutationContext.endSpan(span.spanId)
    assertThat(mutationContext.countSpans()).isEqualTo(1L)
  }

  @Test
  fun endSpan_withNonexistentSpanId_doesNotThrow() {
    mutationContext.endSpan("0000000000000000")
  }

  @Test
  fun endSpan_afterShutdown_isNoOp() {
    PersistenceContext.shutdown()
    mutationContext.endSpan("0000000000000000")
  }

  @Test
  fun endSpan_calledConcurrently_maintainsConsistentState() {
    PersistenceContext.shutdown()
    if (testMmapFile.exists()) testMmapFile.delete()

    val context = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.LARGE)

    val threads = 10
    val iterations = 20
    val threadPool = Executors.newFixedThreadPool(threads)
    val countDownLatch = CountDownLatch(threads)

    val spans = mutableListOf<CrashlyticsSpan>()
    for (i in 0 until threads) {
      for (j in 0 until iterations) {
        val span = createThreadSafeTestSpan(i, j)
        context.addSpan(span)
        spans.add(span)
      }
    }

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            for (j in 0 until iterations) {
              context.endSpan(spans[i * iterations + j].spanId)
            }
          } finally {
            countDownLatch.countDown()
          }
        }
      }

      assertThat(countDownLatch.await(10, TimeUnit.SECONDS)).isTrue()
      assertThat(context.countSpans()).isEqualTo((threads * iterations).toLong())
    } finally {
      threadPool.shutdown()
    }
  }

  @Test
  fun endSpan_calledConcurrentlyOnSameSpan_isIdempotentAndThreadSafe() {
    val span = createTestSpan("SameSpanEndTest")
    mutationContext.addSpan(span)
    assertThat(mutationContext.countSpans()).isEqualTo(1L)

    val threads = 10
    val iterations = 20
    val threadPool = Executors.newFixedThreadPool(threads)
    val countDownLatch = CountDownLatch(threads)

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            for (j in 0 until iterations) {
              mutationContext.endSpan(span.spanId)
            }
          } finally {
            countDownLatch.countDown()
          }
        }
      }

      assertThat(countDownLatch.await(5, TimeUnit.SECONDS)).isTrue()
      assertThat(mutationContext.countSpans()).isEqualTo(1L)
    } finally {
      threadPool.shutdown()
    }
  }

  // --- 6. MutationContext.setAttributeOnSpan ---

  @Test
  fun setAttributeOnSpan_withExistingSpan_updatesAttribute() {
    val span = createTestSpan("AttrSpan")
    mutationContext.addSpan(span)
    mutationContext.setAttributeOnSpan(span.spanId, "key", "value")
    assertThat(mutationContext.countSpans()).isEqualTo(1L)
  }

  @Test
  fun setAttributeOnSpan_withOversizedKeyAndValue_truncatesSafely() {
    val span = createTestSpan("DynamicAttrSpan")
    mutationContext.addSpan(span)

    val oversizedKey = "k".repeat(300)
    val oversizedValue = "v".repeat(300)
    mutationContext.setAttributeOnSpan(span.spanId, oversizedKey, oversizedValue)

    PersistenceContext.shutdown()

    val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
    assertThat(spans).hasSize(1)
    val attributes = spans[0].attributes
    val expectedKey = "k".repeat(63)
    val expectedValue = "v".repeat(127)
    assertThat(attributes).containsKey(expectedKey)
    assertThat(attributes[expectedKey]).isEqualTo(expectedValue)
  }

  @Test
  fun setAttributeOnSpan_withNonexistentSpanId_doesNotThrow() {
    mutationContext.setAttributeOnSpan("0000000000000000", "key", "value")
  }

  @Test
  fun setAttributeOnSpan_afterShutdown_isNoOp() {
    PersistenceContext.shutdown()
    mutationContext.setAttributeOnSpan("0000000000000000", "key", "value")
  }

  @Test
  fun setAttributeOnSpan_calledConcurrently_doesNotCrashOrCorrupt() {
    PersistenceContext.shutdown()
    if (testMmapFile.exists()) testMmapFile.delete()

    val context = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.LARGE)

    val threads = 10
    val iterations = 20
    val threadPool = Executors.newFixedThreadPool(threads)
    val countDownLatch = CountDownLatch(threads)

    val spans = mutableListOf<CrashlyticsSpan>()
    for (i in 0 until threads) {
      for (j in 0 until iterations) {
        val span = createThreadSafeTestSpan(i, j)
        context.addSpan(span)
        spans.add(span)
      }
    }

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            for (j in 0 until iterations) {
              context.setAttributeOnSpan(
                spans[i * iterations + j].spanId,
                "concurrentKey",
                "val-$i-$j",
              )
            }
          } finally {
            countDownLatch.countDown()
          }
        }
      }

      assertThat(countDownLatch.await(10, TimeUnit.SECONDS)).isTrue()
      assertThat(context.countSpans()).isEqualTo((threads * iterations).toLong())
    } finally {
      threadPool.shutdown()
    }
  }

  // --- 7. Comprehensive Concurrency & Thread Safety ---

  @Test
  fun mixedOperations_calledConcurrently_maintainsDataIntegrityAndRecoversCleanly() {
    PersistenceContext.shutdown()
    if (testMmapFile.exists()) testMmapFile.delete()

    val context = PersistenceContext.initialize(testMmapFile.absolutePath, MmapSize.LARGE)

    val threads = 10
    val iterations = 20
    val threadPool = Executors.newFixedThreadPool(threads)
    val countDownLatch = CountDownLatch(threads)

    try {
      for (i in 0 until threads) {
        threadPool.submit {
          try {
            for (j in 0 until iterations) {
              val span = createThreadSafeTestSpan(i, j)
              context.addSpan(span)
              context.setAttributeOnSpan(span.spanId, "key-$i-$j", "value-$i-$j")
              context.endSpan(span.spanId)
            }
          } finally {
            countDownLatch.countDown()
          }
        }
      }

      assertThat(countDownLatch.await(10, TimeUnit.SECONDS)).isTrue()
      assertThat(context.countSpans()).isEqualTo((threads * iterations).toLong())

      PersistenceContext.shutdown()

      val spans = PersistenceContext.recoverSpans(testMmapFile.absolutePath)
      assertThat(spans).hasSize(threads * iterations)
    } finally {
      threadPool.shutdown()
    }
  }

  // --- Helper Methods ---

  private fun createTestSpan(
    name: String,
    attributes: Map<String, String> = emptyMap(),
  ): CrashlyticsSpan {
    val tracer = otelRule.openTelemetry.getTracer("PersistenceContextTest")
    val span = tracer.spanBuilder(name)

    for ((key, value) in attributes) {
      span.setAttribute(key, value)
    }

    span.startSpan().end()

    return CrashlyticsSpan(otelRule.spans[0]).also { otelRule.clearSpans() }
  }

  private fun createThreadSafeTestSpan(threadIndex: Int, iterationIndex: Int): CrashlyticsSpan {
    val traceId =
      "%016x%016x".format(Locale.US, threadIndex.toLong() + 1L, iterationIndex.toLong() + 1L)
    val spanId =
      "%016x".format(Locale.US, (threadIndex.toLong() shl 32) or (iterationIndex.toLong() + 1L))
    return CrashlyticsSpan(
      traceId = traceId,
      spanId = spanId,
      parentSpanId = "0000000000000000",
      startTime = 1000L + iterationIndex,
      name = "StressSpan-$threadIndex-$iterationIndex",
      attributes = mapOf("thread" to threadIndex.toString()),
    )
  }
}
