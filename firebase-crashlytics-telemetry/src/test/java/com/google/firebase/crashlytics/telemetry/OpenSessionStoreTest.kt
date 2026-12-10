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
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class OpenSessionStoreTest {

  @TempDir lateinit var storageRoot: File

  private var nowMillis = 1_763_659_200_000L

  /** Spans returned by the fake reader, keyed by session ID value. */
  private val savedSpans = mutableMapOf<TelemetrySessionId, List<Span>>()
  private val recoveredPaths = mutableListOf<String>()
  private val openedPaths = mutableListOf<String>()

  @Test
  fun telemetrySessionId_encodesTrimmedFormatInCreationOrderAndRejectsMalformedInputs() {
    val id = TelemetrySessionId.create(nowMillis = 0x019a9f4b8cfbL)
    val parts = id.value.split('_')

    assertThat(id.value).hasLength(26)
    assertThat(parts).hasSize(3)
    assertThat(parts[0]).isEqualTo("019a9f4b8cfb")
    assertThat(parts[1]).hasLength(4)
    assertThat(parts[2]).hasLength(8)
    assertThat(id.timestampMillis).isEqualTo(0x019a9f4b8cfbL)
    assertThat(TelemetrySessionId.parse(id.value)).isEqualTo(id)

    val preEpoch = TelemetrySessionId.create(nowMillis = -500L)
    assertThat(preEpoch.timestampMillis).isEqualTo(0L)
    assertThat(preEpoch.value.substringBefore('_')).isEqualTo("000000000000")

    val burst = buildList {
      add(TelemetrySessionId.create(nowMillis = 1_000L))
      repeat(50) { add(TelemetrySessionId.create(nowMillis = 2_000L)) }
      add(TelemetrySessionId.create(nowMillis = 3_000L))
    }
    assertThat(burst).isInStrictOrder()

    val malformed =
      listOf(
        "",
        ".",
        "..",
        "../019a9f4b8cfb_0001_a1b2c3d4",
        "019a9f4b8cfb_0001_a1b2c3d", // too short
        "019a9f4b8cfb_0001_a1b2c3d45", // too long
        "019A9F4B8CFB_0001_a1b2c3d4", // uppercase hex
        "019a9f4b8cfg_0001_a1b2c3d4", // non-hex character
        "019a9f4b8cfb-0001_a1b2c3d4", // wrong first separator
        "019a9f4b8cfb_0001-a1b2c3d4", // wrong second separator
        "019a9f4b8cfb_0001_a1b2/3d4", // path separator
        "019a9f4b8cfb_0001_a1b2c3d4\n", // trailing newline
      )
    for (raw in malformed) {
      assertThat(TelemetrySessionId.parse(raw)).isNull()
    }
  }

  @Test
  fun openCurrentSession_createsFolderOpensSpanFileAndRecordsLatestPointer() {
    val store = createStore()

    val context = store.openCurrentSession()

    val expected = File(storageRoot, "open-sessions/${store.currentSessionId.value}/spans.mmap")
    assertThat(context.contextPtr).isEqualTo(0L)
    assertThat(openedPaths).containsExactly(expected.absolutePath)
    assertThat(expected.parentFile!!.isDirectory).isTrue()
    assertThat(File(storageRoot, "open-sessions/latest-session").readText(Charsets.UTF_8))
      .isEqualTo(store.currentSessionId.value)
  }

  @Test
  fun openCurrentSession_whenOpenFails_doesNotOverwriteLatestPointer() {
    val first = launch()
    nowMillis += 1_000L
    val failing =
      OpenSessionStore(
        storageRoot,
        openSession = { throw IllegalStateException("mmap init failed") },
        clockMillis = { nowMillis },
      )

    assertThrows(IllegalStateException::class.java) { failing.openCurrentSession() }
    assertThat(File(storageRoot, "open-sessions/latest-session").readText(Charsets.UTF_8))
      .isEqualTo(first.currentSessionId.value)
  }

  @Test
  fun markPreviousSessionCrashed_whenStoreIsEmpty_doesNothing() {
    val store = createStore()

    store.markPreviousSessionCrashed()
    store.prune()

    assertThat(store.readCrashedSessions()).isEmpty()
    assertThat(openSessionDirNames()).isEmpty()
  }

  @Test
  fun markPreviousSessionCrashed_backwardClockStepAfterCrash_marksActualPreviousLaunch() {
    val launch1 = launch()
    savedSpans[launch1.currentSessionId] = listOf(testSpan("crash-1"))

    // NTP steps wall clock backward before Launch 2 marks Launch 1 and crashes before finalizing.
    nowMillis -= 5_000L
    val launch2 = createStore()
    launch2.markPreviousSessionCrashed()
    launch2.openCurrentSession()
    savedSpans[launch2.currentSessionId] = listOf(testSpan("crash-2"))

    nowMillis += 1_000L
    val launch3 = createStore()
    launch3.markPreviousSessionCrashed()
    launch3.openCurrentSession()
    launch3.prune()

    assertThat(launch3.readCrashedSessions().map { it.id })
      .containsExactly(launch2.currentSessionId, launch1.currentSessionId)
      .inOrder()
  }

  @Test
  fun markPreviousSessionCrashed_backwardClockStepAfterHealthyLaunch_marksActualCrashedLaunch() {
    val healthyLaunch1 = launch()
    savedSpans[healthyLaunch1.currentSessionId] = listOf(testSpan("healthy-1"))

    // NTP steps clock backward before Launch 2 starts and crashes prior to background pruning.
    nowMillis -= 5_000L
    val crashedLaunch2 = launch()
    savedSpans[crashedLaunch2.currentSessionId] = listOf(testSpan("crash-2"))

    nowMillis += 1_000L
    val launch3 = createStore()
    launch3.markPreviousSessionCrashed()
    launch3.openCurrentSession()
    launch3.prune()

    assertThat(launch3.readCrashedSessions().map { it.id })
      .containsExactly(crashedLaunch2.currentSessionId)
    assertThat(openSessionDirNames())
      .containsExactly(crashedLaunch2.currentSessionId.value, launch3.currentSessionId.value)
  }

  @Test
  fun markPreviousSessionCrashed_whenLatestPointerMissing_fallsBackToNewestUnmarkedFolder() {
    val launch1 = launch()
    savedSpans[launch1.currentSessionId] = listOf(testSpan("crash-1"))

    nowMillis -= 5_000L
    val launch2 = createStore()
    launch2.markPreviousSessionCrashed()
    launch2.openCurrentSession()
    savedSpans[launch2.currentSessionId] = listOf(testSpan("crash-2"))

    // Simulate missing latest-session pointer: fallback skips already-marked Launch 1.
    File(storageRoot, "open-sessions/latest-session").delete()

    nowMillis += 1_000L
    val launch3 = createStore()
    launch3.markPreviousSessionCrashed()
    launch3.openCurrentSession()
    launch3.prune()

    assertThat(launch3.readCrashedSessions().map { it.id })
      .containsExactly(launch2.currentSessionId, launch1.currentSessionId)
      .inOrder()
  }

  @Test
  fun prune_deletesUnmarkedHealthyFolderAndStrayEntriesWithoutRecovering() {
    launch()
    val openDir = File(storageRoot, "open-sessions")
    File(openDir, "stray-dir").apply { mkdirs() }
    File(openDir, "latest-session.tmp").writeText("partial")
    val second = launch()

    second.prune()

    assertThat(second.readCrashedSessions()).isEmpty()
    assertThat(recoveredPaths).isEmpty()
    assertThat(openSessionDirNames()).containsExactly(second.currentSessionId.value)
    assertThat(File(openDir, "latest-session").isFile).isTrue()
    assertThat(File(openDir, "latest-session.tmp").exists()).isFalse()
  }

  @Test
  fun prune_deletesUnmarkedLaunchWhileKeepingEarlierMarkedCrash() {
    val first = launch()
    savedSpans[first.currentSessionId] = listOf(testSpan("crash-1"))

    nowMillis += 1_000L
    launch(previousCrashed = true)

    nowMillis += 1_000L
    val third = launch()

    third.prune()

    assertThat(third.readCrashedSessions().map { it.id }).containsExactly(first.currentSessionId)
    assertThat(openSessionDirNames())
      .containsExactly(first.currentSessionId.value, third.currentSessionId.value)
  }

  @Test
  fun readCrashedSessions_doesNotDeleteFolder_andDeleteRemovesOnlyTargetFolder() {
    val first = launch()
    savedSpans[first.currentSessionId] = listOf(testSpan("checkout"))
    val second = launch(previousCrashed = true)

    second.prune()

    val firstRead = second.readCrashedSessions()
    val expectedMmap = File(storageRoot, "open-sessions/${first.currentSessionId.value}/spans.mmap")
    assertThat(recoveredPaths).containsExactly(expectedMmap.absolutePath)
    assertThat(firstRead.map { it.id }).containsExactly(first.currentSessionId)
    assertThat(firstRead.single().spans.map { it.name }).containsExactly("checkout")
    assertThat(openSessionDirNames())
      .containsExactly(first.currentSessionId.value, second.currentSessionId.value)

    // Reading a second time returns the same session without deleting anything on disk.
    assertThat(second.readCrashedSessions()).isEqualTo(firstRead)

    // Deleting the current launch is ignored; deleting the crashed folder removes it.
    second.delete(second.currentSessionId)
    second.delete(first.currentSessionId)
    assertThat(openSessionDirNames()).containsExactly(second.currentSessionId.value)
    assertThat(second.readCrashedSessions()).isEmpty()
  }

  @Test
  fun markPreviousSessionCrashed_beforeOpenCurrentSession_survivesEarlySecondLaunchDeath() {
    val first = launch()
    savedSpans[first.currentSessionId] = listOf(testSpan("crash-1"))

    // Launch 2 marks Launch 1 as crashed before opening its own folder, then dies before
    // recovery ever runs.
    nowMillis += 1_000L
    val second = createStore()
    second.markPreviousSessionCrashed()
    second.openCurrentSession()

    nowMillis += 1_000L
    val third = launch()
    third.prune()
    val recovered = third.readCrashedSessions()

    assertThat(recovered.map { it.id }).containsExactly(first.currentSessionId)
    assertThat(recovered.single().spans.map { it.name }).containsExactly("crash-1")
    assertThat(openSessionDirNames())
      .containsExactly(first.currentSessionId.value, third.currentSessionId.value)
  }

  @Test
  fun prune_keepsUpToFourNewestCrashedFoldersOldestFirst() {
    val crashes = mutableListOf<TelemetrySessionId>()
    repeat(6) { index ->
      nowMillis += 1_000L
      val store = launch(previousCrashed = index > 0)
      savedSpans[store.currentSessionId] = listOf(testSpan("crash-$index"))
      crashes += store.currentSessionId
      if (index > 0) {
        store.prune()
      }
    }

    nowMillis += 1_000L
    val current = launch(previousCrashed = true)
    current.prune()

    assertThat(current.readCrashedSessions().map { it.id })
      .containsExactly(crashes[2], crashes[3], crashes[4], crashes[5])
      .inOrder()
    assertThat(openSessionDirNames())
      .containsExactly(
        crashes[2].value,
        crashes[3].value,
        crashes[4].value,
        crashes[5].value,
        current.currentSessionId.value,
      )
  }

  @Test
  fun readCrashedSessions_crashedSessionWithNoSpans_returnsEmptySpanList() {
    val first = launch()
    val second = launch(previousCrashed = true)

    second.prune()

    val recovered = second.readCrashedSessions()
    assertThat(recovered).containsExactly(TelemetrySession(first.currentSessionId, emptyList()))
    assertThat(openSessionDirNames())
      .containsExactly(first.currentSessionId.value, second.currentSessionId.value)
  }

  @Test
  fun prune_markingCrashedSession_doesNotResetSevenDayLimit() {
    val crashedLaunch = launch()
    savedSpans[crashedLaunch.currentSessionId] = listOf(testSpan("checkout"))

    nowMillis += TimeUnit.DAYS.toMillis(5)
    val day5Store = launch(previousCrashed = true)
    day5Store.prune()
    assertThat(day5Store.readCrashedSessions().map { it.id })
      .containsExactly(crashedLaunch.currentSessionId)
    File(storageRoot, "open-sessions/${crashedLaunch.currentSessionId.value}")
      .setLastModified(nowMillis)

    nowMillis += TimeUnit.DAYS.toMillis(3)
    val day8Store = launch()
    day8Store.prune()
    assertThat(day8Store.readCrashedSessions()).isEmpty()
    assertThat(openSessionDirNames()).containsExactly(day8Store.currentSessionId.value)
  }

  private fun launch(previousCrashed: Boolean = false): OpenSessionStore =
    createStore().also { store ->
      if (previousCrashed) {
        store.markPreviousSessionCrashed()
      }
      store.openCurrentSession()
    }

  private fun createStore(): OpenSessionStore =
    OpenSessionStore(
      storageRoot,
      openSession = { path ->
        openedPaths += path
        File(path).createNewFile()
        MutationContext(0L)
      },
      clockMillis = { nowMillis },
      recoverSpans = { path ->
        recoveredPaths += path
        val sessionId = TelemetrySessionId.parse(File(path).parentFile!!.name)!!
        savedSpans[sessionId].orEmpty()
      },
    )

  private fun openSessionDirNames(): List<String> =
    File(storageRoot, "open-sessions")
      .listFiles { file -> file.isDirectory }
      .orEmpty()
      .map { it.name }
      .sorted()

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
