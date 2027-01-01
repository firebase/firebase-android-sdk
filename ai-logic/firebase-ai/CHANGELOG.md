# Unreleased

- [feature] Added preview `LiveFunctionBehavior`,
  `FunctionResponseScheduling`, and `InteractionStatus` support for
  non-blocking function calling and interaction status updates in the Live API.

- [feature] Added `usageMetadata` (`UsageMetadata`) to `LiveServerMessage`
  and its subtypes to report token usage in the Live API. (#8918)

# 18.3.0

- [feature] Added `thinkingConfig` (`ThinkingConfig`) to
  `LiveGenerationConfig.Builder` and the `liveGenerationConfig` DSL to
  configure model thinking behavior in the Live API. (#8890)
- [feature] Added support for multi-turn prompts and `Content` roles
  (`"user"` and `"model"`) for on-device and hybrid inference modes. (#8856)
- [fixed] Fixed on-device response candidates to set `Content.role` to
  `"model"` instead of defaulting to `"user"`. (#8856)
- [fixed] Fixed a crash when an error occurred during a `LiveSession` audio
  conversation, such as a server message that the SDK couldn't process or an
  exception from a function call handler. The conversation now stops and logs
  the error. (#8783)
- [fixed] Fixed high CPU usage and battery drain while a `LiveSession` is
  waiting for responses from the model or for audio to play. (#8637)

# 18.2.0

- [feature] Added `LiveServerVoiceActivity` and `VoiceActivityType` to
  detect when user speech starts or ends during a `LiveSession` using
  server-side voice activity detection.
- [feature] Added support for function calling in on-device and hybrid
  inference modes, with automatic cloud fallback when the on-device model does
  not support function calling. (#8758)
- [feature] Added support for multiple `TextPart` and `ImagePart` instances in
  on-device and hybrid inference modes. (#8754)

# 18.1.0

- [feature] Added `SpeechMetadata` and the `TextPart.speechMetadata` property to
  specify the speaker and vocal style (such as `"cheerful"`) for a piece of text
  when generating speech. (#8690)
- [feature] Added `enableThinking` to `OnDeviceConfig` to support
  [thinking mode](https://firebase.google.com/docs/ai-logic/thinking) in
  on-device and hybrid inference modes, with automatic cloud fallback when the
  on-device model does not support thinking. (#8678)
- [feature] Added support for `systemInstruction` in on-device and hybrid inference modes. (#8663)

# 18.0.0

- [changed] **Breaking Change**: Updated minSdkVersion to API level 24 or higher. (#8638)
- [removed] **Breaking Change**: Removed deprecated
  `GenerativeBackend.vertexAI` in favor of `GenerativeBackend.agentPlatform`. (#8437)
- [fixed] Fixed hybrid inference (`PREFER_ON_DEVICE`) to fall back to
  the cloud model when non-text response modalities, unsupported
  prompt part types, or multiple image parts are requested. (#8617)
- [changed] Updated on-device inference to throw
  `FirebaseAIOnDeviceInvalidRequestException` when unsupported prompt
  part types or multiple image parts are provided, instead of ignoring
  them. (#8617)
- [deprecated] Deprecated the `temperature`, `topK`, `topP`, `candidateCount`,
  `presencePenalty`, and `frequencyPenalty` parameters and setter methods in
  `GenerationConfig.Builder` and the `generationConfig` DSL, as they are
  unsupported in Gemini 3.x and later models. (#8621)
- [removed] **Breaking change:** Removed the deprecated `GenerativeBackend.vertexAI` backend in
  favor of [`GenerativeBackend.agentPlatform`](https://firebase.google.com/docs/ai-logic/locations?api=vertex).
  Note that `GenerativeBackend.agentPlatform` defaults to the `global` location rather than
  `us-central1`. (#8563)
- [removed] **Breaking change:** Removed the deprecated `MediaData` class along with
  `LiveSession.sendMediaStream` and `LiveSessionFutures.sendMediaStream`. Use `sendAudioRealtime`,
  `sendVideoRealtime`, or `sendTextRealtime` with `InlineData` instead for streaming realtime input
  during live sessions. (#8563)
- [removed] **Breaking change:** Removed deprecated classes and properties, including `Voices`
  (use `Voice` instead), `GroundingAttribution` (use `GroundingChunk` instead),
  `GenerativeModel.warmUp` (use `onDeviceExtension?.warmUp()` instead), and
  `CountTokensResponse.totalBillableCharacters`. (#8563)
- [changed] **Breaking change:** Restricted public constructors on SDK-emitted response and status
  models to `internal`, and converted stateless status classes `DownloadStatus.DownloadCompleted`
  and `LiveServerSetupComplete` into singletons (`object`). These classes are provided by the SDK
  and are not intended for direct instantiation by client applications. (#8563)

# 17.17.0

- [changed] Added `turnComplete` support in the `LiveSessionFutures` Java API. (#8550)

# 17.16.0

- [feature] Added support for on-device structured output generation using `generateObject` (#8395)
- [changed] **Breaking Change**: Removed deprecated Imagen methods and types due
  to Imagen models being shut down in August 2026. As a replacement, you can
  [migrate your apps to use Gemini Image models (the "Nano Banana" models)](https://firebase.google.com/docs/ai-logic/imagen-models-migration).
- [changed] Adjusted `LiveSession.isClosed` to better reflect underlying
  connection closure state and not consume frames (#8511)
- [changed] Replaced the `"function"` conversational role with `"user"` for
  function response content. (#8508)

# 17.15.0

- [feature] Added support for `RealtimeInputConfig` and `ActivityDetectionConfig` to configure voice activity detection in Live API. Added `sendStartActivityRealtime` and `sendStopActivityRealtime` to `LiveSession` for manual activity control. (#8080)
- [feature] Added `getOnDeviceModelName` to `GenerativeModel` (#8247)
- [changed] Deprecated `GenerativeBackend.vertexAI` in favor of
  `GenerativeBackend.agentPlatform` to reflect the renaming of Vertex
  AI to Gemini Enterprise Agent Platform. (#8437)

  Note: The only difference for `GenerativeBackend.agentPlatform` is the default
  [location for accessing the model](https://firebase.google.com/docs/ai-logic/locations?api=vertex).
  The default location for `GenerativeBackend.agentPlatform` is `global`, whereas
  the default location for `GenerativeBackend.vertexAI` is `us-central1`. To use
  `us-central1` with `GenerativeBackend.agentPlatform`, specify
  `GenerativeBackend.agentPlatform(location = "us-central1")` when
  initializing the SDK. However, note that most new Gemini models do
  not support `us-central1`.

# 17.14.0

- [feature] Added static factory methods `createWithThinking` for `Part` implementations to expose `thoughtSignature` and `isThought` properties. (#8352)
- [feature] Added automatic function calling support for `LiveGenerativeModel`. (#8223)

# 17.13.0

- [feature] Expanded `SpeechConfig` to support `MultiSpeakerVoiceConfig` and `LanguageCode`.
  Integrated `SpeechConfig` into `GenerationConfig` to support Text-to-speech generation (TTS). (#8100)
- [feature] Added `modelVersion` property to `GenerateContentResponse` (#8227)
- [feature] Added [firebase_app_check] as a dependency of the SDK (#8225)

# 17.12.1

- [feature] Added the `retrievalConfig` argument to `TemplateToolConfig` (#8188)
- [fixed] Fixed citation indices to be native UTF-16 instead of UTF-8. (#8056)

# 17.12.0

- [feature] Added support for `ImageConfig` and `finishMessage`. (#8020)
- [feature] Added a Java-friendly wrapper for TemplateChat interactions (`TemplateChatFutures`).
- [feature] Added support for [Maps Grounding](https://ai.google.dev/gemini-api/docs/maps-grounding) (#7950)
- [feature] Added the `turnComplete` argument to multiple `LiveSession.send()` methods. (#8014)
- [fixed] Fixed `LiveGenerativeModel.connect()` not attaching the `X-Firebase-AppCheck`
  header, causing Live API requests to be rejected when App Check is enforced on AI Logic. (#8060)
- [feature] Added support for Java usage of Chat interactions using server prompt templates (#8065)

# 17.11.0

- [deprecated] All Imagen models are deprecated and will shut down as early as June 2026.
  As a replacement, you can [migrate your apps to use Gemini Image models (the "Nano Banana" models)](https://firebase.google.com/docs/ai-logic/imagen-models-migration).
- [feature] Added support for Chat interactions using server prompt templates (#7986)
- [feature] Added support for function calling in Chat interactions using server prompt templates (#8004)
- [fixed] Fixed an issue causing network timeouts to throw the incorrect exception type, instead of
  `RequestTimeoutException` (#7966)
- [fixed] Fixed missing `toString()` implementation for `InferenceSource` (#7970)
- [fixed] Fixed an issue causing the SDK to throw an exception if an unknown message was received
  from the LiveAPI model, instead of ignoring it (#7975)

# 17.10.1

- [fixed] Fixed an issue causing Live API to fail when using the `GoogleAI` backend (#7880)
- [changed] Added the `hybrid` component to request headers coming from `prefer_in_cloud` configurations (#7857)
- [fixed] Fixed documentation errors (#7891)

# 17.10.0

- [feature] Added experimental support for on-device inference (#7739)
- [feature] Added automatic function calling support with `AutoFunctionDeclaration`.
- [feature] Added no-argument overloads for `Tool.urlContext()` and `Tool.googleSearch()`.

# 17.9.0

- [feature] Added `JsonSchema`, `GenerativeModel#generateObject` and the firebase-ai-ksp processor's
  annotation (`Generable`, and `Guide`). To learn more about how to use them, and the ksp processor
  see the [Firebase KSP Processor Readme](https://github.com/firebase/firebase-android-sdk/blob/main/firebase-ai-ksp-processor/README.md)
- [feature] Added support for [API Key
  restrictions](https://docs.cloud.google.com/docs/authentication/api-keys#adding-application-restrictions) (#7679)
- [changed] The URL context tool APIs are now GA. (#7686)
- [feature] Added support for implicit caching (context caching)
  metadata in GenerateContentResponse. You can now access
  cachedContentTokenCount and cacheTokensDetails in UsageMetadata to
  see savings from cached content. See the [caching
  documentation](https://ai.google.dev/gemini-api/docs/caching) for
  more details. (#7647)

# 17.8.0

- [feature] Added support for configuring thinking levels with Gemini 3 series
  models and onwards. (#7599)
- [changed] Added `equals()` function to `GenerativeBackend`. (#7597)

# 17.7.0

- [changed] Added `LiveAudioConversationConfig` to control different aspects of the conversation
  while using the `startAudioConversation` function.
- [fixed] Fixed an issue causing streaming chat interactions to drop thought signatures. (#7562)

# 17.6.0

- [feature] Added support for server templates via `TemplateGenerativeModel` and
  `TemplateImagenModel`. (#7503)

# 17.5.0

- [changed] Added better scheduling and louder output for Live API.
- [changed] Added support for input and output transcription. (#7482)
- [feature] Added support for sending realtime audio and video in a `LiveSession`.
- [changed] Removed redundant internal exception types. (#7475)

# 17.4.0

- [changed] **Breaking Change**: Removed the `candidateCount` option from `LiveGenerationConfig`
- [changed] Added support for user interrupts for the `startAudioConversation` method in the
  `LiveSession` class. (#7413)
- [changed] Added support for the URL context tool, which allows the model to access content from
  provided public web URLs to inform and enhance its responses. (#7382)
- [changed] Added better error messages to `ServiceConnectionHandshakeFailedException` (#7412)
- [changed] Marked the public constructor for `UsageMetadata` as deprecated (#7420)
- [changed] Using Firebase AI Logic with the Gemini Developer API is now Generally Available (GA).
- [changed] Using Firebase AI Logic with the Imagen generation APIs is now Generally Available (GA).

# 17.3.0

- [changed] Bumped internal dependencies.
- [feature] Added support for code execution.
- [changed] Marked the public constructors for `ExecutableCodePart` and `CodeExecutionResultPart` as
  deprecated.
- [feature] Introduced `MissingPermissionsException`, which is thrown when the necessary permissions
  have not been granted by the user.
- [feature] Added helper functions to `LiveSession` to allow developers to track the status of the
  audio session and the underlying websocket connection.
- [changed] Added new values to `HarmCategory` (#7324)
- [fixed] Fixed an issue that caused unknown or empty `Part`s to throw an exception. Instead, we now
  log them and filter them from the response (#7333)

# 17.2.0

- [feature] Added support for returning thought summaries, which are synthesized versions of a
  model's internal reasoning process.
- [fixed] Fixed an issue causing the accessor methods in `GenerateContentResponse` to throw an
  exception when the response contained no candidates.
- [changed] Added better description for requests which fail due to the Gemini API not being
  configured.
- [changed] Added a `dilation` parameter to `ImagenMaskReference.generateMaskAndPadForOutpainting`
  (#7260)
- [feature] Added support for limited-use tokens with Firebase App Check. These limited-use tokens
  are required for an upcoming optional feature called _replay protection_. We recommend
  [enabling the usage of limited-use tokens](https://firebase.google.com/docs/ai-logic/app-check)
  now so that when replay protection becomes available, you can enable it sooner because more of
  your users will be on versions of your app that send limited-use tokens. (#7285)

# 17.1.0

=======

- [feature] added support for Imagen Editing, including inpainting, outpainting, control, style
  transfer, and subject references (#7075)
- [feature] **Preview:** Added support for bidirectional streaming in Gemini Developer Api

# 17.0.0

- [feature] Added support for configuring the "thinking" budget when using Gemini 2.5 series models.
  (#6990)
- [feature] **Breaking Change**: Add support for grounding with Google Search (#7042).
  - **Action Required:** Update all references of `groundingAttributions`, `webSearchQueries`,
    `retrievalQueries` in `GroundingMetadata` to be non-optional.
- [changed] require at least one argument for `generateContent()`, `generateContentStream()` and
  `countTokens()`.
- [feature] Added new overloads for `generateContent()`, `generateContentStream()` and
  `countTokens()` that take a `List<Content>` parameter.
- [changed] **Breaking Change**: Updated minSdkVersion to API level 23 or higher.

# 16.2.0

- [changed] Deprecate the `totalBillableCharacters` field (only usable with pre-2.0 models). (#7042)
- [feature] Added support for extra schema properties like `title`, `minItems`, `maxItems`,
  `minimum` and `maximum`. As well as support for the `anyOf` schema. (#7013)

# 16.1.0

- [fixed] Fixed `FirebaseAI.getInstance` StackOverflowException (#6971)
- [fixed] Fixed an issue that was causing the SDK to send empty `FunctionDeclaration` descriptions
  to the API.
- [changed] Introduced the `Voice` class, which accepts a voice name, and deprecated the `Voices`
  class.
- [changed] **Breaking Change**: Updated `SpeechConfig` to take in `Voice` class instead of `Voices`
  class.
  - **Action Required:** Update all references of `SpeechConfig` initialization to use `Voice`
    class.
- [fixed] Fix incorrect model name in count token requests to the developer API backend

# 16.0.0

- [feature] Initial release of the Firebase AI SDK (`firebase-ai`). This SDK _replaces_ the previous
  Vertex AI in Firebase SDK (`firebase-vertexai`) to accommodate the evolving set of supported
  features and services.
  - The new Firebase AI SDK provides **Preview** support for the Gemini Developer API, including its
    free tier offering.
  - Using the Firebase AI SDK with the Vertex AI Gemini API is still generally available (GA).

If you're using the old `firebase-vertexai`, we recommend
[migrating to `firebase-ai`](/docs/ai-logic/migrate-to-latest-sdk) because all new development and
features will be in this new SDK.
- [feature] **Preview:** Added support for specifying response modalities in `GenerationConfig`
(only available in the new `firebase-ai` package). This includes support for image generation
using [specific Gemini models](/docs/vertex-ai/models).

Note: This feature is in Public Preview, which means that it is not subject to any SLA or
deprecation policy and could change in backwards-incompatible ways.

