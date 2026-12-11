// Copyright 2018 Google LLC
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

package com.google.android.datatransport.runtime.backends;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.datatransport.runtime.time.TestClock;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class BackendRegistryTest {

  private final CreationContextFactory creationContextFactory =
      new CreationContextFactory(
          ApplicationProvider.getApplicationContext(), new TestClock(1), new TestClock(2));
  private final BackendRegistry registry =
      new MetadataBackendRegistry(
          ApplicationProvider.getApplicationContext(), creationContextFactory);

  private final BackendFactory mockBackendFactory = mock(BackendFactory.class);
  private final BackendRegistry fakeRegistry =
      new MetadataBackendRegistry(
          new MetadataBackendRegistry.BackendFactoryProvider(
              ApplicationProvider.getApplicationContext()) {
            @Nullable
            @Override
            BackendFactory get(String name) {
              return mockBackendFactory;
            }
          },
          creationContextFactory);

  @Test
  public void get_withRegisteredBackendName_shouldReturnCorrectBackend() {
    assertThat(registry.get("testBackend")).isInstanceOf(TestBackendFactory.TestBackend.class);
  }

  @Test
  public void get_withUnknownBackend_name_shouldReturnNull() {
    assertThat(registry.get("unknown")).isNull();
  }

  @Test
  public void get_calls_transportFactory_withCorrectCreationContext() {
    fakeRegistry.get("testBackend");

    verify(mockBackendFactory).create(creationContextFactory.create("testBackend"));

    fakeRegistry.get("unknown");
    verify(mockBackendFactory).create(creationContextFactory.create("unknown"));
  }

  @Test
  public void get_queriesServiceInfoWithDirectBootFlags() throws Exception {
    Context mockContext = mock(Context.class);
    PackageManager mockPackageManager = mock(PackageManager.class);
    when(mockContext.getPackageName()).thenReturn("com.example.app");
    when(mockContext.getPackageManager()).thenReturn(mockPackageManager);
    ServiceInfo serviceInfo = new ServiceInfo();
    Bundle metadata = new Bundle();
    metadata.putString("backend:" + TestBackendFactory.class.getName(), "testBackend");
    serviceInfo.metaData = metadata;
    when(mockPackageManager.getServiceInfo(any(ComponentName.class), anyInt()))
        .thenReturn(serviceInfo);

    BackendRegistry directBootRegistry =
        new MetadataBackendRegistry(mockContext, creationContextFactory);

    assertThat(directBootRegistry.get("testBackend"))
        .isInstanceOf(TestBackendFactory.TestBackend.class);
    verify(mockPackageManager)
        .getServiceInfo(
            eq(new ComponentName(mockContext, TransportBackendDiscovery.class)),
            eq(
                PackageManager.GET_META_DATA
                    | PackageManager.MATCH_DIRECT_BOOT_AWARE
                    | PackageManager.MATCH_DIRECT_BOOT_UNAWARE));
  }

  @Test
  public void get_whenInitialDiscoveryFails_retriesOnSubsequentLookup() throws Exception {
    Context mockContext = mock(Context.class);
    PackageManager mockPackageManager = mock(PackageManager.class);
    when(mockContext.getPackageName()).thenReturn("com.example.app");
    when(mockContext.getPackageManager()).thenReturn(mockPackageManager);
    ServiceInfo serviceInfo = new ServiceInfo();
    Bundle metadata = new Bundle();
    metadata.putString("backend:" + TestBackendFactory.class.getName(), "testBackend");
    serviceInfo.metaData = metadata;
    when(mockPackageManager.getServiceInfo(any(ComponentName.class), anyInt()))
        .thenThrow(new PackageManager.NameNotFoundException("locked"))
        .thenReturn(serviceInfo);

    BackendRegistry retryingRegistry =
        new MetadataBackendRegistry(mockContext, creationContextFactory);

    assertThat(retryingRegistry.get("testBackend")).isNull();
    assertThat(retryingRegistry.get("testBackend"))
        .isInstanceOf(TestBackendFactory.TestBackend.class);
  }
}
