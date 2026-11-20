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

package com.google.firebase.crashlytics.internal;

import androidx.annotation.NonNull;

/**
 * Internal source of App Quality Session ID updates forwarded from Crashlytics's Firebase Sessions
 * subscriber.
 *
 * @hide
 */
public interface AppQualitySessionSource {
  /** Listener notified when Firebase Sessions delivers a new App Quality Session ID. */
  interface Listener {
    void onAppQualitySessionChanged(@NonNull String appQualitySessionId);
  }

  /**
   * Registers a listener for App Quality Session ID updates. If Crashlytics has already received
   * an ID, Crashlytics notifies the listener with that ID before this call returns.
   */
  void registerListener(@NonNull Listener listener);
}
