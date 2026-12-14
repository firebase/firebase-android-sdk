# Unreleased

# 16.0.0-beta09

- [changed] **Breaking change:** Added `Content` and `Content.Role` and
  updated `GenerateContentRequest` to accept `List<Content>` instead of
  `List<Part>` to support multi-turn prompts with roles. (#8856)

# 16.0.0-beta08

- [feature] Added support for function calling in on-device content generation
  requests and responses. (#8758)
- [changed] **Breaking Change**: Updated `GenerateContentRequest` to accept a
  `List<Part>` instead of a single `TextPart` and optional `ImagePart`. (#8754)

# 16.0.0-beta07

- [feature] Added `enableThinking` to `GenerateContentRequest`,
  `thoughtProcess` to `GenerateContentResponse`, and `isThinkingModeAvailable`
  to `GenerativeModel` to support thinking mode. (#8678)
- [feature] Added `systemInstruction` property to `GenerateContentRequest`. (#8663)

# 16.0.0-beta06

- [changed] **Breaking Change**: Updated minSdkVersion to API level 24 or higher. (#8638)

# 16.0.0-beta05

- [feature] Added support for on-device structured output generation using `generateObject` (#8395)

# 16.0.0-beta03

- [feature] Added `modelVersion` property to `GenerateContentResponse` (#8227)

# 16.0.0-beta02

- [feature] Added support for model selection, required for nano-v4. (#8043)

# 16.0.0-beta01

- [feature] Initial release.

