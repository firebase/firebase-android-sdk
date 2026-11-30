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
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class OpenSessionStoreTest {

  @TempDir lateinit var storageRoot: File

  private var nowMillis = 1_763_659_200_000L

  /** Spans returned by the fake reader, keyed by telemetrySessionId. */
  private val savedSpans = mutableMapOf<String, List<Span>>()
  private val recoveredPaths = mutableListOf<String>()

  @Test
  fun telemetrySessionId_encodesTimestampSequencePidAndFullUuidInCreationOrder() {
    val id = TelemetrySessionId.create(nowMillis = 0x019a9f4b8cfbL, pid = 1_234_567)
    val parts = id.split('_')

    assertThat(id).hasLength(63)
    assertThat(parts).hasSize(4)
    assertThat(parts[0]).isEqualTo("019a9f4b8cfb")
    assertThat(parts[1]).hasLength(4)
    assertThat(parts[2]).isEqualTo("0012d687")
    assertThat(UUID.fromString(parts[3]).version()).isEqualTo(4)

    val preEpoch = TelemetrySessionId.create(nowMillis = -500L, pid = 42)
    assertThat(preEpoch.substringBefore('_')).isEqualTo("000000000000")

    val burst = buildList {
      add(TelemetrySessionId.create(nowMillis = 1_000L, pid = 100))
      repeat(50) { add(TelemetrySessionId.create(nowMillis = 2_000L, pid = 100)) }
      add(TelemetrySessionId.create(nowMillis = 3_000L, pid = 100))
    }
    assertThat(burst).isInStrictOrder()
  }

  @Test
  fun openCurrentSession_opensSpansMmapInFolderNamedByCurrentTelemetrySessionId() {
    val openedPaths = mutableListOf<String>()
    val store =
      OpenSessionStore(
        storageRoot,
        MmapSize.SMALL,
        clockMillis = { nowMillis },
        openSession = { path, _ ->
          openedPaths += path
          MutationContext(0L)
        },
        recoverSpans = { emptyList() },
      )

    store.openCurrentSession()

    val expected = File(storageRoot, "open-sessions/${store.currentTelemetrySessionId}/spans.mmap")
    assertThat(openedPaths).containsExactly(expected.absolutePath)
    assertThat(expected.parentFile!!.isDirectory).isTrue()
  }

  @Test
  fun recoverCrashedSessions_deletesUnmarkedHealthyFolderWithoutRecovering() {
    launch()
    val second = launch()

    assertThat(second.recoverCrashedSessions()).isEmpty()
    assertThat(recoveredPaths).isEmpty()
    assertThat(openSessionIds()).containsExactly(second.currentTelemetrySessionId)
  }

  @Test
  fun recoverCrashedSessions_deletesUnmarkedLaunchWhileKeepingEarlierMarkedCrash() {
    val first = launch()
    savedSpans[first.currentTelemetrySessionId] = listOf(testSpan("crash-1"))

    nowMillis += 1_000L
    val second = launch()
    second.markPreviousSessionCrashed()

    nowMillis += 1_000L
    val third = launch()

    val recovered = third.recoverCrashedSessions()
    assertThat(recovered.map { it.telemetrySessionId })
      .containsExactly(first.currentTelemetrySessionId)
    assertThat(openSessionIds())
      .containsExactly(first.currentTelemetrySessionId, third.currentTelemetrySessionId)
  }

  @Test
  fun markPreviousSessionCrashed_thenRecover_returnsSpansAndKeepsFolderUntilDeleted() {
    val first = launch()
    savedSpans[first.currentTelemetrySessionId] = listOf(testSpan("checkout"))
    val second = launch()

    second.markPreviousSessionCrashed()
    val crashed = second.recoverCrashedSessions()

    val expectedMmap =
      File(storageRoot, "open-sessions/${first.currentTelemetrySessionId}/spans.mmap")
    assertThat(recoveredPaths).containsExactly(expectedMmap.absolutePath)
    assertThat(crashed.map { it.telemetrySessionId })
      .containsExactly(first.currentTelemetrySessionId)
    assertThat(crashed.single().spans.map { it.name }).containsExactly("checkout")
    assertThat(openSessionIds())
      .containsExactly(first.currentTelemetrySessionId, second.currentTelemetrySessionId)

    second.delete(first.currentTelemetrySessionId)
    assertThat(openSessionIds()).containsExactly(second.currentTelemetrySessionId)
  }

  @Test
  fun markPreviousSessionCrashed_beforeOpenCurrentSession_survivesEarlySecondLaunchDeath() {
    val first = launch()
    savedSpans[first.currentTelemetrySessionId] = listOf(testSpan("crash-1"))

    // Launch 2 marks Launch 1 as crashed before opening its own folder, then dies before
    // recoverCrashedSessions() ever runs.
    nowMillis += 1_000L
    val second = createStore()
    second.markPreviousSessionCrashed()
    second.openCurrentSession()

    nowMillis += 1_000L
    val third = launch()
    val recovered = third.recoverCrashedSessions()

    assertThat(recovered.map { it.telemetrySessionId })
      .containsExactly(first.currentTelemetrySessionId)
    assertThat(recovered.single().spans.map { it.name }).containsExactly("crash-1")
    assertThat(openSessionIds())
      .containsExactly(first.currentTelemetrySessionId, third.currentTelemetrySessionId)
  }

  @Test
  fun recoverCrashedSessions_keepsUpToFourCrashedFoldersUntilDeleted() {
    val crashes = mutableListOf<String>()
    repeat(6) { index ->
      nowMillis += 1_000L
      val store = launch()
      savedSpans[store.currentTelemetrySessionId] = listOf(testSpan("crash-$index"))
      crashes += store.currentTelemetrySessionId
      if (index > 0) {
        // Previous launch crashed, and caller did not delete its folder yet (save failed or the
        // process died before finalizing finished).
        store.markPreviousSessionCrashed()
        store.recoverCrashedSessions()
      }
    }

    nowMillis += 1_000L
    val current = launch()
    current.markPreviousSessionCrashed()
    val returned = current.recoverCrashedSessions()

    assertThat(returned.map { it.telemetrySessionId })
      .containsExactly(crashes[2], crashes[3], crashes[4], crashes[5])
      .inOrder()
    assertThat(openSessionIds())
      .containsExactly(
        crashes[2],
        crashes[3],
        crashes[4],
        crashes[5],
        current.currentTelemetrySessionId,
      )
  }

  @Test
  fun recoverCrashedSessions_crashedSessionWithNoSpans_deletesItsFolder() {
    launch()
    val second = launch()

    second.markPreviousSessionCrashed()
    assertThat(second.recoverCrashedSessions()).isEmpty()
    assertThat(openSessionIds()).containsExactly(second.currentTelemetrySessionId)
  }

  @Test
  fun recoverCrashedSessions_markingCrashedSession_doesNotResetSevenDayLimit() {
    val crashedLaunch = launch()
    savedSpans[crashedLaunch.currentTelemetrySessionId] = listOf(testSpan("checkout"))

    nowMillis += TimeUnit.DAYS.toMillis(5)
    val day5Store = launch()
    day5Store.markPreviousSessionCrashed()
    assertThat(day5Store.recoverCrashedSessions().map { it.telemetrySessionId })
      .containsExactly(crashedLaunch.currentTelemetrySessionId)
    File(storageRoot, "open-sessions/${crashedLaunch.currentTelemetrySessionId}")
      .setLastModified(nowMillis)

    nowMillis += TimeUnit.DAYS.toMillis(3)
    val day8Store = launch()
    assertThat(day8Store.recoverCrashedSessions()).isEmpty()
    assertThat(openSessionIds()).containsExactly(day8Store.currentTelemetrySessionId)
  }

  private fun launch(): OpenSessionStore = createStore().also { it.openCurrentSession() }

  private fun createStore(): OpenSessionStore =
    OpenSessionStore(
      storageRoot,
      MmapSize.SMALL,
      clockMillis = { nowMillis },
      openSession = { path, _ ->
        File(path).createNewFile()
        MutationContext(0L)
      },
      recoverSpans = { path ->
        recoveredPaths += path
        val telemetrySessionId = File(path).parentFile!!.name
        savedSpans[telemetrySessionId].orEmpty()
      },
    )

  private fun openSessionIds(): List<String> =
    File(storageRoot, "open-sessions").list().orEmpty().sorted()

  private fun testSpan(name: String) =
    Span(
      traceId = "0123456789abcdef0123456789abcdef",
      spanId = "fedcba9876543210",
      parentSpanId = "0011223344556677",
      startTime = 1_000L,
      name = name,
      attributes = emptyMap(),
    )
}
