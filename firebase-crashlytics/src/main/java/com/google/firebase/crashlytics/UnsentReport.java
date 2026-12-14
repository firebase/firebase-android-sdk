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

package com.google.firebase.crashlytics;

import androidx.annotation.NonNull;
import com.google.firebase.crashlytics.internal.common.UnsentReportEditor;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;

/**
 * A Crashlytics report from a previous run of the app that has not been sent yet. It provides a way
 * to add information to the report before it is sent, for example feedback gathered from the user
 * on the next run of the app.
 *
 * <p>Obtain an instance from {@link FirebaseCrashlytics#checkAndUpdateUnsentReports()}, and update
 * it before calling {@link FirebaseCrashlytics#sendUnsentReports()} or {@link
 * FirebaseCrashlytics#deleteUnsentReports()}. Updates made after either of those calls are ignored.
 */
public class UnsentReport {

  private final UnsentReportEditor editor;

  UnsentReport(@NonNull UnsentReportEditor editor) {
    this.editor = editor;
  }

  /** Returns the unique ID of the report. */
  @NonNull
  public String getReportId() {
    return editor.getSessionId();
  }

  /** Returns the date the report was created. */
  @NonNull
  public Date getDateCreated() {
    return new Date(editor.getStartedAtSeconds() * 1000);
  }

  /** Returns true when one of the events in the report is a crash. */
  public boolean hasCrash() {
    return editor.hasCrash();
  }

  /**
   * Sets a custom key and value on every event in the report. If the key was already set when an
   * event was recorded, its value is replaced.
   *
   * <p>The same limits apply as for {@link FirebaseCrashlytics#setCustomKey(String, String)}: a
   * maximum of 64 key/value pairs per event, and keys or values that exceed 1024 characters are
   * truncated.
   *
   * @param key A unique key
   * @param value A value to be associated with the given key
   */
  public void setCustomKey(@NonNull String key, @NonNull String value) {
    editor.update(Collections.singletonMap(key, value), /* userId= */ null);
  }

  /**
   * Sets multiple custom keys and values on every event in the report. If a key was already set
   * when an event was recorded, its value is replaced.
   *
   * <p>The same limits apply as for {@link FirebaseCrashlytics#setCustomKeys(CustomKeysAndValues)}.
   *
   * @param keysAndValues A dictionary of keys and the values to associate with each key
   */
  public void setCustomKeys(@NonNull CustomKeysAndValues keysAndValues) {
    editor.update(new HashMap<>(keysAndValues.keysAndValues), /* userId= */ null);
  }

  /**
   * Sets the user ID (identifier) that is associated with the report, replacing the user ID that
   * was set when the report was recorded, if any.
   *
   * @param identifier a unique identifier for the user of the report
   */
  public void setUserId(@NonNull String identifier) {
    editor.update(Collections.emptyMap(), identifier);
  }
}
