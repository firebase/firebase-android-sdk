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

import android.app.Application;
import androidx.annotation.Nullable;
import com.google.firebase.inappmessaging.internal.ProtoStorageClient;
import com.google.protobuf.AbstractMessageLite;
import com.google.protobuf.Parser;
import io.reactivex.Completable;
import io.reactivex.Maybe;
import java.util.concurrent.Callable;

/**
 * A {@link ProtoStorageClient} that delegates to real disk storage by default and lets tests inject
 * read or write faults on subscription.
 */
final class FaultInjectingProtoStorageClient extends ProtoStorageClient {
  @Nullable private volatile Callable<? extends Throwable> readFault;
  @Nullable private volatile Callable<? extends Throwable> writeFault;

  FaultInjectingProtoStorageClient(Application application, String fileName) {
    super(application, fileName);
  }

  void setReadFault(@Nullable Callable<? extends Throwable> readFault) {
    this.readFault = readFault;
  }

  void setWriteFault(@Nullable Callable<? extends Throwable> writeFault) {
    this.writeFault = writeFault;
  }

  @Override
  public Completable write(AbstractMessageLite messageLite) {
    return Completable.defer(
        () -> {
          Callable<? extends Throwable> fault = writeFault;
          return fault != null ? Completable.error(fault) : super.write(messageLite);
        });
  }

  @Override
  public <T extends AbstractMessageLite> Maybe<T> read(Parser<T> parser) {
    return Maybe.defer(
        () -> {
          Callable<? extends Throwable> fault = readFault;
          return fault != null ? Maybe.error(fault) : super.read(parser);
        });
  }
}
