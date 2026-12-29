// Copyright 2019 Google LLC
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

package com.google.firebase.firestore.remote;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.heartbeatinfo.HeartBeatInfo;
import com.google.firebase.inject.Provider;
import com.google.firebase.platforminfo.UserAgentPublisher;
import io.grpc.Metadata;

/**
 * Provides an implementation of the GrpcMetadataProvider interface.
 *
 * <p>This updates the metadata with platformInfo string and the heartBeatInfo code.
 */
public class FirebaseClientGrpcMetadataProvider implements GrpcMetadataProvider {

  private final Provider<HeartBeatInfo> heartBeatInfoProvider;
  private final Provider<UserAgentPublisher> userAgentPublisherProvider;
  private final FirebaseOptions firebaseOptions;
  private final Provider<Boolean> dataCollectionDefaultEnabledProvider;

  private static final String HEART_BEAT_TAG = "fire-fst";

  private static final Metadata.Key<String> HEART_BEAT_HEADER =
      Metadata.Key.of("x-firebase-client-log-type", Metadata.ASCII_STRING_MARSHALLER);

  private static final Metadata.Key<String> USER_AGENT_HEADER =
      Metadata.Key.of("x-firebase-client", Metadata.ASCII_STRING_MARSHALLER);

  private static final Metadata.Key<String> GMP_APP_ID_HEADER =
      Metadata.Key.of("x-firebase-gmpid", Metadata.ASCII_STRING_MARSHALLER);

  public FirebaseClientGrpcMetadataProvider(
      @NonNull Provider<UserAgentPublisher> userAgentPublisherProvider,
      @NonNull Provider<HeartBeatInfo> heartBeatInfoProvider,
      @Nullable FirebaseOptions firebaseOptions) {
    this(userAgentPublisherProvider, heartBeatInfoProvider, firebaseOptions, () -> true);
  }

  public FirebaseClientGrpcMetadataProvider(
      @NonNull Provider<UserAgentPublisher> userAgentPublisherProvider,
      @NonNull Provider<HeartBeatInfo> heartBeatInfoProvider,
      @Nullable FirebaseOptions firebaseOptions,
      @NonNull Provider<Boolean> dataCollectionDefaultEnabledProvider) {
    this.userAgentPublisherProvider = userAgentPublisherProvider;
    this.heartBeatInfoProvider = heartBeatInfoProvider;
    this.firebaseOptions = firebaseOptions;
    this.dataCollectionDefaultEnabledProvider = dataCollectionDefaultEnabledProvider;
  }

  @Override
  public void updateMetadata(@NonNull Metadata metadata) {
    if (isDataCollectionDefaultEnabled()) {
      HeartBeatInfo heartBeatInfo = heartBeatInfoProvider.get();
      UserAgentPublisher userAgentPublisher = userAgentPublisherProvider.get();
      if (heartBeatInfo == null || userAgentPublisher == null) {
        return;
      }

      int heartBeatCode = heartBeatInfo.getHeartBeatCode(HEART_BEAT_TAG).getCode();
      // Non-zero values indicate some kind of heartbeat should be sent.
      if (heartBeatCode != 0) {
        metadata.put(HEART_BEAT_HEADER, Integer.toString(heartBeatCode));
      }

      metadata.put(USER_AGENT_HEADER, userAgentPublisher.getUserAgent());
    }
    maybeAddGmpAppId(metadata);
  }

  private boolean isDataCollectionDefaultEnabled() {
    try {
      return Boolean.TRUE.equals(dataCollectionDefaultEnabledProvider.get());
    } catch (IllegalStateException e) {
      return false;
    }
  }

  private void maybeAddGmpAppId(@NonNull Metadata metadata) {
    if (firebaseOptions == null) {
      return;
    }

    String gmpAppId = firebaseOptions.getApplicationId();
    if (gmpAppId.length() != 0) {
      metadata.put(GMP_APP_ID_HEADER, gmpAppId);
    }
  }
}
