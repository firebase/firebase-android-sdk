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
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.junit.jupiter.api.Test

class CrashlyticsSpanProcessorTest {

  @Test
  fun spanMutations_dispatchSeriallyOnInjectedDispatcherAndFlushWaits() {
    val queue = ArrayDeque<Runnable>()
    var maxQueued = 0
    val manualDispatcher =
      object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
          queue.addLast(block)
          if (queue.size > maxQueued) {
            maxQueued = queue.size
          }
        }
      }

    // A zero pointer makes native persistence a no-op while still exercising scheduling.
    val processor = CrashlyticsSpanProcessor(MutationContext(0L), manualDispatcher)
    repeat(100) { i -> processor.onAttributeAdded("span-$i", "key", "value-$i") }
    val flush = processor.forceFlush()

    // With limitedParallelism(1), all queued mutations share a single active worker slot.
    assertThat(queue).hasSize(1)
    assertThat(flush.isDone).isFalse()

    var batchesRun = 0
    while (queue.isNotEmpty()) {
      assertThat(queue).hasSize(1)
      queue.removeFirst().run()
      batchesRun++
    }

    assertThat(maxQueued).isEqualTo(1)
    assertThat(batchesRun).isGreaterThan(1)
    assertThat(flush.isDone).isTrue()
    assertThat(flush.isSuccess).isTrue()
  }
}
