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

package com.google.firebase.ai.type

import kotlinx.serialization.Serializable

/**
 * Specifies the execution behavior of a [FunctionDeclaration] in a Live API session.
 *
 * This setting currently applies only to Live API sessions.
 */
@PublicPreviewAPI
public class LiveFunctionBehavior private constructor(public val ordinal: Int) {
  internal fun toInternal(): Internal =
    when (this) {
      BLOCKING -> Internal.BLOCKING
      NON_BLOCKING -> Internal.NON_BLOCKING
      else -> throw makeMissingCaseException("LiveFunctionBehavior", ordinal)
    }

  @Serializable
  internal enum class Internal {
    UNSPECIFIED,
    BLOCKING,
    NON_BLOCKING,
  }

  public companion object {
    /**
     * Blocking execution. The model waits to receive the [FunctionResponsePart] before continuing
     * conversation generation. Not supported by all models.
     */
    @JvmField public val BLOCKING: LiveFunctionBehavior = LiveFunctionBehavior(0)

    /**
     * Non-blocking (asynchronous) execution. The model does not pause generation while waiting for
     * the [FunctionResponsePart] and can continue speaking or reasoning while the client executes
     * the function in the background.
     */
    @JvmField public val NON_BLOCKING: LiveFunctionBehavior = LiveFunctionBehavior(1)
  }
}
