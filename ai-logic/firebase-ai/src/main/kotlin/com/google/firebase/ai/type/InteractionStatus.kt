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
 * Represents the activity status of a Live session, sent alongside [LiveServerContent.turnComplete]
 * to indicate whether background reasoning or asynchronous tool execution is still in progress.
 */
@PublicPreviewAPI
public class InteractionStatus private constructor(public val ordinal: Int) {
  @Serializable(Internal.Serializer::class)
  internal enum class Internal {
    @SerialName("INTERACTION_STATUS_UNSPECIFIED") UNSPECIFIED,
    IN_PROGRESS,
    IDLE,
    REQUIRES_ACTION;

    internal object Serializer : KSerializer<Internal> by FirstOrdinalSerializer(Internal::class)

    internal fun toPublic(): InteractionStatus =
      when (this) {
        IN_PROGRESS -> InteractionStatus.IN_PROGRESS
        IDLE -> InteractionStatus.IDLE
        UNSPECIFIED,
        REQUIRES_ACTION -> InteractionStatus.UNSPECIFIED
      }
  }

  public companion object {
    /** Unspecified interaction status. */
    @JvmField public val UNSPECIFIED: InteractionStatus = InteractionStatus(0)

    /**
     * The server is still actively processing user input, running extended thinking, or awaiting
     * asynchronous tool execution. More model output may follow even if
     * [LiveServerContent.turnComplete] is `true`.
     */
    @JvmField public val IN_PROGRESS: InteractionStatus = InteractionStatus(1)

    /** The server has completed all processing, tool execution, and background reasoning. */
    @JvmField public val IDLE: InteractionStatus = InteractionStatus(2)
  }
}
