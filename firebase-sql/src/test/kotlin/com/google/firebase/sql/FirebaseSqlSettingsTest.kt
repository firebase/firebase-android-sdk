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

package com.google.firebase.sql

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * Tests the value semantics of [FirebaseSqlSettings]. `FirebaseSqlTest` tests how
 * `FirebaseSql.getInstance()` checks and compares them.
 */
class FirebaseSqlSettingsTest {

  @Test
  fun theDefaultSettingsHaveNoHeaders() {
    assertThat(FirebaseSqlSettings().headers).isEmpty()
    assertThat(FirebaseSqlSettings()).isEqualTo(FirebaseSqlSettings(emptyMap()))
  }

  @Test
  fun settingsWithTheSameHeadersInAnyOrderAreEqual() {
    val settings = FirebaseSqlSettings(mapOf("X-App-Client" to "android", "X-Debug" to "1"))
    val same = FirebaseSqlSettings(mapOf("X-Debug" to "1", "X-App-Client" to "android"))

    assertThat(same).isEqualTo(settings)
  }

  @Test
  fun equalSettingsHaveEqualHashCodes() {
    val equalPairs =
      mapOf(
        "no headers" to (FirebaseSqlSettings() to FirebaseSqlSettings(emptyMap())),
        "the same headers in another order" to
          (FirebaseSqlSettings(mapOf("X-App-Client" to "android", "X-Debug" to "1")) to
            FirebaseSqlSettings(mapOf("X-Debug" to "1", "X-App-Client" to "android"))),
        "a copy" to
          (FirebaseSqlSettings(mapOf("X-Custom" to "1")) to
            FirebaseSqlSettings(mapOf("X-Custom" to "1")).copy()),
      )

    for ((pair, settings) in equalPairs) {
      val (a, b) = settings
      assertWithMessage(pair).that(a).isEqualTo(b)
      assertWithMessage(pair).that(a.hashCode()).isEqualTo(b.hashCode())
    }
  }

  @Test
  fun settingsWhoseHeadersDifferAreNotEqual() {
    val settings = FirebaseSqlSettings(mapOf("X-Custom" to "value"))
    val others =
      mapOf(
        "no headers" to FirebaseSqlSettings(),
        "another value" to FirebaseSqlSettings(mapOf("X-Custom" to "other")),
        "another name" to FirebaseSqlSettings(mapOf("X-Other" to "value")),
        "one more header" to
          FirebaseSqlSettings(mapOf("X-Custom" to "value", "X-Other" to "value")),
        // The comparison is exact: names are case-sensitive, and values are not trimmed.
        "a name in another case" to FirebaseSqlSettings(mapOf("x-custom" to "value")),
        "a space before the value" to FirebaseSqlSettings(mapOf("X-Custom" to " value")),
        "a tab after the value" to FirebaseSqlSettings(mapOf("X-Custom" to "value\t")),
      )

    for ((difference, other) in others) {
      assertWithMessage(difference).that(other).isNotEqualTo(settings)
      assertWithMessage(difference).that(settings).isNotEqualTo(other)
    }
  }

  @Test
  fun settingsAreNotEqualToTheirHeaders() {
    val headers = mapOf("X-Custom" to "value")

    assertThat(FirebaseSqlSettings(headers)).isNotEqualTo(headers)
    assertThat(FirebaseSqlSettings(headers).equals(null)).isFalse()
  }

  @Test
  fun toStringHasTheNamesOfTheHeadersButNotTheirValues() {
    val settings =
      FirebaseSqlSettings(mapOf("X-App-Client" to "client-secret", "X-Api-Key" to "key-secret"))

    val text = settings.toString()

    assertThat(text).contains("X-App-Client")
    assertThat(text).contains("X-Api-Key")
    // The values can be secrets.
    assertThat(text).doesNotContain("secret")
  }

  @Test
  fun theHeadersAreACopyOfTheMap() {
    val headers = mutableMapOf("X-Custom" to "1")
    val settings = FirebaseSqlSettings(headers)

    headers["X-Custom"] = "2"
    headers["X-Other"] = "3"

    assertThat(settings.headers).containsExactly("X-Custom", "1")
    assertThat(settings).isEqualTo(FirebaseSqlSettings(mapOf("X-Custom" to "1")))
  }

  @Test
  fun copyReturnsSettingsWithTheGivenHeaders() {
    val settings = FirebaseSqlSettings(mapOf("X-App-Client" to "android"))

    val copy = settings.copy(headers = settings.headers + ("X-Debug" to "1"))

    assertThat(copy.headers).containsExactly("X-App-Client", "android", "X-Debug", "1").inOrder()
    assertThat(settings.headers).containsExactly("X-App-Client", "android")
    assertThat(settings.copy()).isEqualTo(settings)
    assertThat(settings.copy(headers = emptyMap())).isEqualTo(FirebaseSqlSettings())
  }

  @Test
  fun theHeadersKeepTheNamesAndTheOrderOfTheMap() {
    // Names that differ only in case are two entries here; a request sends them as one header.
    val settings = FirebaseSqlSettings(linkedMapOf("X-B" to "1", "X-A" to "2", "x-b" to "3"))

    assertThat(settings.headers).containsExactly("X-B", "1", "X-A", "2", "x-b", "3").inOrder()
  }
}
