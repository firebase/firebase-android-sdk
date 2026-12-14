// Copyright 2026 Google LLC
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.google.firebase.crashlytics.internal.common;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.gms.tasks.Task;
import java.util.Map;

/**
 * Internal handle on a finalized report that has not been sent yet. Backs the public {@code
 * UnsentReport}.
 */
public final class UnsentReportEditor {

  /** Applies updates to the finalized report of a session. */
  interface Updater {
    Task<Void> update(
        @NonNull String sessionId,
        @NonNull Map<String, String> customKeys,
        @Nullable String userId);
  }

  private final String sessionId;
  private final long startedAtSeconds;
  private final boolean hasCrash;
  private final Updater updater;

  UnsentReportEditor(
      @NonNull String sessionId,
      long startedAtSeconds,
      boolean hasCrash,
      @NonNull Updater updater) {
    this.sessionId = sessionId;
    this.startedAtSeconds = startedAtSeconds;
    this.hasCrash = hasCrash;
    this.updater = updater;
  }

  @NonNull
  public String getSessionId() {
    return sessionId;
  }

  /** The start time of the report's session, in seconds since the epoch. */
  public long getStartedAtSeconds() {
    return startedAtSeconds;
  }

  public boolean hasCrash() {
    return hasCrash;
  }

  /**
   * Merges the given custom keys into the report and, if userId is not null, sets its user ID. The
   * returned task completes when the update was written, or dropped because the report is gone.
   */
  @NonNull
  public Task<Void> update(@NonNull Map<String, String> customKeys, @Nullable String userId) {
    return updater.update(sessionId, customKeys, userId);
  }
}
