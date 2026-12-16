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

package com.google.firebase.ai.ondevice.interop

/**
 * Represents a content generation response from the model.
 *
 * @property candidates The individual responses from the model.
 * @property modelVersion The version of the model that generated the response.
 * @property thoughtProcess The reasoning process from the model, if thinking mode was enabled.
 */
public class GenerateContentResponse
@JvmOverloads
constructor(
  public val candidates: List<Candidate>,
  public val modelVersion: String? = null,
  public val thoughtProcess: List<Candidate> = emptyList(),
) {}
