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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class FinalizedSessionStoreTest {

  @TempDir lateinit var storageRoot: File

  private var nowMillis = 1_763_659_200_000L
  private val store by lazy { FinalizedSessionStore(storageRoot, clockMillis = { nowMillis }) }

  @Test
  fun save_pruneAndReadSessions_andDelete_roundTripsSpansWithoutDeletingValidFiles() {
    val checkout =
      Span(
        traceId = "0123456789abcdef0123456789abcdef",
        spanId = "fedcba9876543210",
        parentSpanId = "0011223344556677",
        startTime = 42_000L,
        name = "checkout",
        attributes = mapOf("http.request.method" to "POST", "app.screen.name" to "Cart"),
      )
    val sessionId = newSessionId()

    assertThat(store.save(TelemetrySession(sessionId, listOf(checkout, testSpan("tap"))))).isTrue()

    val loaded = store.pruneAndReadSessions()
    assertThat(loaded.single().id).isEqualTo(sessionId)
    assertThat(loaded.single().spans).containsExactly(checkout, testSpan("tap")).inOrder()
    assertThat(finalizedFiles()).containsExactly("${sessionId.value}.spans")
    assertThat(store.pruneAndReadSessions()).isEqualTo(loaded)

    store.delete(sessionId)
    assertThat(finalizedFiles()).isEmpty()
    assertThat(store.pruneAndReadSessions()).isEmpty()
  }

  @Test
  fun save_whenSessionAlreadyFinalized_returnsTrueWithoutDuplicating() {
    val sessionId = newSessionId()
    assertThat(store.save(TelemetrySession(sessionId, listOf(testSpan("first"))))).isTrue()
    assertThat(store.save(TelemetrySession(sessionId, listOf(testSpan("second"))))).isTrue()

    val loaded = store.pruneAndReadSessions()
    assertThat(loaded.map { it.id }).containsExactly(sessionId)
    assertThat(loaded.single().spans.map { it.name }).containsExactly("first")
    assertThat(finalizedFiles()).containsExactly("${sessionId.value}.spans")
  }

  @Test
  fun save_whenExistingTargetIsCorruptOrDirectory_overwritesAtomically() {
    val finalizedDir = File(storageRoot, "finalized-sessions").apply { mkdirs() }
    val corruptId = newSessionId()
    File(finalizedDir, "${corruptId.value}.spans").writeBytes(ByteArray(16))

    assertThat(store.save(TelemetrySession(corruptId, listOf(testSpan("recovered"))))).isTrue()
    assertThat(store.pruneAndReadSessions().single().spans.map { it.name })
      .containsExactly("recovered")

    nowMillis += 1_000L
    val dirId = newSessionId()
    val strayDir = File(finalizedDir, "${dirId.value}.spans").apply { mkdirs() }
    File(strayDir, "nested").writeText("stray")

    assertThat(store.save(TelemetrySession(dirId, listOf(testSpan("replaced-dir"))))).isTrue()
    assertThat(store.pruneAndReadSessions().first().spans.map { it.name })
      .containsExactly("replaced-dir")
  }

  @Test
  fun save_emptySpans_returnsFalseWithoutWritingFile() {
    assertThat(store.save(TelemetrySession(newSessionId(), emptyList()))).isFalse()
    assertThat(finalizedFiles()).isEmpty()
  }

  @Test
  fun save_cannotWriteFile_returnsFalse() {
    File(storageRoot, "finalized-sessions").createNewFile()

    assertThat(store.save(TelemetrySession(newSessionId(), listOf(testSpan("tap"))))).isFalse()
  }

  @Test
  fun pruneAndReadSessions_ignoresUnknownJsonFieldsForForwardCompatibility() {
    val finalizedDir = File(storageRoot, "finalized-sessions").apply { mkdirs() }
    val sessionId = newSessionId()
    File(finalizedDir, "${sessionId.value}.spans")
      .writeText(
        """
        {
          "id": "${sessionId.value}",
          "version": 2,
          "spans": [
            {
              "traceId": "0123456789abcdef0123456789abcdef",
              "spanId": "fedcba9876543210",
              "parentSpanId": "0011223344556677",
              "startTime": 12345,
              "endTime": 67890,
              "name": "future-span",
              "attributes": {"k": "v"}
            }
          ]
        }
        """
          .trimIndent()
      )

    val loaded = store.pruneAndReadSessions().single()
    assertThat(loaded.id).isEqualTo(sessionId)
    assertThat(loaded.spans.single().name).isEqualTo("future-span")
    assertThat(loaded.spans.single().attributes).containsExactly("k", "v")
  }

  @Test
  fun pruneAndReadSessions_deletesCorruptFilesAndDecodesEachKeptFileOnce() {
    var decodeCount = 0
    val delegate = JsonSessionSerializer()
    val countingSerializer =
      object : SessionSerializer {
        override fun encode(session: TelemetrySession): ByteArray = delegate.encode(session)

        override fun decode(bytes: ByteArray): TelemetrySession {
          decodeCount++
          return delegate.decode(bytes)
        }
      }
    val countingStore =
      FinalizedSessionStore(
        storageRoot,
        clockMillis = { nowMillis },
        serializer = countingSerializer
      )
    val good = newSessionId()
    countingStore.save(TelemetrySession(good, listOf(testSpan("good"))))
    nowMillis += 1_000L
    val corruptId = newSessionId()
    File(storageRoot, "finalized-sessions/${corruptId.value}.spans").writeText("{truncated")

    val loaded = countingStore.pruneAndReadSessions()

    assertThat(loaded.map { it.id }).containsExactly(good)
    assertThat(finalizedFiles()).containsExactly("${good.value}.spans")
    assertThat(decodeCount).isEqualTo(2)
  }

  @Test
  fun pruneAndReadSessions_deletesFileWhenPayloadIdDoesNotMatchFilename() {
    val fileId = newSessionId()
    nowMillis += 1_000L
    val otherId = newSessionId()
    val finalizedDir = File(storageRoot, "finalized-sessions").apply { mkdirs() }
    val encoded = JsonSessionSerializer().encode(TelemetrySession(otherId, listOf(testSpan("tap"))))
    File(finalizedDir, "${fileId.value}.spans").writeBytes(encoded)

    assertThat(store.pruneAndReadSessions()).isEmpty()
    assertThat(finalizedFiles()).isEmpty()
  }

  @Test
  fun pruneAndReadSessions_keepsNewestFourSessionsNewestFirst() {
    val ids =
      List(6) {
        nowMillis += 1_000L
        newSessionId().also { id -> store.save(TelemetrySession(id, listOf(testSpan("tap")))) }
      }

    val remainingIds = store.pruneAndReadSessions().map { it.id }
    assertThat(remainingIds).containsExactly(ids[5], ids[4], ids[3], ids[2]).inOrder()
    assertThat(finalizedFiles()).containsExactlyElementsIn(remainingIds.map { "${it.value}.spans" })
  }

  @Test
  fun pruneAndReadSessions_keepsFourValidSessionsEvenWithNewerCorruptOrStraySpansFiles() {
    val validIds =
      List(4) { index ->
        nowMillis += 1_000L
        newSessionId().also { id ->
          store.save(TelemetrySession(id, listOf(testSpan("valid-$index"))))
        }
      }
    val finalizedDir = File(storageRoot, "finalized-sessions")
    // Newer corrupt .spans file and stray .spans file sorting above hex digits must not evict
    // any of the 4 valid crashes.
    nowMillis += 1_000L
    val newerCorruptId = newSessionId()
    File(finalizedDir, "${newerCorruptId.value}.spans").writeText("not-json")
    File(finalizedDir, "z-stray.spans").writeText("{}")

    val remainingIds = store.pruneAndReadSessions().map { it.id }
    assertThat(remainingIds)
      .containsExactly(validIds[3], validIds[2], validIds[1], validIds[0])
      .inOrder()
    assertThat(finalizedFiles()).containsExactlyElementsIn(remainingIds.map { "${it.value}.spans" })
  }

  @Test
  fun pruneAndReadSessions_deletesSessionsOlderThanFourteenDays() {
    val old = newSessionId()
    store.save(TelemetrySession(old, listOf(testSpan("tap"))))
    nowMillis += TimeUnit.DAYS.toMillis(15)
    val recent = newSessionId()
    store.save(TelemetrySession(recent, listOf(testSpan("tap"))))

    assertThat(store.pruneAndReadSessions().map { it.id }).containsExactly(recent)
    assertThat(finalizedFiles()).containsExactly("${recent.value}.spans")
  }

  @Test
  fun pruneAndReadSessions_deletesTemporarySubdirectoriesAndMalformedCorpusFiles() {
    val good = newSessionId()
    store.save(TelemetrySession(good, listOf(testSpan("good"))))
    val finalizedDir = File(storageRoot, "finalized-sessions")
    File(finalizedDir, "${newSessionId().value}.tmp").writeText("partial")
    File(finalizedDir, "stray-subdir").apply {
      mkdirs()
      File(this, "nested.txt").writeText("nested")
    }

    val tooManyAttrs =
      (1..(MmapSize.LARGE.config.maxAttributes + 1)).joinToString(",") { "\"k$it\":\"v$it\"" }
    val malformedPayloadBuilders: List<(TelemetrySessionId) -> ByteArray> =
      listOf(
        { ByteArray(0) }, // 0-byte file
        { ByteArray(16) }, // all-zero bytes
        { byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xFD.toByte()) }, // invalid UTF-8
        { "{truncated".toByteArray(Charsets.UTF_8) },
        { id -> """{"id":"${id.value}","spans":[]}""".toByteArray(Charsets.UTF_8) }, // 0 spans
        { id ->
          """{"id":"${id.value}","spans":[{"traceId":"bad","spanId":"fedcba9876543210","parentSpanId":"0011223344556677","startTime":1,"name":"x","attributes":{}}]}""".toByteArray(
            Charsets.UTF_8
          )
        }, // invalid hex ID
        { id ->
          """{"id":"${id.value}","spans":[{"traceId":"0123456789abcdef0123456789abcdef","spanId":"fedcba9876543210","parentSpanId":"0011223344556677","startTime":1,"name":"x","attributes":{$tooManyAttrs}}]}""".toByteArray(
            Charsets.UTF_8
          )
        }, // attribute count overflow
        {
          """{"id":"invalid-session-id","spans":[{"traceId":"0123456789abcdef0123456789abcdef","spanId":"fedcba9876543210","parentSpanId":"0011223344556677","startTime":1,"name":"x","attributes":{}}]}""".toByteArray(
            Charsets.UTF_8
          )
        }, // malformed session ID
      )
    for (buildPayload in malformedPayloadBuilders) {
      nowMillis += 1_000L
      val id = newSessionId()
      File(finalizedDir, "${id.value}.spans").writeBytes(buildPayload(id))
    }

    assertThat(store.pruneAndReadSessions().map { it.id }).containsExactly(good)
    assertThat(finalizedFiles()).containsExactly("${good.value}.spans")
  }

  private fun newSessionId(): TelemetrySessionId = TelemetrySessionId.create(nowMillis)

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
