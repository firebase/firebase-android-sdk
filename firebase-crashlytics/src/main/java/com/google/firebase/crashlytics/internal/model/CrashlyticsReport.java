// Copyright 2020 Google LLC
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

package com.google.firebase.crashlytics.internal.model;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.auto.value.AutoValue;
import com.google.firebase.crashlytics.internal.model.CrashlyticsReport.Session.Event;
import com.google.firebase.crashlytics.internal.model.CrashlyticsReport.Session.Event.Application.Execution.Thread.Frame;
import com.google.firebase.encoders.annotations.Encodable;
import com.google.firebase.encoders.annotations.Encodable.Field;
import com.google.firebase.encoders.annotations.Encodable.Ignore;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.nio.charset.Charset;
import java.util.List;

/**
 * This class represents the data captured by and reported to Crashlytics.
 *
 * <p>It is an immutable value class implemented by AutoValue.
 *
 * @see <a
 *     href="https://github.com/google/auto/tree/master/value">https://github.com/google/auto/tree/master/value</a>
 */
@Encodable
@AutoValue
public abstract class CrashlyticsReport {

  @IntDef({
    Architecture.ARMV6,
    Architecture.ARMV7,
    Architecture.ARM64,
    Architecture.X86_32,
    Architecture.X86_64,
    Architecture.UNKNOWN
  })
  @Retention(RetentionPolicy.SOURCE)
  public @interface Architecture {
    int ARMV6 = 5;
    int ARMV7 = 6;
    int ARM64 = 9;
    int X86_32 = 0;
    int X86_64 = 1;
    int UNKNOWN = 7;
  }

  public enum Type {
    INCOMPLETE,
    JAVA,
    NATIVE
  }

  private static final Charset UTF_8 = Charset.forName("UTF-8");

  @NonNull
  public static Builder builder() {
    return new AutoValue_CrashlyticsReport.Builder();
  }

  @Ignore
  public Type getType() {
    if (getSession() != null) {
      return Type.JAVA;
    } else if (getNdkPayload() != null) {
      return Type.NATIVE;
    }
    return Type.INCOMPLETE;
  }

  @NonNull
  public abstract String getSdkVersion();

  @NonNull
  public abstract String getGmpAppId();

  public abstract int getPlatform();

  @NonNull
  public abstract String getInstallationUuid();

  @Nullable
  public abstract String getFirebaseInstallationId();

  @Nullable
  public abstract String getFirebaseAuthenticationToken();

  @Nullable
  public abstract String getAppQualitySessionId();

  @NonNull
  public abstract String getBuildVersion();

  @NonNull
  public abstract String getDisplayVersion();

  @Nullable
  public abstract Session getSession();

  @Nullable
  public abstract FilesPayload getNdkPayload();

  @Nullable
  public abstract ApplicationExitInfo getAppExitInfo();

  @NonNull
  protected abstract Builder toBuilder();

  /**
   * Augment an existing {@link CrashlyticsReport} with a given list of events.
   *
   * @return a new {@link CrashlyticsReport} with its events list set to the given list of events.
   */
  @NonNull
  public CrashlyticsReport withEvents(@NonNull List<Event> events) {
    if (getSession() == null) {
      throw new IllegalStateException("Reports without sessions cannot have events added to them.");
    }

    return toBuilder().setSession(getSession().withEvents(events)).build();
  }

  /**
   * Augment an existing {@link CrashlyticsReport} with a given organization ID.
   *
   * @return a new {@link CrashlyticsReport} with its Session.Application.Organization object
   *     containing the given organization ID.
   */
  @NonNull
  public CrashlyticsReport withOrganizationId(@NonNull String organizationId) {
    CrashlyticsReport.Builder builder = toBuilder();

    FilesPayload ndkPayload = getNdkPayload();
    if (ndkPayload != null) {
      builder.setNdkPayload(ndkPayload.toBuilder().setOrgId(organizationId).build());
    }

    Session session = getSession();
    if (session != null) {
      builder.setSession(session.withOrganizationId(organizationId));
    }

    return builder.build();
  }

  /**
   * Augment an existing {@link CrashlyticsReport} with an NdkPayload
   *
   * @return a new {@link CrashlyticsReport} with Ndk data inside of it.
   */
  @NonNull
  public CrashlyticsReport withNdkPayload(@NonNull FilesPayload filesPayload) {
    return toBuilder().setSession(null).setNdkPayload(filesPayload).build();
  }

  @NonNull
  public CrashlyticsReport withApplicationExitInfo(ApplicationExitInfo appExitInfo) {
    return appExitInfo == null ? this : toBuilder().setAppExitInfo(appExitInfo).build();
  }

  /**
   * Replace the user identifier of the session of an existing {@link CrashlyticsReport}.
   *
   * @return a new {@link CrashlyticsReport} with the session's user identifier set to the given
   *     value, or this report if it has no session.
   */
  @NonNull
  public CrashlyticsReport withSessionUserId(@NonNull String userId) {
    final Session session = getSession();
    if (session == null) {
      return this;
    }
    final Session.User user = Session.User.builder().setIdentifier(userId).build();
    return toBuilder().setSession(session.toBuilder().setUser(user).build()).build();
  }

  /**
   * Augment an existing {@link CrashlyticsReport} with fields set at session end.
   *
   * @param endedAt Session end time, by device clock, in posix seconds since epoch, UTC
   * @param isCrashed whether the session ended unexpectedly
   * @param userId the currently set user ID, if any, or null
   * @return a new {@link CrashlyticsReport} with appropriate fields set
   */
  @NonNull
  public CrashlyticsReport withSessionEndFields(
      long endedAt, boolean isCrashed, @Nullable String userId) {
    final Builder builder = toBuilder();
    if (getSession() != null) {
      builder.setSession(getSession().withSessionEndFields(endedAt, isCrashed, userId));
    }
    return builder.build();
  }

  /** Augment an existing {@link CrashlyticsReport} with the given app quality session id. */
  @NonNull
  public CrashlyticsReport withAppQualitySessionId(@Nullable String appQualitySessionId) {
    // For native crashes and ANRs, the SDK does not construct the Session value holder for
    // technical reasons. As such, the AQS session id needs to be set at the Report level. For
    // non-native crashes and non-ANRs, we can set the AQS session id at the Session level.
    Builder builder = toBuilder().setAppQualitySessionId(appQualitySessionId);
    if (getSession() != null) {
      builder.setSession(getSession().withAppQualitySessionId(appQualitySessionId));
    }
    return builder.build();
  }

  /** Update an existing {@link CrashlyticsReport} with the given firebaseInstallationId. */
  @NonNull
  public CrashlyticsReport withFirebaseInstallationId(@Nullable String firebaseInstallationId) {
    return toBuilder().setFirebaseInstallationId(firebaseInstallationId).build();
  }

  /** Update an existing {@link CrashlyticsReport} with the given firebaseAuthenticationToken. */
  @NonNull
  public CrashlyticsReport withFirebaseAuthenticationToken(
      @Nullable String firebaseAuthenticationToken) {
    return toBuilder().setFirebaseAuthenticationToken(firebaseAuthenticationToken).build();
  }

  @AutoValue
  public abstract static class FilesPayload {

    @NonNull
    public static Builder builder() {
      return new AutoValue_CrashlyticsReport_FilesPayload.Builder();
    }

    @NonNull
    public abstract List<File> getFiles();

    @Nullable
    public abstract String getOrgId();

    abstract Builder toBuilder();

    @AutoValue
    public abstract static class File {

      @NonNull
      public static Builder builder() {
        return new AutoValue_CrashlyticsReport_FilesPayload_File.Builder();
      }

      @NonNull
      public abstract String getFilename();

      @NonNull
      public abstract byte[] getContents();

      /** Builder for {@link File}. */
      @AutoValue.Builder
      public abstract static class Builder {

        public abstract Builder setFilename(String value);

        public abstract Builder setContents(byte[] value);

        public abstract File build();
      }
    }

    /** Builder for {@link FilesPayload}. */
    @AutoValue.Builder
    public abstract static class Builder {

      public abstract Builder setFiles(List<File> value);

      public abstract Builder setOrgId(String value);

      public abstract FilesPayload build();
    }
  }

  @AutoValue
  public abstract static class CustomAttribute {

    @NonNull
    public static Builder builder() {
      return new AutoValue_CrashlyticsReport_CustomAttribute.Builder();
    }

    @NonNull
    public abstract String getKey();

    @NonNull
    public abstract String getValue();

    /** Builder for {@link CustomAttribute}. */
    @AutoValue.Builder
    public abstract static class Builder {

      @NonNull
      public abstract Builder setKey(@NonNull String value);

      @NonNull
      public abstract Builder setValue(@NonNull String value);

      @NonNull
      public abstract CustomAttribute build();
    }
  }

  @AutoValue
  public abstract static class Session {

    @NonNull
    public static Builder builder() {
      return new AutoValue_CrashlyticsReport_Session.Builder().setCrashed(false);
    }

    @NonNull
    public abstract String getGenerator();

    @Ignore
    @NonNull
    public abstract String getIdentifier();

    @Field(name = "identifier")
    @NonNull
    public byte[] getIdentifierUtf8Bytes() {
      return getIdentifier().getBytes(UTF_8);
    }

    /** The last FirebaseSessions Session ID associated with the crash. */
    @Nullable
    public abstract String getAppQualitySessionId();

    public abstract long getStartedAt();

    @Nullable
    public abstract Long getEndedAt();

    public abstract boolean isCrashed();

    @NonNull
    public abstract Application getApp();

    @Nullable
    public abstract User getUser();

    @Nullable
    public abstract OperatingSystem getOs();

    @Nullable
    public abstract Device getDevice();

    @Nullable
    public abstract List<Event> getEvents();

    public abstract int getGeneratorType();

    @NonNull
    public abstract Builder toBuilder();

    @NonNull
    Session withEvents(@NonNull List<Event> events) {
      return toBuilder().setEvents(events).build();
    }

    @NonNull
    Session withOrganizationId(@NonNull String organizationId) {
      final Application app = getApp().withOrganizationId(organizationId);
      return toBuilder().setApp(app).build();
    }

    @NonNull
    Session withSessionEndFields(long timestamp, boolean isCrashed, @Nullable String userId) {
      final Builder builder = toBuilder();
      builder.setEndedAt(timestamp);
      builder.setCrashed(isCrashed);
      if (userId != null) {
        builder.setUser(User.builder().setIdentifier(userId).build());
      }
      return builder.build();
    }

    @NonNull
    Session withAppQualitySessionId(@Nullable String appQualitySessionId) {
      return toBuilder().setAppQualitySessionId(appQualitySessionId).build();
    }

    /** Builder for {@link Session}. */
    @AutoValue.Builder
    public abstract static class Builder {

      @NonNull
      public abstract Builder setGenerator(@NonNull String generator);

      @NonNull
      public abstract Builder setIdentifier(@NonNull String identifier);

      @NonNull
      public Builder setIdentifierFromUtf8Bytes(@NonNull byte[] utf8Bytes) {
        return setIdentifier(new String(utf8Bytes, UTF_8));
      }

      @NonNull
      public abstract Builder setAppQualitySessionId(@Nullable String appQualitySessionId);

      @NonNull
      public abstract Builder setStartedAt(long startedAt);

      @NonNull
      public abstract Builder setEndedAt(@NonNull Long endedAt);

      @NonNull
      public abstract Builder setCrashed(boolean crashed);

      @NonNull
      public abstract Builder setUser(@NonNull User value);

      @NonNull
      public abstract Builder setApp(@NonNull Application application);

      @NonNull
      public abstract Builder setOs(@NonNull OperatingSystem value);

      @NonNull
      public abstract Builder setDevice(@NonNull Device value);

      @NonNull
      public abstract Builder setEvents(@NonNull List<Event> value);

      @NonNull
      public abstract Builder setGeneratorType(int generatorType);

      @NonNull
      public abstract Session build();
    }

    @AutoValue
    public abstract static class User {

      @NonNull
      public static Builder builder() {
        return new AutoValue_CrashlyticsReport_Session_User.Builder();
      }

      @NonNull
      public abstract String getIdentifier();

      /** Builder for {@link User}. */
      @AutoValue.Builder
      public abstract static class Builder {

        @NonNull
        public abstract Builder setIdentifier(@NonNull String value);

        @NonNull
        public abstract User build();
      }
    }

    @AutoValue
    public abstract static class Application {

      @NonNull
      public static Builder builder() {
        return new AutoValue_CrashlyticsReport_Session_Application.Builder();
      }

      @NonNull
      public abstract String getIdentifier();

      @NonNull
      public abstract String getVersion();

      @Nullable
      public abstract String getDisplayVersion();

      @Nullable
      public abstract Organization getOrganization();

      @Nullable
      public abstract String getInstallationUuid();

      @Nullable
      public abstract String getDevelopmentPlatform();

      @Nullable
      public abstract String getDevelopmentPlatformVersion();

      @NonNull
      protected abstract Builder toBuilder();

      @NonNull
      Application withOrganizationId(@NonNull String organizationId) {
        final Organization organization = getOrganization();
        final Organization.Builder builder =
            (organization != null) ? organization.toBuilder() : Organization.builder();
        return toBuilder().setOrganization(builder.setClsId(organizationId).build()).build();
      }

      /** Builder for {@link Application}. */
      @AutoValue.Builder
      public abstract static class Builder {

        @NonNull
        public abstract Builder setIdentifier(@NonNull String identifier);

        @NonNull
        public abstract Builder setVersion(@NonNull String version);

        @NonNull
        public abstract Builder setDisplayVersion(@NonNull String displayVersion);

        @NonNull
        public abstract Builder setOrganization(@NonNull Organization value);

        @NonNull
        public abstract Builder setInstallationUuid(@NonNull String installationUuid);

        @NonNull
        public abstract Builder setDevelopmentPlatform(@Nullable String developmentPlatform);

        @NonNull
        public abstract Builder setDevelopmentPlatformVersion(
            @Nullable String developmentPlatformVersion);

        @NonNull
        public abstract Application build();
      }

      @AutoValue
      public abstract static class Organization {

        @NonNull
        public static Builder builder() {
          return new AutoValue_CrashlyticsReport_Session_Application_Organization.Builder();
        }

        @NonNull
        public abstract String getClsId();

        @NonNull
        protected abstract Builder toBuilder();

        /** Builder for {@link Organization}. */
        @AutoValue.Builder
        public abstract static class Builder {

          @NonNull
          public abstract Builder setClsId(@NonNull String value);

          @NonNull
          public abstract Organization build();
        }
      }
    }

    @AutoValue
    public abstract static class OperatingSystem {

      @NonNull
      public static Builder builder() {
        return new AutoValue_CrashlyticsReport_Session_OperatingSystem.Builder();
      }

      public abstract int getPlatform();

      @NonNull
      public abstract String getVersion();

      @NonNull
      public abstract String getBuildVersion();

      public abstract boolean isJailbroken();

      /** Builder for {@link OperatingSystem}. */
      @AutoValue.Builder
      public abstract static class Builder {

        @NonNull
        public abstract Builder setPlatform(int value);

        @NonNull
        public abstract Builder setVersion(@NonNull String value);

        @NonNull
        public abstract Builder setBuildVersion(@NonNull String value);

        @NonNull
        public abstract Builder setJailbroken(boolean value);

        @NonNull
        public abstract OperatingSystem build();
      }
    }

    @AutoValue
    public abstract static class Device {

      @NonNull
      public static Builder builder() {
        return new AutoValue_CrashlyticsReport_Session_Device.Builder();
      }

      @Architecture
      @NonNull
      public abstract int getArch();

      @NonNull
      public abstract String getModel();

      public abstract int getCores();

      public abstract long getRam();

      public abstract long getDiskSpace();

      public abstract boolean isSimulator();

      public abstract int getState(); // TODO Use DeviceState enum here for Bitmasking

      @NonNull
      public abstract String getManufacturer();

      @NonNull
      public abstract String getModelClass();

      /** Builder for {@link Device}. */
      @AutoValue.Builder
      public abstract static class Builder {

        @NonNull
        public abstract Builder setArch(@Architecture int value);

        @NonNull
        public abstract Builder setModel(@NonNull String value);

        @NonNull
        public abstract Builder setCores(int value);

        @NonNull
        public abstract Builder setRam(long value);

        @NonNull
        public abstract Builder setDiskSpace(long value);

        @NonNull
        public abstract Builder setSimulator(boolean value);

        @NonNull
        public abstract Builder setState(int value);

        @NonNull
        public abstract Builder setManufacturer(@NonNull String value);

        @NonNull
        public abstract Builder setModelClass(@NonNull String value);

        @NonNull
        public abstract Device build();
      }
    }

    @AutoValue
    public abstract static class Event {

      @NonNull
      public static Builder builder() {
        return new AutoValue_CrashlyticsReport_Session_Event.Builder();
      }

      public abstract long getTimestamp();

      @NonNull
      public abstract String getType();

      @NonNull
      public abstract Application getApp();

      @NonNull
      public abstract Device getDevice();

      @Nullable
      public abstract Log getLog();

      @Nullable
      public abstract RolloutsState getRollouts();

      @NonNull
      public abstract Builder toBuilder();

      @AutoValue
      public abstract static class Application {

        @NonNull
        public static Builder builder() {
          return new AutoValue_CrashlyticsReport_Session_Event_Application.Builder();
        }

        @NonNull
        public abstract Execution getExecution();

        @Nullable
        public abstract List<CustomAttribute> getCustomAttributes();

        @Nullable
        public abstract List<CustomAttribute> getInternalKeys();

        @Nullable
        public abstract Boolean getBackground();

        @Nullable
        public abstract ProcessDetails getCurrentProcessDetails();

        @Nullable
        public abstract List<ProcessDetails> getAppProcessDetails();

        public abstract int getUiOrientation();

        @NonNull
        public abstract Builder toBuilder();

        @AutoValue
        public abstract static class Execution {

          @NonNull
          public static Builder builder() {
            return new AutoValue_CrashlyticsReport_Session_Event_Application_Execution.Builder();
          }

          @Nullable
          public abstract List<Thread> getThreads();

          @Nullable
          public abstract Exception getException();

          @Nullable
          public abstract ApplicationExitInfo getAppExitInfo();

          @Nullable
          public abstract ProfilingManagerInfo getProfilingManagerInfo();

          @NonNull
          public abstract Signal getSignal();

          @NonNull
          public abstract List<BinaryImage> getBinaries();

          @NonNull
          public abstract Builder toBuilder();

          @AutoValue
          public abstract static class Thread {

            @NonNull
            public static Builder builder() {
              return new AutoValue_CrashlyticsReport_Session_Event_Application_Execution_Thread
                  .Builder();
            }

            @NonNull
            public abstract String getName();

            public abstract int getImportance();

            @NonNull
            public abstract List<Frame> getFrames();

            @AutoValue
            public abstract static class Frame {

              @NonNull
              public static Builder builder() {
                return new AutoValue_CrashlyticsReport_Session_Event_Application_Execution_Thread_Frame
                    .Builder();
              }

              public abstract long getPc();

              @NonNull
              public abstract String getSymbol();

              @Nullable
              public abstract String getFile();

              public abstract long getOffset();

              public abstract int getImportance();

              /** Builder for {@link Frame}. */
              @AutoValue.Builder
              public abstract static class Builder {

                @NonNull
                public abstract Builder setPc(long value);

                @NonNull
                public abstract Builder setSymbol(@NonNull String value);

                @NonNull
                public abstract Builder setFile(@NonNull String value);

                @NonNull
                public abstract Builder setOffset(long value);

                @NonNull
                public abstract Builder setImportance(int value);

                @NonNull
                public abstract Frame build();
              }
            }

            /** Builder for {@link Thread}. */
            @AutoValue.Builder
            public abstract static class Builder {

              @NonNull
              public abstract Builder setName(@NonNull String value);

              @NonNull
              public abstract Builder setImportance(int value);

              @NonNull
              public abstract Builder setFrames(@NonNull List<Frame> value);

              @NonNull
              public abstract Thread build();
            }
          }

          @AutoValue
          public abstract static class Exception {

            @NonNull
            public static Builder builder() {
              return new AutoValue_CrashlyticsReport_Session_Event_Application_Execution_Exception
                  .Builder();
            }

            @NonNull
            public abstract String getType();

            @Nullable
            public abstract String getReason();

            @NonNull
            public abstract List<Frame> getFrames();

            @Nullable
            public abstract Exception getCausedBy();

            public abstract int getOverflowCount();

            /** Builder for {@link Exception}. */
            @AutoValue.Builder
            public abstract static class Builder {

              @NonNull
              public abstract Builder setType(@NonNull String value);

              @NonNull
              public abstract Builder setReason(@NonNull String value);

              @NonNull
              public abstract Builder setFrames(@NonNull List<Frame> value);

              @NonNull
              public abstract Builder setCausedBy(@NonNull Exception value);

              @NonNull
              public abstract Builder setOverflowCount(int value);

              @NonNull
              public abstract Exception build();
            }
          }

          @AutoValue
          public abstract static class Signal {

            @NonNull
            public static Builder builder() {
              return new AutoValue_CrashlyticsReport_Session_Event_Application_Execution_Signal
                  .Builder();
            }

            @NonNull
            public abstract String getName();

            @NonNull
            public abstract String getCode();

            @NonNull
            public abstract long getAddress();

            /** Builder for {@link Signal}. */
            @AutoValue.Builder
            public abstract static class Builder {

              @NonNull
              public abstract Builder setName(@NonNull String value);

              @NonNull
              public abstract Builder setCode(@NonNull String value);

              @NonNull
              public abstract Builder setAddress(long value);

              @NonNull
              public abstract Signal build();
            }
          }

          @AutoValue
          public abstract static class BinaryImage {

            @NonNull
            public static Builder builder() {
              return new AutoValue_CrashlyticsReport_Session_Event_Application_Execution_BinaryImage
                  .Builder();
            }

            @NonNull
            public abstract long getBaseAddress();

            public abstract long getSize();

            @NonNull
            public abstract String getName();

            @Ignore
            @Nullable
            public abstract String getUuid();

            @Field(name = "uuid")
            @Nullable
            public byte[] getUuidUtf8Bytes() {
              final String uuid = getUuid();
              return (uuid != null) ? uuid.getBytes(UTF_8) : null;
            }

            /** Builder for {@link BinaryImage}. */
            @AutoValue.Builder
            public abstract static class Builder {

              @NonNull
              public abstract Builder setBaseAddress(long value);

              @NonNull
              public abstract Builder setSize(long value);

              @NonNull
              public abstract Builder setName(@NonNull String value);

              @NonNull
              public abstract Builder setUuid(@Nullable String value);

              @NonNull
              public Builder setUuidFromUtf8Bytes(@NonNull byte[] utf8Bytes) {
                return setUuid(new String(utf8Bytes, UTF_8));
              }

              @NonNull
              public abstract BinaryImage build();
            }
          }

          /** Builder for {@link Execution}. */
          @AutoValue.Builder
          public abstract static class Builder {

            @NonNull
            public abstract Builder setThreads(@NonNull List<Thread> value);

            @NonNull
            public abstract Builder setException(@NonNull Exception value);

            @NonNull
            public abstract Builder setAppExitInfo(@NonNull ApplicationExitInfo value);

            @NonNull
            public abstract Builder setProfilingManagerInfo(@NonNull ProfilingManagerInfo value);

            @NonNull
            public abstract Builder setSignal(@NonNull Signal value);

            @NonNull
            public abstract Builder setBinaries(@NonNull List<BinaryImage> value);

            @NonNull
            public abstract Execution build();
          }
        }

        @AutoValue
        public abstract static class ProcessDetails {
          @NonNull
          public abstract String getProcessName();

          public abstract int getPid();

          public abstract int getImportance();

          public abstract boolean isDefaultProcess();

          @NonNull
          public static Builder builder() {
            return new AutoValue_CrashlyticsReport_Session_Event_Application_ProcessDetails
                .Builder();
          }

          /** Builder for {@link ProcessDetails}. */
          @AutoValue.Builder
          public abstract static class Builder {
            @NonNull
            public abstract Builder setProcessName(@NonNull String processName);

            @NonNull
            public abstract Builder setPid(int pid);

            @NonNull
            public abstract Builder setImportance(int importance);

            @NonNull
            public abstract Builder setDefaultProcess(boolean isDefaultProcess);

            @NonNull
            public abstract ProcessDetails build();
          }
        }

        /** Builder for {@link Application}. */
        @AutoValue.Builder
        public abstract static class Builder {

          @NonNull
          public abstract Builder setExecution(@NonNull Execution value);

          @NonNull
          public abstract Builder setCustomAttributes(@NonNull List<CustomAttribute> value);

          @NonNull
          public abstract Builder setInternalKeys(@NonNull List<CustomAttribute> value);

          @NonNull
          public abstract Builder setBackground(@Nullable Boolean value);

          @NonNull
          public abstract Builder setCurrentProcessDetails(@Nullable ProcessDetails processDetails);

          @NonNull
          public abstract Builder setAppProcessDetails(
              @Nullable List<ProcessDetails> appProcessDetails);

          @NonNull
          public abstract Builder setUiOrientation(int value);

          @NonNull
          public abstract Application build();
        }
      }

      @AutoValue
      public abstract static class Device {

        @NonNull
        public static Builder builder() {
          return new AutoValue_CrashlyticsReport_Session_Event_Device.Builder();
        }

        @Nullable
        public abstract Double getBatteryLevel();

        public abstract int getBatteryVelocity();

        public abstract boolean isProximityOn();

        public abstract int getOrientation();

        public abstract long getRamUsed();

        public abstract long getDiskUsed();

        /** Builder for {@link Device}. */
        @AutoValue.Builder
        public abstract static class Builder {

          @NonNull
          public abstract Builder setBatteryLevel(Double value);

          @NonNull
          public abstract Builder setBatteryVelocity(int value);

          @NonNull
          public abstract Builder setProximityOn(boolean value);

          @NonNull
          public abstract Builder setOrientation(int value);

          @NonNull
          public abstract Builder setRamUsed(long value);

          @NonNull
          public abstract Builder setDiskUsed(long value);

          @NonNull
          public abstract Device build();
        }
      }

      @AutoValue
      public abstract static class Log {

        @NonNull
        public static Builder builder() {
          return new AutoValue_CrashlyticsReport_Session_Event_Log.Builder();
        }

        @NonNull
        public abstract String getContent();

        /** Builder for {@link Log}. */
        @AutoValue.Builder
        public abstract static class Builder {

          @NonNull
          public abstract Builder setContent(@NonNull String value);

          @NonNull
          public abstract Log build();
        }
      }

      @AutoValue
      public abstract static class RolloutsState {
        @NonNull
        public static RolloutsState.Builder builder() {
          return new AutoValue_CrashlyticsReport_Session_Event_RolloutsState.Builder();
        }

        @NonNull
        @Field(name = "assignments")
        public abstract List<RolloutAssignment> getRolloutAssignments();

        @AutoValue.Builder
        public abstract static class Builder {
          @NonNull
          public abstract RolloutsState.Builder setRolloutAssignments(
              @NonNull List<RolloutAssignment> rolloutAssignments);

          @NonNull
          public abstract RolloutsState build();
        }
      }

      @AutoValue
      public abstract static class RolloutAssignment {

        @NonNull
        public static RolloutAssignment.Builder builder() {
          return new AutoValue_CrashlyticsReport_Session_Event_RolloutAssignment.Builder();
        }

        @NonNull
        public abstract RolloutVariant getRolloutVariant();

        @NonNull
        public abstract String getParameterKey();

        @NonNull
        public abstract String getParameterValue();

        @NonNull
        public abstract long getTemplateVersion();

        /** Builder for {@link RolloutAssignment}. */
        @AutoValue.Builder
        public abstract static class Builder {
          @NonNull
          public abstract RolloutAssignment.Builder setRolloutVariant(
              @NonNull RolloutVariant rolloutVariant);

          @NonNull
          public abstract RolloutAssignment.Builder setParameterKey(@NonNull String parameterKey);

          @NonNull
          public abstract RolloutAssignment.Builder setParameterValue(
              @NonNull String parameterValue);

          @NonNull
          public abstract RolloutAssignment.Builder setTemplateVersion(
              @NonNull long templateVersion);

          @NonNull
          public abstract RolloutAssignment build();
        }

        @AutoValue
        public abstract static class RolloutVariant {
          public static RolloutVariant.Builder builder() {
            return new AutoValue_CrashlyticsReport_Session_Event_RolloutAssignment_RolloutVariant
                .Builder();
          }

          @NonNull
          public abstract String getRolloutId();

          @NonNull
          public abstract String getVariantId();

          /** Builder for {@link RolloutVariant}. */
          @AutoValue.Builder
          public abstract static class Builder {
            @NonNull
            public abstract RolloutVariant.Builder setRolloutId(@NonNull String rolloutId);

            @NonNull
            public abstract RolloutVariant.Builder setVariantId(@NonNull String variantId);

            @NonNull
            public abstract RolloutVariant build();
          }
        }
      }

      /** Builder for {@link Event}. */
      @AutoValue.Builder
      public abstract static class Builder {

        @NonNull
        public abstract Builder setTimestamp(long value);

        @NonNull
        public abstract Builder setType(@NonNull String value);

        @NonNull
        public abstract Builder setApp(@NonNull Application value);

        @NonNull
        public abstract Builder setDevice(@NonNull Device value);

        @NonNull
        public abstract Builder setLog(@NonNull Log value);

        @NonNull
        public abstract Builder setRollouts(@NonNull RolloutsState rolloutsState);

        @NonNull
        public abstract Event build();
      }
    }
  }

  @AutoValue
  public abstract static class ApplicationExitInfo {

    @NonNull
    public static ApplicationExitInfo.Builder builder() {
      return new AutoValue_CrashlyticsReport_ApplicationExitInfo.Builder();
    }

    @NonNull
    public abstract int getPid();

    @NonNull
    public abstract String getProcessName();

    @NonNull
    public abstract int getReasonCode();

    @NonNull
    public abstract int getImportance();

    @NonNull
    public abstract long getPss();

    @NonNull
    public abstract long getRss();

    @NonNull
    public abstract long getTimestamp();

    @Nullable
    // Not all ApplicationExitInfos have a trace file.
    public abstract String getTraceFile();

    @Nullable
    // Not all ApplicationExitInfos have build id info
    public abstract List<BuildIdMappingForArch> getBuildIdMappingForArch();

    /** Builder for {@link ApplicationExitInfo}. */
    @AutoValue.Builder
    public abstract static class Builder {
      @NonNull
      public abstract ApplicationExitInfo.Builder setPid(@NonNull int value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setProcessName(@NonNull String value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setReasonCode(@NonNull int value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setImportance(@NonNull int value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setPss(@NonNull long value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setRss(@NonNull long value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setTimestamp(@NonNull long value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setTraceFile(@Nullable String value);

      @NonNull
      public abstract ApplicationExitInfo.Builder setBuildIdMappingForArch(
          @Nullable List<BuildIdMappingForArch> value);

      @NonNull
      public abstract ApplicationExitInfo build();
    }

    @AutoValue
    public abstract static class BuildIdMappingForArch {

      @NonNull
      public static BuildIdMappingForArch.Builder builder() {
        return new AutoValue_CrashlyticsReport_ApplicationExitInfo_BuildIdMappingForArch.Builder();
      }

      @NonNull
      public abstract String getArch();

      @NonNull
      public abstract String getLibraryName();

      @NonNull
      public abstract String getBuildId();

      @AutoValue.Builder
      public abstract static class Builder {

        @NonNull
        public abstract Builder setArch(@NonNull String value);

        @NonNull
        public abstract Builder setLibraryName(@NonNull String value);

        @NonNull
        public abstract Builder setBuildId(@NonNull String value);

        @NonNull
        public abstract BuildIdMappingForArch build();
      }
    }
  }

  @AutoValue
  public abstract static class ProfilingManagerInfo {
    @NonNull
    public static ProfilingManagerInfo.Builder builder() {
      return new AutoValue_CrashlyticsReport_ProfilingManagerInfo.Builder();
    }

    @NonNull
    public abstract ProfilingTrigger getProfilingTrigger();

    @AutoValue.Builder
    public abstract static class Builder {
      @NonNull
      public abstract Builder setProfilingTrigger(@NonNull ProfilingTrigger trigger);

      @NonNull
      public abstract ProfilingManagerInfo build();
    }

    @AutoValue
    public abstract static class ProfilingTrigger {
      @NonNull
      public static ProfilingTrigger.Builder builder() {
        return new AutoValue_CrashlyticsReport_ProfilingManagerInfo_ProfilingTrigger.Builder();
      }

      public abstract int getTrigger();

      public abstract boolean getIsHeapDumpCollectionEnabled();

      public abstract boolean getWasHeapDumpGenerated();

      @AutoValue.Builder
      public abstract static class Builder {
        public abstract ProfilingTrigger.Builder setTrigger(int value);

        @NonNull
        public abstract ProfilingTrigger.Builder setIsHeapDumpCollectionEnabled(boolean value);

        @NonNull
        public abstract ProfilingTrigger.Builder setWasHeapDumpGenerated(boolean value);

        public abstract ProfilingTrigger build();
      }
    }
  }

  @AutoValue.Builder
  public abstract static class Builder {

    @NonNull
    public abstract Builder setSdkVersion(@NonNull String value);

    @NonNull
    public abstract Builder setGmpAppId(@NonNull String value);

    @NonNull
    public abstract Builder setPlatform(int value);

    @NonNull
    public abstract Builder setInstallationUuid(@NonNull String value);

    @NonNull
    public abstract Builder setAppQualitySessionId(@Nullable String appQualitySessionId);

    @NonNull
    public abstract Builder setFirebaseInstallationId(@Nullable String value);

    @NonNull
    public abstract Builder setFirebaseAuthenticationToken(@Nullable String value);

    @NonNull
    public abstract Builder setBuildVersion(@NonNull String value);

    @NonNull
    public abstract Builder setDisplayVersion(@NonNull String value);

    @NonNull
    public abstract Builder setSession(@NonNull Session value);

    @NonNull
    public abstract Builder setNdkPayload(FilesPayload value);

    @NonNull
    public abstract Builder setAppExitInfo(ApplicationExitInfo applicationExitInfo);

    @NonNull
    public abstract CrashlyticsReport build();
  }
}
