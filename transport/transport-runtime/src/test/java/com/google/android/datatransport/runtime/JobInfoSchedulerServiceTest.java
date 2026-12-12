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

package com.google.android.datatransport.runtime;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.job.JobParameters;
import android.os.PersistableBundle;
import com.google.android.datatransport.Priority;
import com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService;
import com.google.android.datatransport.runtime.scheduling.jobscheduling.Uploader;
import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowJobService;

@Config(sdk = Config.OLDEST_SDK)
@RunWith(RobolectricTestRunner.class)
public class JobInfoSchedulerServiceTest {
  private final TransportRuntimeComponent component = mock(TransportRuntimeComponent.class);
  private final TransportRuntime runtime = mock(TransportRuntime.class);
  private final Uploader uploader = mock(Uploader.class);
  private final JobInfoSchedulerService service =
      Robolectric.buildService(JobInfoSchedulerService.class).create().get();
  private final JobParameters parameters = mock(JobParameters.class);

  @Test
  public void onStartJob_completionFinishesJobWithoutRescheduling() throws Throwable {
    Runnable completion = startJob();
    ShadowJobService shadow = Shadow.extract(service);

    assertThat(shadow.getIsJobFinished()).isFalse();
    completion.run();

    assertThat(shadow.getIsJobFinished()).isTrue();
    assertThat(shadow.getIsRescheduleNeeded()).isFalse();
  }

  @Test
  public void onStartJob_pendingCompletionDoesNotCaptureServiceStrongly() throws Throwable {
    Runnable completion = startJob();

    for (Field field : completion.getClass().getDeclaredFields()) {
      if (!Modifier.isStatic(field.getModifiers())) {
        field.setAccessible(true);
        assertThat(field.get(completion)).isNotSameInstanceAs(service);
      }
    }
  }

  @Test
  public void onStartJob_completionAfterServiceCollectionDoesNotFinishJob() throws Throwable {
    Runnable completion = startJob();
    ShadowJobService shadow = Shadow.extract(service);
    int releasedReferences = 0;
    // Clear captured references explicitly so this regression does not depend on GC timing.
    for (Field field : completion.getClass().getDeclaredFields()) {
      if (!Modifier.isStatic(field.getModifiers())) {
        field.setAccessible(true);
        Object captured = field.get(completion);
        if (captured instanceof Reference && ((Reference<?>) captured).get() == service) {
          ((Reference<?>) captured).clear();
          releasedReferences++;
        }
      }
    }
    assertThat(releasedReferences).isGreaterThan(0);

    completion.run();

    assertThat(shadow.getIsJobFinished()).isFalse();
  }

  @Test
  public void onStopJob_requestsRescheduling() {
    assertThat(service.onStopJob(parameters)).isTrue();
  }

  private Runnable startJob() throws Throwable {
    PersistableBundle extras = new PersistableBundle();
    extras.putString("backendName", "backend");
    extras.putInt("priority", 0);
    extras.putInt("attemptNumber", 3);
    when(parameters.getExtras()).thenReturn(extras);
    when(component.getTransportRuntime()).thenReturn(runtime);
    when(runtime.getUploader()).thenReturn(uploader);
    TransportRuntime.withInstance(
        component,
        () -> {
          assertThat(service.onStartJob(parameters)).isTrue();
          return null;
        });
    ArgumentCaptor<TransportContext> context = ArgumentCaptor.forClass(TransportContext.class);
    ArgumentCaptor<Runnable> completion = ArgumentCaptor.forClass(Runnable.class);
    verify(uploader).upload(context.capture(), eq(3), completion.capture());
    assertThat(context.getValue().getBackendName()).isEqualTo("backend");
    assertThat(context.getValue().getPriority()).isEqualTo(Priority.DEFAULT);
    return completion.getValue();
  }
}
