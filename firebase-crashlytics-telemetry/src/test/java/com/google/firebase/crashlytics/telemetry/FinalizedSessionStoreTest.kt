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
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class FinalizedSessionStoreTest {

  @TempDir lateinit var storageRoot: File

  private var nowMillis = 1_763_659_200_000L
  private val store by lazy { FinalizedSessionStore(storageRoot, clockMillis = { nowMillis }) }

  @Test
  fun save_thenLoadSessions_returnsTheSameSpans() {
    val checkout =
      Span(
        traceId = "0123456789abcdef0123456789abcdef",
        spanId = "fedcba9876543210",
        parentSpanId = "0011223344556677",
        startTime = 42_000L,
        name = "checkout",
        attributes = mapOf("http.request.method" to "POST", "app.screen.name" to "Cart"),
      )
    val telemetrySessionId = newSessionId()

    assertThat(store.save(TelemetrySession(telemetrySessionId, listOf(checkout, testSpan("tap")))))
      .isTrue()

    val loaded = store.loadSessions().single()
    assertThat(loaded.telemetrySessionId).isEqualTo(telemetrySessionId)
    assertThat(loaded.spans).containsExactly(checkout, testSpan("tap")).inOrder()
    assertThat(finalizedFiles()).containsExactly("$telemetrySessionId.spans")
  }

  @Test
  fun save_whenSessionAlreadyFinalized_returnsTrueWithoutDuplicating() {
    val telemetrySessionId = newSessionId()
    assertThat(store.save(TelemetrySession(telemetrySessionId, listOf(testSpan("first"))))).isTrue()
    assertThat(store.save(TelemetrySession(telemetrySessionId, listOf(testSpan("second")))))
      .isTrue()

    val loaded = store.loadSessions()
    assertThat(loaded.map { it.telemetrySessionId }).containsExactly(telemetrySessionId)
    assertThat(loaded.single().spans.map { it.name }).containsExactly("first")
    assertThat(finalizedFiles()).containsExactly("$telemetrySessionId.spans")
  }

  @Test
  fun save_cannotWriteFile_returnsFalse() {
    File(storageRoot, "finalized-sessions").createNewFile()

    assertThat(store.save(TelemetrySession(newSessionId(), listOf(testSpan("tap"))))).isFalse()
  }

  @Test
  fun delete_removesTheSavedSession() {
    val telemetrySessionId = newSessionId()
    store.save(TelemetrySession(telemetrySessionId, listOf(testSpan("tap"))))

    store.delete(telemetrySessionId)

    assertThat(store.loadSessions()).isEmpty()
    assertThat(finalizedFiles()).isEmpty()
  }

  @Test
  fun loadSessions_keepsNewestFourSessionsNewestFirst() {
    val ids =
      List(6) {
        nowMillis += 1_000L
        newSessionId().also { id -> store.save(TelemetrySession(id, listOf(testSpan("tap")))) }
      }

    val loadedIds = store.loadSessions().map { it.telemetrySessionId }

    assertThat(loadedIds).containsExactly(ids[5], ids[4], ids[3], ids[2]).inOrder()
    assertThat(finalizedFiles()).containsExactlyElementsIn(loadedIds.map { "$it.spans" })
  }

  @Test
  fun loadSessions_deletesSessionsOlderThanFourteenDays() {
    val old = newSessionId()
    store.save(TelemetrySession(old, listOf(testSpan("tap"))))
    nowMillis += TimeUnit.DAYS.toMillis(15)
    val recent = newSessionId()
    store.save(TelemetrySession(recent, listOf(testSpan("tap"))))

    assertThat(store.loadSessions().map { it.telemetrySessionId }).containsExactly(recent)
    assertThat(finalizedFiles()).containsExactly("$recent.spans")
  }

  @Test
  fun loadSessions_deletesTemporaryAndCorruptFiles() {
    val good = newSessionId()
    store.save(TelemetrySession(good, listOf(testSpan("good"))))
    val finalizedDir = File(storageRoot, "finalized-sessions")
    File(finalizedDir, "${newSessionId()}.tmp").writeText("partial")
    val corruptFile = File(finalizedDir, "${TelemetrySessionId.create(nowMillis + 1L, 1)}.spans")
    DataOutputStream(FileOutputStream(corruptFile)).use { it.writeInt(500_000_000) }

    val loaded = store.loadSessions()
    assertThat(loaded.map { it.telemetrySessionId }).containsExactly(good)
    assertThat(finalizedFiles()).containsExactly("$good.spans")
  }

  private fun newSessionId(): String = TelemetrySessionId.create(nowMillis, pid = 4_321)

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
}
