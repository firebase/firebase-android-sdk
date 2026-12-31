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

import android.content.Context;
import com.google.android.gms.common.GooglePlayServicesNotAvailableException;
import com.google.android.gms.common.GooglePlayServicesRepairableException;
import com.google.android.gms.security.ProviderInstaller;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.firestore.core.DatabaseInfo;
import com.google.firebase.firestore.util.AsyncQueue;
import com.google.firebase.firestore.util.AsyncQueue.DelayedTask;
import com.google.firebase.firestore.util.AsyncQueue.TimerId;
import com.google.firebase.firestore.util.Executors;
import com.google.firebase.firestore.util.Logger;
import com.google.firebase.firestore.util.Supplier;
import com.google.firestore.v1.FirestoreGrpc;
import io.grpc.CallCredentials;
import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.ConnectivityState;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.MethodDescriptor;
import io.grpc.android.AndroidChannelBuilder;
import io.grpc.okhttp.OkHttpChannelBuilder;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/** Manages the gRPC channel and encapsulates all SSL and gRPC initialization. */
// PORTING NOTE: This class only exists on Android.
public class GrpcCallProvider {

  private static final String LOG_TAG = "GrpcCallProvider";

  private static Supplier<ManagedChannelBuilder<?>> overrideChannelBuilderSupplier;

  private Task<ManagedChannel> channelTask;
  private final AsyncQueue asyncQueue;

  private CallOptions callOptions;

  // This timeout is used when attempting to establish a connection in gRPC. If a connection attempt
  // does not succeed in CONNECTIVITY_ATTEMPT_TIMEOUT_MS, we restart the channel and try
  // reconnecting again, rather than waiting up to 2+ minutes for gRPC to timeout.
  // More details about usage can be found in GrpcCallProvider.onConnectivityStateChanged().
  private static final int CONNECTIVITY_ATTEMPT_TIMEOUT_MS = 15 * 1000;

  // This is used to increase the max inbound message size from the 4MB default to 17MB,
  // in order to support 16MB docs + overhead.
  // https://grpc.github.io/grpc-java/javadoc/io/grpc/okhttp/OkHttpServerBuilder.html#maxInboundMessageSize(int)
  private static final int MAX_INBOUND_MESSAGE_SIZE = 17 * 1024 * 1024;
  private DelayedTask connectivityAttemptTimer;

  private final Context context;
  private final DatabaseInfo databaseInfo;
  private final CallCredentials firestoreHeaders;

  GrpcCallProvider(
      AsyncQueue asyncQueue,
      Context context,
      DatabaseInfo databaseInfo,
      CallCredentials firestoreHeaders) {
    this.asyncQueue = asyncQueue;
    this.context = context;
    this.databaseInfo = databaseInfo;
    this.firestoreHeaders = firestoreHeaders;

    initChannelTask();
  }

  /** Sets up the SSL provider and configures the gRPC channel. */
  private ManagedChannel initChannel(Context context, DatabaseInfo databaseInfo) {
    try {
      // We need to upgrade the Security Provider before any network channels are initialized.
      // `OkHttp` maintains a list of supported providers that is initialized when the JVM first
      // resolves the static dependencies of ManagedChannel.
      ProviderInstaller.installIfNeeded(context);
    } catch (GooglePlayServicesNotAvailableException /* Thrown by ProviderInstaller */
        | GooglePlayServicesRepairableException /* Thrown by ProviderInstaller */
        | IllegalStateException e /* Thrown by Robolectric */) {
      // Mark the SSL initialization as done, even though we may be using outdated SSL
      // ciphers. gRPC-Java recommends obtaining updated ciphers from GMSCore, but we allow
      // the device to fall back to other SSL ciphers if GMSCore is not available.
      Logger.warn(LOG_TAG, "Failed to update ssl context: %s", e);
    }

    ManagedChannelBuilder<?> channelBuilder;
    if (overrideChannelBuilderSupplier != null) {
      channelBuilder = overrideChannelBuilderSupplier.get();

      if (channelBuilder instanceof OkHttpChannelBuilder) {
        ((OkHttpChannelBuilder) channelBuilder)
            .flowControlWindow(databaseInfo.getGrpcFlowControlWindow());
      }
    } else {
      OkHttpChannelBuilder okHttpBuilder = OkHttpChannelBuilder.forTarget(databaseInfo.getHost());
      okHttpBuilder.flowControlWindow(databaseInfo.getGrpcFlowControlWindow());

      if (!databaseInfo.isSslEnabled()) {
        // Note that the boolean flag does *NOT* switch the wire format from Protobuf to Plaintext.
        // It merely turns off SSL encryption.
        okHttpBuilder.usePlaintext();
      }

      channelBuilder = okHttpBuilder;
    }

    // Ensure gRPC recovers from a dead connection. (Not typically necessary, as the OS will
    // usually notify gRPC when a connection dies. But not always. This acts as a failsafe.)
    // Googlers see go/firestore-android-sdk-keepalive for details.
    channelBuilder.keepAliveTime(30, TimeUnit.SECONDS);

    // Increase the maximum inbound message size from 4MB to 17MB, to support 16MB docs.
    channelBuilder.maxInboundMessageSize(MAX_INBOUND_MESSAGE_SIZE);

    // Wrap the ManagedChannelBuilder in an AndroidChannelBuilder. This allows the channel to
    // respond more gracefully to network change events (such as switching from cell to wifi).
    AndroidChannelBuilder androidChannelBuilder =
        AndroidChannelBuilder.usingBuilder(channelBuilder).context(context);

    return androidChannelBuilder.build();
  }

  /** Creates a new ClientCall. */
  public <ReqT, RespT> Task<ClientCall<ReqT, RespT>> createClientCall(
      MethodDescriptor<ReqT, RespT> methodDescriptor) {
    return channelTask.continueWithTask(
        asyncQueue.getExecutor(),
        task -> Tasks.forResult(task.getResult().newCall(methodDescriptor, callOptions)));
  }

  /**
   * Transitions the underlying gRPC channel to IDLE if it is in TRANSIENT_FAILURE so the next RPC
   * reconnects immediately instead of waiting out gRPC's backoff timer.
   */
  void enterIdleIfTransientFailure() {
    asyncQueue.verifyIsCurrentThread();
    // Skip while channel initialization is still pending or failed to avoid blocking or throwing.
    if (!channelTask.isSuccessful()) {
      return;
    }

    ManagedChannel channel = channelTask.getResult();
    if (channel != null
        && channel.getState(/* requestConnection= */ false)
            == ConnectivityState.TRANSIENT_FAILURE) {
      Logger.debug(
          LOG_TAG,
          "gRPC channel is in TRANSIENT_FAILURE; entering IDLE to reset connection backoff.");
      channel.enterIdle();
    }
  }

  /** Shuts down the gRPC channel and the internal worker queue. */
  public void shutdown() {
    // Handling shutdown synchronously to avoid re-enqueuing on the AsyncQueue after shutdown has
    // started.
    ManagedChannel channel;
    try {
      channel = Tasks.await(channelTask);
    } catch (ExecutionException e) {
      Logger.warn(
          FirestoreChannel.class.getSimpleName(),
          "Channel is not initialized, shutdown will just do nothing. Channel initializing run into exception: %s",
          e);
      return;
    } catch (InterruptedException e) {
      Logger.warn(
          FirestoreChannel.class.getSimpleName(),
          "Interrupted while retrieving the gRPC Managed Channel");
      // Preserve interrupt status
      Thread.currentThread().interrupt();
      return;
    }

    channel.shutdown();
    try {
      // TODO(rsgowman): Investigate occasional hangs in channel.shutdown().
      //
      // While running the integration tests, channel.shutdown() will occasionally timeout.
      // (Typically on ~4-5 different tests, differing from one run to the next.) We should
      // figure this out. But in the meantime, just use an exceptionally short timeout here
      // and skip straight to shutdownNow() which works every time. (We don't support shutting
      // down Firestore, so this should only be triggered from the test suite.)
      if (!channel.awaitTermination(1, TimeUnit.SECONDS)) {
        Logger.debug(
            FirestoreChannel.class.getSimpleName(),
            "Unable to gracefully shutdown the gRPC ManagedChannel. Will attempt an immediate shutdown.");
        channel.shutdownNow();

        // gRPC docs claim "Although forceful, the shutdown process is still not
        // instantaneous; isTerminated() will likely return false immediately after this
        // method returns." Therefore, we still need to awaitTermination() again.
        if (!channel.awaitTermination(60, TimeUnit.SECONDS)) {
          // Something bad has happened. We could assert, but this is just resource cleanup
          // for a resource that is likely only released at the end of the execution. So
          // instead, we'll just log the error.
          Logger.warn(
              FirestoreChannel.class.getSimpleName(),
              "Unable to forcefully shutdown the gRPC ManagedChannel.");
        }
      }
    } catch (InterruptedException e) {
      // (Re-)Cancel if current thread also interrupted
      channel.shutdownNow();

      // Similar to above, something bad happened, but it's not worth asserting. Just log it.
      Logger.warn(
          FirestoreChannel.class.getSimpleName(),
          "Interrupted while shutting down the gRPC Managed Channel");
      // Preserve interrupt status
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Monitors the connectivity state of the gRPC channel and resets the channel when gRPC fails to
   * connect.
   *
   * <p>We currently cannot configure timeouts in connection attempts for gRPC
   * (https://github.com/grpc/grpc-java/issues/1943), and until they support doing so, the gRPC
   * connection can stay open for up to 2+ minutes before notifying us that it has shut down.
   *
   * <p>We start a timer when the channel enters ConnectivityState.CONNECTING. If the timer elapses,
   * we reset the channel by shutting it down and reinitializing the channelTask. Changes to the
   * connectivity state will clear the timer and start a new one-time listener for the next
   * ConnectivityState change.
   *
   * @param channel The channel to monitor the connectivity state of.
   */
  private void onConnectivityStateChange(ManagedChannel channel) {
    ConnectivityState newState = channel.getState(true);
    Logger.debug(LOG_TAG, "Current gRPC connectivity state: " + newState);
    // Clear the timer, so we don't end up with multiple connectivityAttemptTimers.
    clearConnectivityAttemptTimer();

    if (newState == ConnectivityState.CONNECTING) {
      Logger.debug(LOG_TAG, "Setting the connectivityAttemptTimer");
      connectivityAttemptTimer =
          asyncQueue.enqueueAfterDelay(
              TimerId.CONNECTIVITY_ATTEMPT_TIMER,
              CONNECTIVITY_ATTEMPT_TIMEOUT_MS,
              () -> {
                Logger.debug(LOG_TAG, "connectivityAttemptTimer elapsed. Resetting the channel.");
                clearConnectivityAttemptTimer();
                resetChannel(channel);
              });
    }
    // Re-listen for next state change.
    channel.notifyWhenStateChanged(
        newState, () -> asyncQueue.enqueueAndForget(() -> onConnectivityStateChange(channel)));
  }

  private void resetChannel(ManagedChannel channel) {
    asyncQueue.enqueueAndForget(
        () -> {
          channel.shutdownNow();
          initChannelTask();
        });
  }

  private void initChannelTask() {
    // We execute network initialization on a separate thread to not block operations that depend on
    // the AsyncQueue.
    this.channelTask =
        Tasks.call(
            Executors.BACKGROUND_EXECUTOR,
            () -> {
              ManagedChannel channel = initChannel(context, databaseInfo);
              asyncQueue.enqueueAndForget(() -> onConnectivityStateChange(channel));
              // Ensure all callbacks and internal delayed call drains are issued on the worker
              // queue. Intercept 'call was cancelled' IllegalStateException from gRPC's internal
              // DelayedClientCall.drainPendingCalls() to prevent crashing the AsyncQueue.
              // See: https://github.com/firebase/firebase-android-sdk/issues/8601.
              Executor guardedGrpcExecutor =
                  command ->
                      asyncQueue
                          .getExecutor()
                          .execute(
                              () -> {
                                try {
                                  command.run();
                                } catch (IllegalStateException e) {
                                  String message = e.getMessage();
                                  if (message != null && message.contains("call was cancelled")) {
                                    Logger.debug(
                                        LOG_TAG,
                                        "Suppressed gRPC 'call was cancelled' exception: %s",
                                        e);
                                  } else {
                                    throw e;
                                  }
                                }
                              });

              FirestoreGrpc.FirestoreStub firestoreStub =
                  FirestoreGrpc.newStub(channel)
                      .withCallCredentials(firestoreHeaders)
                      .withExecutor(guardedGrpcExecutor);
              callOptions = firestoreStub.getCallOptions();
              Logger.debug(LOG_TAG, "Channel successfully reset.");
              return channel;
            });
  }

  private void clearConnectivityAttemptTimer() {
    if (connectivityAttemptTimer != null) {
      Logger.debug(LOG_TAG, "Clearing the connectivityAttemptTimer");
      connectivityAttemptTimer.cancel();
      connectivityAttemptTimer = null;
    }
  }
}
