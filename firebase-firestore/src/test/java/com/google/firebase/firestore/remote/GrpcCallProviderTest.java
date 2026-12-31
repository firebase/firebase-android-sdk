// Copyright 2024 Google LLC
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.firestore.auth.CredentialsProvider;
import com.google.firebase.firestore.auth.User;
import com.google.firebase.firestore.core.DatabaseInfo;
import com.google.firebase.firestore.local.LocalStore;
import com.google.firebase.firestore.local.MemoryPersistence;
import com.google.firebase.firestore.local.Persistence;
import com.google.firebase.firestore.local.QueryEngine;
import com.google.firebase.firestore.model.DatabaseId;
import com.google.firebase.firestore.remote.ConnectivityMonitor.NetworkStatus;
import com.google.firebase.firestore.util.AsyncQueue;
import com.google.firebase.firestore.util.Consumer;
import com.google.firebase.firestore.util.Supplier;
import com.google.firestore.v1.FirestoreGrpc;
import com.google.firestore.v1.ListenRequest;
import com.google.firestore.v1.ListenResponse;
import io.grpc.CallCredentials;
import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.ConnectivityState;
import io.grpc.EquivalentAddressGroup;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.NameResolver;
import io.grpc.NameResolverProvider;
import io.grpc.NameResolverRegistry;
import io.grpc.StatusOr;
import io.grpc.SynchronizationContext;
import io.grpc.okhttp.OkHttpChannelBuilder;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.URI;
import java.util.Collection;
import java.util.Collections;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class GrpcCallProviderTest {

  private OkHttpChannelBuilder realBuilder;

  /**
   * A controllable {@link NameResolverProvider} that holds name resolution until {@link #resolve()}
   * is called, allowing tests to deterministically exercise real gRPC {@code ClientCallImpl} and
   * {@code DelayedClientCall} behavior.
   */
  static final class ControllableNameResolverProvider extends NameResolverProvider {
    private final String scheme = "test-delayed-" + UUID.randomUUID().toString().replace("-", "");
    private final AtomicReference<NameResolver.Listener2> listenerRef = new AtomicReference<>();
    private final AtomicReference<SynchronizationContext> syncContextRef = new AtomicReference<>();
    private final CountDownLatch startedLatch = new CountDownLatch(1);

    String getTarget() {
      return scheme + ":///localhost";
    }

    boolean awaitStarted(long timeout, TimeUnit unit) throws InterruptedException {
      return startedLatch.await(timeout, unit);
    }

    void resolve() throws InterruptedException {
      NameResolver.Listener2 listener = listenerRef.get();
      SynchronizationContext syncContext = syncContextRef.get();
      assertNotNull("NameResolver has not been started", listener);
      assertNotNull("SynchronizationContext not captured", syncContext);
      EquivalentAddressGroup addressGroup =
          new EquivalentAddressGroup(new InetSocketAddress("127.0.0.1", 1));
      NameResolver.ResolutionResult result =
          NameResolver.ResolutionResult.newBuilder()
              .setAddressesOrError(StatusOr.fromValue(Collections.singletonList(addressGroup)))
              .build();
      CountDownLatch resolvedLatch = new CountDownLatch(1);
      syncContext.execute(
          () -> {
            listener.onResult2(result);
            resolvedLatch.countDown();
          });
      assertTrue(resolvedLatch.await(5, TimeUnit.SECONDS));
    }

    @Override
    public NameResolver newNameResolver(URI targetUri, NameResolver.Args args) {
      if (!scheme.equals(targetUri.getScheme())) {
        return null;
      }
      syncContextRef.set(args.getSynchronizationContext());
      return new NameResolver() {
        @Override
        public String getServiceAuthority() {
          return "localhost";
        }

        @Override
        public void start(Listener2 listener) {
          listenerRef.set(listener);
          startedLatch.countDown();
        }

        @Override
        public void shutdown() {}
      };
    }

    @Override
    public String getDefaultScheme() {
      return scheme;
    }

    @Override
    protected boolean isAvailable() {
      return true;
    }

    @Override
    protected int priority() {
      return 5;
    }

    @Override
    public Collection<Class<? extends SocketAddress>> getProducedSocketAddressTypes() {
      return Collections.singleton(InetSocketAddress.class);
    }
  }

  private static void setOverrideChannelBuilderSupplier(Supplier<ManagedChannelBuilder<?>> supplier)
      throws Exception {
    Field field = GrpcCallProvider.class.getDeclaredField("overrideChannelBuilderSupplier");
    field.setAccessible(true);
    field.set(null, supplier);
  }

  @SuppressWarnings("unchecked")
  private static ManagedChannel awaitChannel(GrpcCallProvider grpcCallProvider) throws Exception {
    Field taskField = GrpcCallProvider.class.getDeclaredField("channelTask");
    taskField.setAccessible(true);
    Task<ManagedChannel> task = (Task<ManagedChannel>) taskField.get(grpcCallProvider);
    return awaitOnBackgroundThread(task);
  }

  private static <T> T awaitOnBackgroundThread(Task<T> task) throws Exception {
    AtomicReference<T> result = new AtomicReference<>();
    AtomicReference<Throwable> error = new AtomicReference<>();
    Thread thread =
        new Thread(
            () -> {
              try {
                result.set(Tasks.await(task, 10, TimeUnit.SECONDS));
              } catch (Throwable t) {
                error.set(t);
              }
            });
    thread.start();
    thread.join();
    if (error.get() != null) {
      throw new AssertionError("Failed awaiting task", error.get());
    }
    return result.get();
  }

  private static void shutdownProvider(GrpcCallProvider grpcCallProvider) throws Exception {
    AtomicReference<Throwable> error = new AtomicReference<>();
    Thread thread =
        new Thread(
            () -> {
              try {
                grpcCallProvider.shutdown();
              } catch (Throwable t) {
                error.set(t);
              }
            });
    thread.start();
    thread.join(10_000);
    if (error.get() != null) {
      throw new AssertionError("Failed shutting down GrpcCallProvider", error.get());
    }
  }

  @Before
  public void setUp() throws Exception {
    realBuilder = OkHttpChannelBuilder.forTarget("host");
    setOverrideChannelBuilderSupplier(() -> realBuilder);
  }

  @After
  public void tearDown() throws Exception {
    setOverrideChannelBuilderSupplier(null);
  }

  @Test
  public void configuresChannelFlowControlWindow() throws Exception {
    Context context = ApplicationProvider.getApplicationContext();
    AsyncQueue asyncQueue = new AsyncQueue();
    DatabaseId databaseId = DatabaseId.forProject("project");
    // DatabaseInfo with 512KB flow control window
    DatabaseInfo databaseInfo = new DatabaseInfo(databaseId, "key", "host", true, 512 * 1024);

    GrpcCallProvider grpcCallProvider =
        new GrpcCallProvider(
            asyncQueue, context, databaseInfo, Mockito.mock(CallCredentials.class));

    try {
      awaitChannel(grpcCallProvider);

      // Verify via reflection that the realBuilder's flowControlWindow field is configured with
      // 512KB
      Field flowField = OkHttpChannelBuilder.class.getDeclaredField("flowControlWindow");
      flowField.setAccessible(true);
      int flowControlWindow = (int) flowField.get(realBuilder);

      assertEquals(512 * 1024, flowControlWindow);
    } finally {
      shutdownProvider(grpcCallProvider);
    }
  }

  @Test
  public void grpcExecutor_whenRealGrpcCallCancelledDuringDrain_doesNotPanicAsyncQueue()
      throws Exception {
    // First confirm that an unguarded real gRPC ManagedChannel reproduces the
    // DelayedClientCall.drainPendingCalls() IllegalStateException when shutdownNow() races with
    // halfClose().
    ControllableNameResolverProvider rawResolverProvider = new ControllableNameResolverProvider();
    NameResolverRegistry.getDefaultRegistry().register(rawResolverProvider);
    ManagedChannel rawChannel =
        OkHttpChannelBuilder.forTarget(rawResolverProvider.getTarget()).usePlaintext().build();
    try {
      Queue<Runnable> deferredDrains = new ConcurrentLinkedQueue<>();
      ClientCall<ListenRequest, ListenResponse> rawCall =
          rawChannel.newCall(
              FirestoreGrpc.getListenMethod(),
              CallOptions.DEFAULT.withExecutor(deferredDrains::add));
      rawCall.start(new ClientCall.Listener<ListenResponse>() {}, new Metadata());
      assertTrue(rawResolverProvider.awaitStarted(5, TimeUnit.SECONDS));

      rawResolverProvider.resolve();
      rawChannel.shutdownNow();
      rawCall.halfClose();

      boolean threwIllegalState = false;
      Runnable task;
      while ((task = deferredDrains.poll()) != null) {
        try {
          task.run();
        } catch (IllegalStateException e) {
          threwIllegalState = true;
        }
      }
      assertTrue(
          "Expected unguarded gRPC DelayedClientCall.drainPendingCalls() to throw"
              + " IllegalStateException",
          threwIllegalState);
    } finally {
      rawChannel.shutdownNow();
      NameResolverRegistry.getDefaultRegistry().deregister(rawResolverProvider);
    }

    // Now run the exact same real-gRPC drain race through GrpcCallProvider's guardedGrpcExecutor
    // and verify it suppresses the real cancellation IllegalStateException without panicking
    // AsyncQueue.
    Context context = ApplicationProvider.getApplicationContext();
    AsyncQueue asyncQueue = new AsyncQueue();
    DatabaseId databaseId = DatabaseId.forProject("project");
    DatabaseInfo databaseInfo = new DatabaseInfo(databaseId, "key", "host", false, 512 * 1024);

    ControllableNameResolverProvider resolverProvider = new ControllableNameResolverProvider();
    NameResolverRegistry.getDefaultRegistry().register(resolverProvider);
    setOverrideChannelBuilderSupplier(
        () -> OkHttpChannelBuilder.forTarget(resolverProvider.getTarget()).usePlaintext());

    GrpcCallProvider grpcCallProvider =
        new GrpcCallProvider(
            asyncQueue, context, databaseInfo, Mockito.mock(CallCredentials.class));
    try {
      ManagedChannel channel = awaitChannel(grpcCallProvider);
      ClientCall<ListenRequest, ListenResponse> call =
          awaitOnBackgroundThread(
              grpcCallProvider.createClientCall(FirestoreGrpc.getListenMethod()));

      asyncQueue.runSync(
          () -> call.start(new ClientCall.Listener<ListenResponse>() {}, new Metadata()));
      assertTrue(resolverProvider.awaitStarted(5, TimeUnit.SECONDS));

      // Hold AsyncQueue while name resolution completes so PendingCall.reprocess() enqueues
      // DelayedClientCall.drainPendingCalls() onto guardedGrpcExecutor behind this task.
      CountDownLatch queuePaused = new CountDownLatch(1);
      CountDownLatch resolutionFinished = new CountDownLatch(1);
      CountDownLatch postResetOpsDone = new CountDownLatch(1);
      asyncQueue.enqueueAndForget(
          () -> {
            queuePaused.countDown();
            try {
              assertTrue(resolutionFinished.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
              throw new RuntimeException(e);
            }
            // Queue realCall.cancel() before halfClose() in DelayedClientCall.pendingRunnables so
            // drainPendingCalls() throws gRPC's real cancellation IllegalStateException on
            // guardedGrpcExecutor.
            channel.shutdownNow();
            call.halfClose();
            postResetOpsDone.countDown();
          });

      assertTrue(queuePaused.await(5, TimeUnit.SECONDS));
      resolverProvider.resolve();
      resolutionFinished.countDown();

      assertTrue(postResetOpsDone.await(5, TimeUnit.SECONDS));

      // Synchronously flush AsyncQueue to ensure drainPendingCalls() and afterExecute() ran.
      asyncQueue.runSync(() -> {});

      // guardedGrpcExecutor catches gRPC's real cancellation IllegalStateException and prevents it
      // from tripping AsyncQueue.panic().
      ShadowLooper.idleMainLooper();
    } finally {
      shutdownProvider(grpcCallProvider);
      NameResolverRegistry.getDefaultRegistry().deregister(resolverProvider);
    }
  }

  @Test
  public void grpcExecutor_whenOtherExceptionDuringDrain_panicsAsyncQueue() throws Exception {
    Context context = ApplicationProvider.getApplicationContext();
    AsyncQueue asyncQueue = new AsyncQueue();
    DatabaseId databaseId = DatabaseId.forProject("project");
    DatabaseInfo databaseInfo = new DatabaseInfo(databaseId, "key", "host", true, 512 * 1024);

    GrpcCallProvider grpcCallProvider =
        new GrpcCallProvider(
            asyncQueue, context, databaseInfo, Mockito.mock(CallCredentials.class));

    try {
      awaitChannel(grpcCallProvider);

      Field optionsField = GrpcCallProvider.class.getDeclaredField("callOptions");
      optionsField.setAccessible(true);
      CallOptions callOptions = (CallOptions) optionsField.get(grpcCallProvider);
      Executor grpcExecutor = callOptions.getExecutor();

      CountDownLatch drainExecuted = new CountDownLatch(1);
      Runnable failingRunnable =
          () -> {
            try {
              throw new IllegalStateException("unrelated internal state error");
            } finally {
              drainExecuted.countDown();
            }
          };

      grpcExecutor.execute(failingRunnable);
      assertTrue(drainExecuted.await(5, TimeUnit.SECONDS));

      ShadowLooper shadowLooper = Shadows.shadowOf(android.os.Looper.getMainLooper());
      // Await the panic runnable posted to the Main Looper
      long deadline = System.currentTimeMillis() + 5000;
      while (shadowLooper.isIdle() && System.currentTimeMillis() < deadline) {
        Thread.sleep(10);
      }

      // Non-cancellation exceptions must rethrow, reaching afterExecute() and tripping
      // AsyncQueue.panic().
      assertThrows(RuntimeException.class, ShadowLooper::idleMainLooper);
    } finally {
      shutdownProvider(grpcCallProvider);
    }
  }

  @Test
  public void enterIdleIfTransientFailure_whenTransientFailure_callsEnterIdle() throws Exception {
    AsyncQueue asyncQueue = new AsyncQueue();
    ManagedChannel mockChannel = mock(ManagedChannel.class);
    when(mockChannel.getState(/* requestConnection= */ false))
        .thenReturn(ConnectivityState.TRANSIENT_FAILURE);

    GrpcCallProvider provider =
        createProviderWithChannelTask(asyncQueue, Tasks.forResult(mockChannel));

    asyncQueue.runSync(provider::enterIdleIfTransientFailure);

    verify(mockChannel).getState(/* requestConnection= */ false);
    verify(mockChannel).enterIdle();
    ShadowLooper.idleMainLooper();
  }

  @Test
  public void enterIdleIfTransientFailure_whenNotTransientFailure_isNoOp() throws Exception {
    ConnectivityState[] nonTransientFailureStates = {
      ConnectivityState.READY,
      ConnectivityState.CONNECTING,
      ConnectivityState.IDLE,
      ConnectivityState.SHUTDOWN
    };

    for (ConnectivityState state : nonTransientFailureStates) {
      AsyncQueue asyncQueue = new AsyncQueue();
      ManagedChannel mockChannel = mock(ManagedChannel.class);
      when(mockChannel.getState(/* requestConnection= */ false)).thenReturn(state);

      GrpcCallProvider provider =
          createProviderWithChannelTask(asyncQueue, Tasks.forResult(mockChannel));

      asyncQueue.runSync(provider::enterIdleIfTransientFailure);

      verify(mockChannel).getState(/* requestConnection= */ false);
      verify(mockChannel, never()).enterIdle();
    }

    ShadowLooper.idleMainLooper();
  }

  @Test
  public void enterIdleIfTransientFailure_whenChannelTaskPendingFailedOrShutdown_doesNotThrow()
      throws Exception {
    AsyncQueue asyncQueue = new AsyncQueue();

    // Pending channel initialization
    TaskCompletionSource<ManagedChannel> pendingSource = new TaskCompletionSource<>();
    GrpcCallProvider pendingProvider =
        createProviderWithChannelTask(asyncQueue, pendingSource.getTask());
    asyncQueue.runSync(pendingProvider::enterIdleIfTransientFailure);

    // Failed channel initialization
    GrpcCallProvider failedProvider =
        createProviderWithChannelTask(
            asyncQueue, Tasks.forException(new RuntimeException("channel init failed")));
    asyncQueue.runSync(failedProvider::enterIdleIfTransientFailure);

    // Real provider after shutdown()
    Context context = ApplicationProvider.getApplicationContext();
    DatabaseInfo databaseInfo =
        new DatabaseInfo(DatabaseId.forProject("project"), "key", "host", true, 512 * 1024);
    GrpcCallProvider shutdownProvider =
        new GrpcCallProvider(
            asyncQueue, context, databaseInfo, Mockito.mock(CallCredentials.class));
    awaitChannel(shutdownProvider);
    shutdownProvider(shutdownProvider);
    asyncQueue.runSync(shutdownProvider::enterIdleIfTransientFailure);

    ShadowLooper.idleMainLooper();
  }

  @Test
  @SuppressWarnings("unchecked")
  public void remoteStoreEnableNetwork_entersIdleThroughDatastoreAndChannel() throws Exception {
    AsyncQueue asyncQueue = new AsyncQueue();
    DatabaseId databaseId = DatabaseId.forProject("project");
    ManagedChannel mockChannel = mock(ManagedChannel.class);
    when(mockChannel.getState(/* requestConnection= */ false))
        .thenReturn(ConnectivityState.TRANSIENT_FAILURE);

    GrpcCallProvider provider =
        createProviderWithChannelTask(asyncQueue, Tasks.forResult(mockChannel));
    FirestoreChannel firestoreChannel =
        new FirestoreChannel(
            asyncQueue,
            mock(CredentialsProvider.class),
            mock(CredentialsProvider.class),
            databaseId,
            /* metadataProvider= */ null,
            provider);
    Datastore datastore =
        new Datastore(asyncQueue, new RemoteSerializer(databaseId), firestoreChannel);
    AtomicReference<Consumer<NetworkStatus>> connectivityCallback = new AtomicReference<>();
    ConnectivityMonitor connectivityMonitor =
        new ConnectivityMonitor() {
          @Override
          public void addCallback(Consumer<NetworkStatus> callback) {
            connectivityCallback.set(callback);
          }

          @Override
          public void shutdown() {}
        };
    RemoteStore remoteStore =
        new RemoteStore(
            databaseId,
            mock(RemoteStore.RemoteStoreCallback.class),
            createLocalStore(),
            datastore,
            asyncQueue,
            connectivityMonitor);

    asyncQueue.runSync(remoteStore::enableNetwork);
    verify(mockChannel, times(1)).enterIdle();

    // Verify disableNetwork() never calls enterIdle().
    asyncQueue.runSync(remoteStore::disableNetwork);
    verify(mockChannel, times(1)).enterIdle();

    // Re-enable network, then verify a REACHABLE notification triggers restartNetwork() ->
    // enableNetwork() -> enterIdle().
    asyncQueue.runSync(remoteStore::enableNetwork);
    verify(mockChannel, times(2)).enterIdle();

    connectivityCallback.get().accept(NetworkStatus.REACHABLE);
    asyncQueue.runSync(() -> {});
    verify(mockChannel, times(3)).enterIdle();
    ShadowLooper.idleMainLooper();
  }

  @Test
  public void datastoreEnterIdleIfTransientFailure_whenChannelIsNull_isSafeNoOp() throws Exception {
    AsyncQueue asyncQueue = new AsyncQueue();
    DatabaseId databaseId = DatabaseId.forProject("project");
    Datastore datastore =
        new Datastore(asyncQueue, new RemoteSerializer(databaseId), /* channel= */ null);
    RemoteStore remoteStore =
        new RemoteStore(
            databaseId,
            mock(RemoteStore.RemoteStoreCallback.class),
            createLocalStore(),
            datastore,
            asyncQueue,
            mock(ConnectivityMonitor.class));

    asyncQueue.runSync(datastore::enterIdleIfTransientFailure);
    asyncQueue.runSync(remoteStore::enableNetwork);

    ShadowLooper.idleMainLooper();
  }

  private static GrpcCallProvider createProviderWithChannelTask(
      AsyncQueue asyncQueue, Task<ManagedChannel> replacementTask) throws Exception {
    Context context = ApplicationProvider.getApplicationContext();
    DatabaseInfo databaseInfo =
        new DatabaseInfo(DatabaseId.forProject("project"), "key", "host", true, 512 * 1024);
    GrpcCallProvider provider =
        new GrpcCallProvider(
            asyncQueue, context, databaseInfo, Mockito.mock(CallCredentials.class));

    // Shut down the initial background-created channel before swapping channelTask so no stray
    // state-change callbacks or threads leak into the test.
    ManagedChannel initialChannel = awaitChannel(provider);
    asyncQueue.runSync(() -> {});
    initialChannel.shutdownNow();
    asyncQueue.runSync(() -> {});

    Field taskField = GrpcCallProvider.class.getDeclaredField("channelTask");
    taskField.setAccessible(true);
    taskField.set(provider, replacementTask);
    return provider;
  }

  private static LocalStore createLocalStore() {
    Persistence persistence = MemoryPersistence.createEagerGcMemoryPersistence();
    persistence.start();
    LocalStore localStore = new LocalStore(persistence, new QueryEngine(), User.UNAUTHENTICATED);
    localStore.start();
    return localStore;
  }
}
