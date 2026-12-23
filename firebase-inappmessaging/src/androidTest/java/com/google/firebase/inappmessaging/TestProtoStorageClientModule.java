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

package com.google.firebase.inappmessaging;

import com.google.firebase.inappmessaging.internal.ProtoStorageClient;
import com.google.firebase.inappmessaging.internal.injection.qualifiers.CampaignCache;
import com.google.firebase.inappmessaging.internal.injection.qualifiers.ImpressionStore;
import com.google.firebase.inappmessaging.internal.injection.qualifiers.RateLimit;
import dagger.Module;
import dagger.Provides;
import javax.inject.Singleton;

/** Test Dagger module supplying {@link ProtoStorageClient} bindings for integration tests. */
@Module
public class TestProtoStorageClientModule {
  private final ProtoStorageClient campaignCache;
  private final ProtoStorageClient impressionStore;
  private final ProtoStorageClient rateLimit;

  public TestProtoStorageClientModule(
      ProtoStorageClient campaignCache,
      ProtoStorageClient impressionStore,
      ProtoStorageClient rateLimit) {
    this.campaignCache = campaignCache;
    this.impressionStore = impressionStore;
    this.rateLimit = rateLimit;
  }

  @Provides
  @Singleton
  @CampaignCache
  public ProtoStorageClient providesProtoStorageClientForCampaign() {
    return campaignCache;
  }

  @Provides
  @Singleton
  @ImpressionStore
  public ProtoStorageClient providesProtoStorageClientForImpressionStore() {
    return impressionStore;
  }

  @Provides
  @Singleton
  @RateLimit
  public ProtoStorageClient providesProtoStorageClientForLimiterStore() {
    return rateLimit;
  }
}
