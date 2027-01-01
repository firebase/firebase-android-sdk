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

import com.google.firebase.ai.common.util.FirstOrdinalSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Specifies how the model schedules and handles the result of a [LiveFunctionBehavior.NON_BLOCKING]
 * tool call returned in a [FunctionResponsePart].
 *
 * This setting applies only to Live API sessions and may not be supported by all models. Leave
 * `scheduling` unset (`null`) when targeting a model that does not support it.
 */
@PublicPreviewAPI
public class FunctionResponseScheduling private constructor(public val ordinal: Int) {
  internal fun toInternal(): Internal =
    when (this) {
      SILENT -> Internal.SILENT
      WHEN_IDLE -> Internal.WHEN_IDLE
      INTERRUPT -> Internal.INTERRUPT
      else -> throw makeMissingCaseException("FunctionResponseScheduling", ordinal)
    }

  @Serializable(Internal.Serializer::class)
  internal enum class Internal {
    @SerialName("SCHEDULING_UNSPECIFIED") UNSPECIFIED,
    SILENT,
    WHEN_IDLE,
    INTERRUPT;

    internal object Serializer : KSerializer<Internal> by FirstOrdinalSerializer(Internal::class)

    internal fun toPublic(): FunctionResponseScheduling? =
      when (this) {
        SILENT -> FunctionResponseScheduling.SILENT
        WHEN_IDLE -> FunctionResponseScheduling.WHEN_IDLE
        INTERRUPT -> FunctionResponseScheduling.INTERRUPT
        else -> null
      }
  }

  public companion object {
    /**
     * Only add the result to the conversation context without interrupting or triggering speech.
     */
    @JvmField public val SILENT: FunctionResponseScheduling = FunctionResponseScheduling(0)

    /**
     * Add the result to the conversation context and prompt the model to respond once ongoing
     * generation finishes.
     */
    @JvmField public val WHEN_IDLE: FunctionResponseScheduling = FunctionResponseScheduling(1)

    /**
     * Add the result to the conversation context, immediately interrupt ongoing generation, and
     * prompt the model to respond.
     */
    @JvmField public val INTERRUPT: FunctionResponseScheduling = FunctionResponseScheduling(2)
  }
}
