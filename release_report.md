# Release Report
## firebase-config

* fix(config): reset running flag before scheduling retry during active backoff (#8843)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8843) [commit](https://github.com/firebase/firebase-android-sdk/commit/23dc271adb441353efd1834a9ed3347eea463b3c)  [Vinay Guthal]

## firebase-crashlytics

* fix(crashlytics): stop cached settings from crashing every launch (#8779)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8779) [commit](https://github.com/firebase/firebase-android-sdk/commit/b3a6b27a3c6e925aafc948d676f63e3aab73bbdf)  [Paul Beusterien]

* fix(crashlytics): don't crash unsent-report APIs when initialization failed (#8757)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8757) [commit](https://github.com/firebase/firebase-android-sdk/commit/111842c3a93b7d80a944e2d7175d7ea0a6fc0e88)  [Paul Beusterien]

* Aligned heap dump uploads with automatic data collection setting (#8862)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8862) [commit](https://github.com/firebase/firebase-android-sdk/commit/c849bfa51ea2daa9a422a3670268895252529fe3)  [Matthew Robertson]

* Use a marker file to mark OOMs instead of the ProcessStateSummary (#8846)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8846) [commit](https://github.com/firebase/firebase-android-sdk/commit/ca87f10838ad4d3bb74aaaf681833f2f23527711)  [Matthew Robertson]

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* fix(crashlytics): validate on-demand upload settings from the server (#8761)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8761) [commit](https://github.com/firebase/firebase-android-sdk/commit/18ec75d7d2b30e221c7f4b146bc58b8dafc7de48)  [Paul Beusterien]

## firebase-crashlytics-ndk

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* Remove MATCH_UNINSTALLED_PACKAGES from Crashlytics NDK PackageInfo lookup (#8795)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8795) [commit](https://github.com/firebase/firebase-android-sdk/commit/05ffd44be1068ed1aa12f9027a50437332b57d94)  [Matthew Robertson]

## firebase-sessions

* fix(sessions): stop loading DataStore's native library on the main thread (#8845)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8845) [commit](https://github.com/firebase/firebase-android-sdk/commit/27bc0cc9f2fdfce7eb9fec18a31d88292daa237d)  [Paul Beusterien]

## firebase-database

* [Database] support all valid UTF-16 keys in PushIdGenerator (#8886)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8886) [commit](https://github.com/firebase/firebase-android-sdk/commit/52b63b0e3ad82d2cd0fac3d37775a9db3de18fec)  [Rodrigo Lazo]

* fix(database): handle malformed server messages without crashing (#8764)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8764) [commit](https://github.com/firebase/firebase-android-sdk/commit/a77109ce997e416dd63e4433fd1ec5b165986186)  [Paul Beusterien]

* fix(database): stop invalid server hosts and session IDs from crashing (#8780)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8780) [commit](https://github.com/firebase/firebase-android-sdk/commit/ffc544ac700b2cd6b3222f2aea65871a6c6aa83f)  [Paul Beusterien]

* fix(database): stop invalid cached priorities from crashing listens (#8782)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8782) [commit](https://github.com/firebase/firebase-android-sdk/commit/4ce359b19cfcca7a5ab74d55969a253e8048ed00)  [Paul Beusterien]

* fix(database): stop unparseable get() responses from crashing the app (#8777)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8777) [commit](https://github.com/firebase/firebase-android-sdk/commit/812a72751c5ca0da7390025b31f6a970cd730d61)  [Paul Beusterien]

## firebase-firestore

* [Infra] Bump firebase-firestore to 27.3.0 for M190 (#8889)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8889) [commit](https://github.com/firebase/firebase-android-sdk/commit/e7afa25c3a865db99711c43aed3f8a68553ebef3)  [Vinay Guthal]

* fix(firestore): ignore unknown watch changes instead of crashing (#8760)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8760) [commit](https://github.com/firebase/firebase-android-sdk/commit/75dff39aaac996d374cc2963b49954147b7fe66e)  [Paul Beusterien]

* feat(firestore): graduate pipeline window functions to GA, narrow frame API, and fix WindowSpec/WindowFunction equality (#8880)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8880) [commit](https://github.com/firebase/firebase-android-sdk/commit/266d7c4fd89604410f23fda68b5f5c4044e3c50d)  [Mark Duckworth]

* fix(firestore): stop crashing when the server ends a stream with OK (#8778)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8778) [commit](https://github.com/firebase/firebase-android-sdk/commit/5929c85c564358e570ba1a80232a34e0d9879669)  [Paul Beusterien]

* [Firestore] Format release notes links in Window Functions KDoc (#8814)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8814) [commit](https://github.com/firebase/firebase-android-sdk/commit/0c354bf9297c0a5c446eb1960077720220dd5027)  [Rodrigo Lazo]

## firebase-functions

* fix(functions): don't get a legacy FCM token when FCM uses the installation ID (#8859)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8859) [commit](https://github.com/firebase/firebase-android-sdk/commit/df0ec40ed5f0853dbc2e11c8b9da50da1884db1d)  [Paul Beusterien]

* fix(functions): fail the call instead of crashing on invalid response values (#8763)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8763) [commit](https://github.com/firebase/firebase-android-sdk/commit/578a4537816ba7cad6de3007b583a3a2aaa45042)  [Paul Beusterien]

## firebase-inappmessaging

* docs(inappmessaging): fix the manifest key in the data collection docs (#8885)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8885) [commit](https://github.com/firebase/firebase-android-sdk/commit/12c48f2596218cd18981b0bf5f5c08d24f9c8581)  [Paul Beusterien]

* fix(inappmessaging): don't create a FID while data collection is disabled (#8884)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8884) [commit](https://github.com/firebase/firebase-android-sdk/commit/deb42fb48c1b62f6525b018abc3692d29a20bd4e)  [Paul Beusterien]

* fix(inappmessaging): skip malformed campaigns instead of crashing (#8759)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8759) [commit](https://github.com/firebase/firebase-android-sdk/commit/40ff52bc5ed5466fbc978c61ddc35497c1c528ed)  [Paul Beusterien]

## firebase-inappmessaging-display

* fix(inappmessaging): stop invalid text colors from crashing the app (#8776)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8776) [commit](https://github.com/firebase/firebase-android-sdk/commit/5e97aac49619ade5aeb2c14f2b44a7f1c5bc2bf9)  [Paul Beusterien]

## firebase-installations

* fix(installations): stop unusable server tokens from hanging getToken() (#8781)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8781) [commit](https://github.com/firebase/firebase-android-sdk/commit/6c107c2e45ed103b0edd5f53fc01a7b747814307)  [Paul Beusterien]

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

## firebase-messaging

* fix(messaging): ignore invalid notification light settings instead of crashing (#8756)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8756) [commit](https://github.com/firebase/firebase-android-sdk/commit/2cfdd0389569ef63353d0ce2cd1bf1d63fb49b83)  [Paul Beusterien]

* fix(messaging): handle a missing AnalyticsConnector class (#8769)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8769) [commit](https://github.com/firebase/firebase-android-sdk/commit/eec7182e140763de26aa5b680954e6084d296359)  [Paul Beusterien]

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* Add support for setting notification ID. (#8737)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8737) [commit](https://github.com/firebase/firebase-android-sdk/commit/75dd5f4ad7928e85c4c65e9d3e744e11cf6a97d5)  [Greg Sakakihara]

## firebase-messaging-directboot


## firebase-perf

* fix(perf): synchronize NetworkRequestMetricBuilder.build() (#8765)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8765) [commit](https://github.com/firebase/firebase-android-sdk/commit/28ed88ae341e5ccd57859b3d39948f869a3ebd7a)  [Paul Beusterien]

* fix(perf): don't crash on very large gauge capture frequencies (#8755)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8755) [commit](https://github.com/firebase/firebase-android-sdk/commit/16c511e0e5b4ffb334fd7ac432e8d6753778ba52)  [Paul Beusterien]

## firebase-storage

* Storage: Stop finalizing a resumable upload before all of its bytes are sent (#8810)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8810) [commit](https://github.com/firebase/firebase-android-sdk/commit/3da0acd228a8e19c733f3e5ed49524348c1b7ade)  [Spencer Whyte]

## ai-logic/firebase-ai

* feat(firebase-ai): add thinkingConfig to LiveGenerationConfig (#8890)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8890) [commit](https://github.com/firebase/firebase-android-sdk/commit/b8221dc9ebc0b9854d49d16e8d483cd4547714ed)  [Cynthia J]

* [AI] Support multi-turn prompts and Content roles in on-device inference (#8856)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8856) [commit](https://github.com/firebase/firebase-android-sdk/commit/e06104baaa1b4f633304598861cedea44030850f)  [Vinay Guthal]

* fix(ai): stop audio conversation errors from crashing the app (#8783)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8783) [commit](https://github.com/firebase/firebase-android-sdk/commit/732b38eeddad74f19bbca09a4ae05e89f0f1cea1)  [Paul Beusterien]

* fix(ai): stop LiveSession polling loops from spinning at 100% CPU (#8768)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8768) [commit](https://github.com/firebase/firebase-android-sdk/commit/80c27fd6a74d45b2992fe516c7b3037f81815e74)  [Paul Beusterien]

* [AI] Add Firebase App Check to firebase-ai instrumentation tests (#8830)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8830) [commit](https://github.com/firebase/firebase-android-sdk/commit/18a30b808912f065656c3c0f1b74bb2d16a94e7c)  [Rodrigo Lazo]

* [AI] Simplify deprecation messages in GenerationConfig (#8813)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8813) [commit](https://github.com/firebase/firebase-android-sdk/commit/dfb3d395c947aa2f7e6d3d10e374a01b6ba90c37)  [Rodrigo Lazo]

* [AI] Add server-side voice activity detection support to LiveSession (#8800)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8800) [commit](https://github.com/firebase/firebase-android-sdk/commit/5b6db7c219ce55ac262e906ddc43395c636c003d)  [Rodrigo Lazo]

## ai-logic/firebase-ai-ondevice

* [AI] Support multi-turn prompts and Content roles in on-device inference (#8856)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8856) [commit](https://github.com/firebase/firebase-android-sdk/commit/e06104baaa1b4f633304598861cedea44030850f)  [Vinay Guthal]

## ai-logic/firebase-ai-ondevice-interop

* [AI] Support multi-turn prompts and Content roles in on-device inference (#8856)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8856) [commit](https://github.com/firebase/firebase-android-sdk/commit/e06104baaa1b4f633304598861cedea44030850f)  [Vinay Guthal]

## appcheck/firebase-appcheck

* fix(appcheck): time out App Check provider token requests (#8865)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8865) [commit](https://github.com/firebase/firebase-android-sdk/commit/500ea9fab4f1a93bb2490834d0ea23be0982739c)  [Paul Beusterien]

* fix(appcheck): handle non-integer JWT iat and exp claims (#8762)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8762) [commit](https://github.com/firebase/firebase-android-sdk/commit/9b3c039a08708bc5a7c1aa1ca085f2d1637b3803)  [Paul Beusterien]

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* feat(appcheck): support CLI-provisioned debug tokens and 403 recovery hints (#8791)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8791) [commit](https://github.com/firebase/firebase-android-sdk/commit/8ce3ebe281d0ac9fef315a6d95633ec7c54b99f4)  [Austin Benoit]

## appcheck/firebase-appcheck-debug

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* feat(appcheck): support CLI-provisioned debug tokens and 403 recovery hints (#8791)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8791) [commit](https://github.com/firebase/firebase-android-sdk/commit/8ce3ebe281d0ac9fef315a6d95633ec7c54b99f4)  [Austin Benoit]

## appcheck/firebase-appcheck-debug-testing

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* feat(appcheck): support CLI-provisioned debug tokens and 403 recovery hints (#8791)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8791) [commit](https://github.com/firebase/firebase-android-sdk/commit/8ce3ebe281d0ac9fef315a6d95633ec7c54b99f4)  [Austin Benoit]

## appcheck/firebase-appcheck-playintegrity

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* feat(appcheck): support CLI-provisioned debug tokens and 403 recovery hints (#8791)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8791) [commit](https://github.com/firebase/firebase-android-sdk/commit/8ce3ebe281d0ac9fef315a6d95633ec7c54b99f4)  [Austin Benoit]

## appcheck/firebase-appcheck-recaptcha

* [Infra] Add missing @Keep annotations to ComponentRegistrars (#8822)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8822) [commit](https://github.com/firebase/firebase-android-sdk/commit/0ae2057ab2c9deb53a1972baf5c4ae88307a2acf)  [Rodrigo Lazo]

* feat(appcheck): support CLI-provisioned debug tokens and 403 recovery hints (#8791)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8791) [commit](https://github.com/firebase/firebase-android-sdk/commit/8ce3ebe281d0ac9fef315a6d95633ec7c54b99f4)  [Austin Benoit]

## transport/transport-backend-cct

* [Transport] Improve network error handling and availability checks (#8815)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8815) [commit](https://github.com/firebase/firebase-android-sdk/commit/95499ebd4752df170dc8df8a7f5d87cdb5d241bd)  [Rodrigo Lazo]

## transport/transport-runtime

* [Transport] Improve network error handling and availability checks (#8815)
  [pr](https://github.com/firebase/firebase-android-sdk/pull/8815) [commit](https://github.com/firebase/firebase-android-sdk/commit/95499ebd4752df170dc8df8a7f5d87cdb5d241bd)  [Rodrigo Lazo]


## SDKs with changes, but no changelogs
:firebase-common  
:firebase-components  
:firebase-dataconnect  
:firebase-components:firebase-dynamic-module-support