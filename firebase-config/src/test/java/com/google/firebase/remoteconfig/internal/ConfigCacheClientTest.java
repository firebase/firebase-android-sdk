// Copyright 2018 Google LLC
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
//
// You may obtain a copy of the License at
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.google.firebase.remoteconfig.internal;

import static com.google.common.truth.Truth.assertThat;
import static com.google.firebase.remoteconfig.testutil.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import androidx.test.core.app.ApplicationProvider;
import com.google.android.gms.common.internal.Preconditions;
import com.google.android.gms.shadows.common.internal.ShadowPreconditions;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.common.collect.ImmutableMap;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.stubbing.Answer;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Unit tests for the {@link ConfigCacheClient}.
 *
 * @author Miraziz Yusupov
 */
@RunWith(RobolectricTestRunner.class)
@Config(
    manifest = Config.NONE,
    shadows = {ShadowPreconditions.class})
public class ConfigCacheClientTest {
  private static final IOException IO_EXCEPTION = new IOException("File I/O failed.");

  @Mock private ConfigStorageClient mockStorageClient;

  private ExecutorService testingThreadPool;
  private ExecutorService cacheThreadPool;
  private ConfigCacheClient cacheClient;
  private ConfigContainer configContainer;
  private ConfigContainer configContainer2;

  @Before
  public void setUp() throws Exception {
    MockitoAnnotations.initMocks(this);

    cacheThreadPool = Executors.newFixedThreadPool(/* nThreads= */ 2);
    testingThreadPool = Executors.newFixedThreadPool(/* nThreads= */ 3);

    ConfigCacheClient.clearInstancesForTest();
    when(mockStorageClient.getFileName()).thenReturn("FILE_NAME");
    cacheClient = ConfigCacheClient.getInstance(cacheThreadPool, mockStorageClient);

    configContainer =
        ConfigContainer.newBuilder()
            .replaceConfigsWith(ImmutableMap.of("long_param", "1L", "string_param", "string_value"))
            .withFetchTime(new Date(1000L))
            .build();

    configContainer2 =
        ConfigContainer.newBuilder()
            .replaceConfigsWith(
                ImmutableMap.of("string_param", "string_value", "double_param", "0.1"))
            .withFetchTime(new Date(2000L))
            .build();
  }

  @Test
  public void put_validContainer_writesToFileAndSetsCache() throws Exception {
    ConfigContainer putContainer = Tasks.await(cacheClient.put(configContainer));

    verifyFileWrites(configContainer);

    assertThat(putContainer).isEqualTo(configContainer);
    assertThat(cacheClient.getCachedContainerTask().getResult()).isEqualTo(configContainer);
  }

  @Test
  public void put_fileWriteFails_keepsCacheNull() throws Exception {
    when(mockStorageClient.write(configContainer)).thenThrow(IO_EXCEPTION);

    Task<ConfigContainer> putTask = cacheClient.put(configContainer);
    assertThrows(ExecutionException.class, () -> Tasks.await(putTask));

    assertThat(putTask.getException()).isInstanceOf(IOException.class);
    assertThat(cacheClient.getCachedContainerTask()).isNull();
  }

  @Test
  public void put_secondFileWriteFails_keepsFirstContainerInCache() throws Exception {
    when(mockStorageClient.write(configContainer2)).thenThrow(IO_EXCEPTION);

    Tasks.await(cacheClient.put(configContainer));
    Preconditions.checkArgument(
        cacheClient.getCachedContainerTask().getResult().equals(configContainer));

    Task<ConfigContainer> failedPutTask = cacheClient.put(configContainer2);
    assertThrows(ExecutionException.class, () -> Tasks.await(failedPutTask));

    verifyFileWrites(configContainer, configContainer2);

    assertThat(failedPutTask.getException()).isInstanceOf(IOException.class);
    assertThat(cacheClient.getCachedContainerTask().getResult()).isEqualTo(configContainer);
  }

  @Test
  public void putMerged_noStoredDefaults_writesSuppliedValues() throws Exception {
    ConfigContainer result = Tasks.await(cacheClient.putMerged(configContainer));

    verifyFileWrites(configContainer);
    assertThat(result).isEqualTo(configContainer);
    assertThat(Tasks.await(cacheClient.get())).isEqualTo(result);
  }

  @Test
  public void putMerged_storedDefaults_preservesOtherKeysAndOverwritesMatches() throws Exception {
    when(mockStorageClient.readForUpdate()).thenReturn(configContainer);
    ConfigContainer updates =
        ConfigContainer.newBuilder()
            .replaceConfigsWith(ImmutableMap.of("string_param", "updated", "new_param", "new"))
            .build();

    ConfigContainer result = Tasks.await(cacheClient.putMerged(updates));

    assertThat(result.getConfigs().length()).isEqualTo(3);
    assertThat(result.getConfigs().getString("long_param")).isEqualTo("1L");
    assertThat(result.getConfigs().getString("string_param")).isEqualTo("updated");
    assertThat(result.getConfigs().getString("new_param")).isEqualTo("new");
    assertThat(configContainer.getConfigs().getString("string_param")).isEqualTo("string_value");
    verifyFileWrites(result);
    assertThat(Tasks.await(cacheClient.get())).isEqualTo(result);
  }

  @Test
  public void putMerged_readFails_doesNotOverwriteDefaults() throws Exception {
    when(mockStorageClient.readForUpdate()).thenThrow(IO_EXCEPTION);

    Task<ConfigContainer> result = cacheClient.putMerged(configContainer);

    assertThrows(ExecutionException.class, () -> Tasks.await(result));
    assertThat(result.getException()).isEqualTo(IO_EXCEPTION);
    verify(mockStorageClient, never()).write(any(ConfigContainer.class));
  }

  @Test
  public void putMerged_writeFails_keepsCachedDefaults() throws Exception {
    Tasks.await(cacheClient.put(configContainer));
    when(mockStorageClient.write(any(ConfigContainer.class))).thenThrow(IO_EXCEPTION);

    Task<ConfigContainer> result = cacheClient.putMerged(configContainer2);

    assertThrows(ExecutionException.class, () -> Tasks.await(result));
    assertThat(result.getException()).isEqualTo(IO_EXCEPTION);
    assertThat(Tasks.await(cacheClient.get())).isEqualTo(configContainer);
  }

  @Test
  public void putMerged_retryAfterFileBecomesUnreadable_preservesPreviousDefaults()
      throws Exception {
    when(mockStorageClient.readForUpdate()).thenReturn(configContainer).thenThrow(IO_EXCEPTION);
    when(mockStorageClient.write(any(ConfigContainer.class)))
        .thenThrow(IO_EXCEPTION)
        .thenAnswer(invocation -> null);

    Task<ConfigContainer> failedMerge = cacheClient.putMerged(configContainer2);
    assertThrows(ExecutionException.class, () -> Tasks.await(failedMerge));

    ConfigContainer result = Tasks.await(cacheClient.putMerged(configContainer2));

    assertThat(result.getConfigs().getString("long_param")).isEqualTo("1L");
    assertThat(result.getConfigs().getString("double_param")).isEqualTo("0.1");
  }

  @Test
  public void putMerged_afterFailedReplacement_usesPreviouslyLoadedDefaults() throws Exception {
    when(mockStorageClient.read()).thenReturn(configContainer);
    assertThat(Tasks.await(cacheClient.get())).isEqualTo(configContainer);
    when(mockStorageClient.write(any(ConfigContainer.class)))
        .thenThrow(IO_EXCEPTION)
        .thenAnswer(invocation -> null);
    when(mockStorageClient.readForUpdate()).thenThrow(IO_EXCEPTION);
    Task<ConfigContainer> failedReplacement = cacheClient.put(configContainer2);
    assertThrows(ExecutionException.class, () -> Tasks.await(failedReplacement));

    ConfigContainer result = Tasks.await(cacheClient.putMerged(configContainer2));

    assertThat(result.getConfigs().getString("long_param")).isEqualTo("1L");
    assertThat(result.getConfigs().getString("double_param")).isEqualTo("0.1");
  }

  @Test
  public void putMerged_afterClear_doesNotRestoreDefaultsIfFileSurvives() throws Exception {
    when(mockStorageClient.readForUpdate()).thenReturn(configContainer);
    cacheClient.clear();

    ConfigContainer result = Tasks.await(cacheClient.putMerged(configContainer2));

    assertThat(result).isEqualTo(configContainer2);
    verify(mockStorageClient, never()).readForUpdate();
  }

  @Test
  public void putMerged_afterEmptyStartupRead_readsExistingDefaultsAgain() throws Exception {
    when(mockStorageClient.read()).thenReturn(null);
    when(mockStorageClient.readForUpdate()).thenReturn(configContainer);
    assertThat(Tasks.await(cacheClient.get())).isNull();

    ConfigContainer result = Tasks.await(cacheClient.putMerged(configContainer2));

    assertThat(result.getConfigs().getString("long_param")).isEqualTo("1L");
    assertThat(result.getConfigs().getString("double_param")).isEqualTo("0.1");
  }

  @Test
  public void putMerged_afterDiskOnlyWrite_mergesNewerStorageContents() throws Exception {
    Tasks.await(cacheClient.put(configContainer));
    Tasks.await(cacheClient.put(configContainer2, /* shouldUpdateInMemoryContainer= */ false));
    assertThat(Tasks.await(cacheClient.get())).isEqualTo(configContainer);
    ConfigContainer updates =
        ConfigContainer.newBuilder()
            .replaceConfigsWith(ImmutableMap.of("new_param", "new"))
            .build();

    ConfigContainer result = Tasks.await(cacheClient.putMerged(updates));

    assertThat(result.getConfigs().has("long_param")).isFalse();
    assertThat(result.getConfigs().getString("double_param")).isEqualTo("0.1");
    assertThat(result.getConfigs().getString("new_param")).isEqualTo("new");
  }

  @Test
  public void putMerged_defaultsOnDisk_persistsMergeForNextCacheClient() throws Exception {
    ConfigStorageClient storage =
        ConfigStorageClient.getInstance(
            ApplicationProvider.getApplicationContext(), "merged-defaults.json");
    try {
      storage.write(configContainer);
      ConfigCacheClient coldCache = ConfigCacheClient.getInstance(cacheThreadPool, storage);
      Tasks.await(coldCache.putMerged(configContainer2));

      ConfigCacheClient.clearInstancesForTest();
      ConfigCacheClient reopenedCache = ConfigCacheClient.getInstance(cacheThreadPool, storage);
      ConfigContainer result = Tasks.await(reopenedCache.get());

      assertThat(result.getConfigs().length()).isEqualTo(3);
      assertThat(result.getConfigs().getString("long_param")).isEqualTo("1L");
      assertThat(result.getConfigs().getString("double_param")).isEqualTo("0.1");
    } finally {
      storage.clear();
    }
  }

  @Test
  public void putMerged_overlappingMerges_preserveBothSetsOfDefaults() throws Exception {
    AtomicReference<ConfigContainer> stored = new AtomicReference<>();
    CountDownLatch firstWriteStarted = new CountDownLatch(1);
    CountDownLatch allowFirstWrite = new CountDownLatch(1);
    CountDownLatch secondMergeStarted = new CountDownLatch(1);
    ConfigCacheClient.clearInstancesForTest();
    ConfigCacheClient overlappingCache =
        ConfigCacheClient.getInstance(
            command ->
                cacheThreadPool.execute(
                    () -> {
                      if (firstWriteStarted.getCount() == 0) {
                        secondMergeStarted.countDown();
                      }
                      command.run();
                    }),
            mockStorageClient);
    when(mockStorageClient.readForUpdate()).thenAnswer(invocation -> stored.get());
    when(mockStorageClient.write(any(ConfigContainer.class)))
        .thenAnswer(
            invocation -> {
              ConfigContainer container = invocation.getArgument(0);
              if (container.equals(configContainer)) {
                firstWriteStarted.countDown();
                if (!allowFirstWrite.await(5, TimeUnit.SECONDS)) {
                  throw new IOException("Timed out waiting to write first defaults.");
                }
              }
              stored.set(container);
              return null;
            });

    Task<ConfigContainer> first = overlappingCache.putMerged(configContainer);
    try {
      assertThat(firstWriteStarted.await(5, TimeUnit.SECONDS)).isTrue();
      Task<ConfigContainer> second = overlappingCache.putMerged(configContainer2);
      assertThat(secondMergeStarted.await(5, TimeUnit.SECONDS)).isTrue();

      assertThrows(TimeoutException.class, () -> Tasks.await(second, 250, TimeUnit.MILLISECONDS));
      allowFirstWrite.countDown();
      Tasks.await(first, 5, TimeUnit.SECONDS);
      ConfigContainer result = Tasks.await(second, 5, TimeUnit.SECONDS);

      assertThat(result.getConfigs().length()).isEqualTo(3);
      assertThat(result.getConfigs().getString("long_param")).isEqualTo("1L");
      assertThat(result.getConfigs().getString("double_param")).isEqualTo("0.1");
      assertThat(stored.get()).isEqualTo(result);
      assertThat(Tasks.await(overlappingCache.get())).isEqualTo(result);
    } finally {
      allowFirstWrite.countDown();
    }
  }

  @Test
  public void get_hasCachedValue_returnsCache() throws Exception {
    Tasks.await(cacheClient.put(configContainer));
    Preconditions.checkArgument(
        cacheClient.getCachedContainerTask().getResult().equals(configContainer));

    ConfigContainer getContainer = Tasks.await(cacheClient.get());

    verify(mockStorageClient, never()).read();
    assertThat(getContainer).isEqualTo(configContainer);
  }

  @Test
  public void get_hasNoCachedValue_readsFileAndSetsCache() throws Exception {
    when(mockStorageClient.read()).thenReturn(configContainer);

    ConfigContainer getContainer = Tasks.await(cacheClient.get());
    assertThat(getContainer).isEqualTo(configContainer);

    assertThat(cacheClient.getCachedContainerTask().getResult()).isEqualTo(configContainer);
  }

  @Test
  public void get_hasNoCachedValueAndFileReadFails_throwsIOException() throws Exception {
    when(mockStorageClient.read()).thenThrow(IO_EXCEPTION);

    Task<ConfigContainer> getTask = cacheClient.get();
    assertThrows(ExecutionException.class, () -> Tasks.await(getTask));

    assertThat(getTask.getException()).isInstanceOf(IOException.class);
  }

  @Test
  public void get_hasFailedCacheValue_readsFileAndSetsCache() throws Exception {
    when(mockStorageClient.read()).thenThrow(IO_EXCEPTION);
    Task<ConfigContainer> getTask = cacheClient.get();
    assertThrows(ExecutionException.class, () -> Tasks.await(getTask));
    Preconditions.checkArgument(getTask.getException() instanceof IOException);

    doReturn(configContainer).when(mockStorageClient).read();

    ConfigContainer getContainer = Tasks.await(cacheClient.get());

    assertThat(getContainer).isEqualTo(configContainer);
  }

  @Test
  public void get_hasMultipleGetCallsInDifferentThreads_readsFileAndSetsCacheOnce()
      throws Exception {
    when(mockStorageClient.read()).thenReturn(configContainer);

    List<Task<ConfigContainer>> getTasks = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      getTasks.add(Tasks.call(testingThreadPool, () -> Tasks.await(cacheClient.get())));
    }

    for (Task<ConfigContainer> getTask : getTasks) {
      assertThat(Tasks.await(getTask)).isEqualTo(configContainer);
    }
    verify(mockStorageClient, times(1)).read();
  }

  @Test
  public void get_firstTwoFileReadsFail_readsFileAndSetsCacheThreeTimes() throws Exception {
    doThrow(IO_EXCEPTION).when(mockStorageClient).read();
    assertThrows(ExecutionException.class, () -> Tasks.await(cacheClient.get()));
    assertThrows(ExecutionException.class, () -> Tasks.await(cacheClient.get()));

    doReturn(configContainer).when(mockStorageClient).read();
    for (int getCallIndex = 0; getCallIndex < 5; getCallIndex++) {
      assertThat(Tasks.await(cacheClient.get())).isEqualTo(configContainer);
    }

    // Three file reads: 2 failures and 1 success.
    verify(mockStorageClient, times(3)).read();
  }

  @Test
  public void getBlocking_hasCachedValue_returnsCache() throws Exception {
    Tasks.await(cacheClient.put(configContainer));
    Preconditions.checkArgument(
        cacheClient.getCachedContainerTask().getResult().equals(configContainer));

    ConfigContainer readConfig = cacheClient.getBlocking();

    assertThat(readConfig).isEqualTo(configContainer);

    verify(mockStorageClient, never()).read();
  }

  @Test
  public void getBlocking_hasNoCachedValueAndFileReadTimesOut_returnsNull() throws Exception {
    when(mockStorageClient.read()).thenAnswer(BLOCK_INDEFINITELY);

    ConfigContainer container = cacheClient.getBlocking(/* diskReadTimeoutInSeconds= */ 0L);

    assertThat(container).isNull();
  }

  @Test
  public void getBlocking_hasNoCachedValueAndFileReadFails_returnsNull() throws Exception {
    when(mockStorageClient.read()).thenThrow(IO_EXCEPTION);

    ConfigContainer container = cacheClient.getBlocking();

    assertThat(container).isNull();
  }

  @Test
  public void getBlocking_hasFailedCacheValue_blocksOnFileReadAndReturnsFileContainer()
      throws Exception {
    when(mockStorageClient.read()).thenThrow(IO_EXCEPTION);
    Task<ConfigContainer> getTask = cacheClient.get();
    assertThrows(ExecutionException.class, () -> Tasks.await(getTask));
    Preconditions.checkArgument(getTask.getException() instanceof IOException);

    doReturn(configContainer).when(mockStorageClient).read();

    ConfigContainer container = cacheClient.getBlocking();

    assertThat(container).isEqualTo(configContainer);
  }

  @Test
  public void getBlocking_hasNoCachedValue_blocksOnFileReadAndReturnsFileContainer()
      throws Exception {
    when(mockStorageClient.read()).thenReturn(configContainer);

    ConfigContainer container = cacheClient.getBlocking();

    assertThat(container).isEqualTo(configContainer);
  }

  @Test
  public void getBlocking_firstTwoFileReadsFail_readsFileAndSetsCacheThreeTimes() throws Exception {
    doThrow(IO_EXCEPTION).when(mockStorageClient).read();
    assertThat(cacheClient.getBlocking()).isNull();
    assertThat(cacheClient.getBlocking()).isNull();

    doReturn(configContainer).when(mockStorageClient).read();
    for (int getCallIndex = 0; getCallIndex < 5; getCallIndex++) {
      assertThat(cacheClient.getBlocking()).isEqualTo(configContainer);
    }

    verify(mockStorageClient, times(3)).read();
  }

  @Test
  public void clear_hasNoCachedValue_setsCacheContainerToNull() {
    Preconditions.checkArgument(cacheClient.getCachedContainerTask() == null);

    cacheClient.clear();

    verify(mockStorageClient).clear();

    assertThat(cacheClient.getCachedContainerTask().getResult()).isNull();
  }

  @Test
  public void clear_hasCachedValue_setsCacheContainerToNull() throws Exception {
    Tasks.await(cacheClient.put(configContainer));
    Preconditions.checkArgument(
        cacheClient.getCachedContainerTask().getResult().equals(configContainer));

    cacheClient.clear();

    verify(mockStorageClient).clear();

    assertThat(cacheClient.getCachedContainerTask().getResult()).isNull();
    assertThat(Tasks.await(cacheClient.get())).isNull();
  }

  @Test
  public void clear_hasOngoingGetCall_setsCacheContainerToNull() throws Exception {
    when(mockStorageClient.read()).thenReturn(configContainer);
    Tasks.call(testingThreadPool, () -> Tasks.await(cacheClient.get()));

    cacheClient.clear();

    verify(mockStorageClient).clear();

    assertThat(cacheClient.getCachedContainerTask().getResult()).isNull();
    assertThat(Tasks.await(cacheClient.get())).isNull();
  }

  private void verifyFileWrites(ConfigContainer... containers) throws Exception {
    int numContainers = containers.length;
    ArgumentCaptor<ConfigContainer> captor = ArgumentCaptor.forClass(ConfigContainer.class);
    verify(mockStorageClient, times(numContainers)).write(captor.capture());

    List<ConfigContainer> capturedContainers = captor.getAllValues();
    for (int i = 0; i < numContainers; i++) {
      assertThat(capturedContainers.get(i)).isEqualTo(containers[i]);
    }
  }

  @After
  public void cleanUp() {
    cacheThreadPool.shutdownNow();
    testingThreadPool.shutdownNow();
  }

  /**
   * A Mockito "answer" that blocks indefinitely. The only way that {@link Answer#answer} will
   * return is if its thread is interrupted. This may be useful to cause a method to never return,
   * which should result in a timeout waiting for the operation to complete.
   * <p>
   * Example:
   * {@code when(foo.get()).thenAnswer(BLOCK_INDEFINITELY); }
   */
  private static final Answer<ConfigContainer> BLOCK_INDEFINITELY =
      invocation -> {
        Thread.sleep(Long.MAX_VALUE);
        throw new RuntimeException("BLOCK_INDEFINITELY.answer() should never get here");
      };
}
