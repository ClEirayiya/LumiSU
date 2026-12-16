# Script AI verification (task-27)

## Result and scope

- Final AI production source snapshot: 2026-12-16, local session 03:06.
- No Gradle, Cargo, APK build, device deployment, or external AI request was executed by script-ai.
- JVM unit tests: **28 passed**, JUnit 4.13.2, exit 0, stderr empty.
- Final AI Compose and Android API compilation: **passed**, Kotlin / Compose compiler 2.4.20, JVM target 17, Android 37 API, exit 0, stderr empty.
- English / Chinese resources: AAPT2 37.0.0 compile and static link passed. This is not a device rendering result.
- Scoped whitespace check: 11 source/resource/test/runner files passed; no other team's files were modified.
- Root owns the unified Manager compile, full regression, packaging, and device verification.

## Public integration contract


```kotlin
@Composable
fun ScriptAiPanel(reportJson: String, loadContent: suspend () -> String?)

@Composable
fun ScriptAiSettingsPanel()
```

The panel checks only local encrypted configuration during composition. Without valid configuration it hides the prepare action and offers the embedded settings panel. The content callback runs only after an explicit full-text selection and a prepare click. The send action requires an additional per-preview confirmation. Configuration, report, or disclosure changes invalidate the preview; cancellation invalidates in-flight result publication. No authorization or execution callback exists.

Default payload includes only whitelisted risk/category values, completeness and counts. Detailed private fields and full source text have separate transient opt-ins. Text is SHA-256 and source-order/path bound to the local report before preview. Device identity fields are never forwarded. Responses are untrusted plain text and cannot change local authorization.

## Re-run standalone data tests

Use [run-standalone.ps1](<E:/ClaudSU/full/ClaudSU/manager/app/src/test/java/me/weishu/claudsu/data/scriptreview/ai/run-standalone.ps1>). CompilerClasspath contains the Kotlin compiler and its runtime dependencies. DependenciesClasspath contains Kotlin stdlib, coroutines, serialization core/JSON, OkHttp **JVM** 5.5.0, Okio, Android API stubs, JUnit and Hamcrest. Android API stubs are compile-only and the runner removes them from the test runtime.

The project production dependency is OkHttp Android 5.5.0. That Android artifact cannot be used without Android classes on a plain JVM; doing so produced three NoClassDefFoundError failures for android/util/Log. The clean standalone run instead used the same-version JVM artifact downloaded to a temporary directory; no production dependency or Gradle file was changed.

```powershell
$java = 'C:/Program Files/Microsoft/jdk-21.0.9.10-hotspot/bin/java.exe'
$compiler = @(
  'C:/Users/User/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-compiler-embeddable/2.4.20/23b042894dcabe39edd0f8bd30b7be0f25fe9933/kotlin-compiler-embeddable-2.4.20.jar'
  'C:/Users/User/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.4.20/94c1451890d164aed65d43b3db0b7ecef7c183e7/kotlin-stdlib-2.4.20.jar'
  'D:/gradle-9.6.1/lib/kotlin-reflect-2.3.21.jar'
  'D:/gradle-9.6.1/lib/kotlin-script-runtime-2.3.21.jar'
  'D:/gradle-9.6.1/lib/kotlinx-coroutines-core-jvm-1.10.2.jar'
  'D:/gradle-9.6.1/lib/annotations-24.0.1.jar'
) -join ';'
$dependencies = @(
  'C:/Users/User/.gradle/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.4.20/94c1451890d164aed65d43b3db0b7ecef7c183e7/kotlin-stdlib-2.4.20.jar'
  'D:/gradle-9.6.1/lib/kotlinx-coroutines-core-jvm-1.10.2.jar'
  'D:/gradle-9.6.1/lib/kotlinx-serialization-core-jvm-1.11.0.jar'
  'D:/gradle-9.6.1/lib/kotlinx-serialization-json-jvm-1.11.0.jar'
  'C:/Users/User/AppData/Local/Temp/claudsu-script-ai-20261216-0254/okhttp-jvm-5.5.0.jar'
  'C:/Users/User/.gradle/caches/modules-2/files-2.1/com.squareup.okio/okio-jvm/3.18.2/4cd37b59c55955e8706a9fd09e22a903efb47641/okio-jvm-3.18.2.jar'
  'C:/Users/User/AppData/Local/Android/Sdk/platforms/android-37.0/android.jar'
  'C:/Users/User/.gradle/caches/modules-2/files-2.1/junit/junit/4.13.2/8ac9e16d933b6fb43bc7f576336b8f4d7eb5ba12/junit-4.13.2.jar'
  'C:/Users/User/.gradle/caches/modules-2/files-2.1/org.hamcrest/hamcrest-core/1.3/42a25dc3219429f0e5d060061f71acb49bf010a0/hamcrest-core-1.3.jar'
) -join ';'
& 'E:/ClaudSU/full/ClaudSU/manager/app/src/test/java/me/weishu/claudsu/data/scriptreview/ai/run-standalone.ps1' -RepositoryRoot 'E:/ClaudSU/full/ClaudSU' -CompilerClasspath $compiler -DependenciesClasspath $dependencies -Java $java -OutputDirectory 'C:/Users/User/AppData/Local/Temp/claudsu-script-ai-20261216-0254'
```

Literal successful output:

```text
JUnit version 4.13.2
............................
Time: 0.457

OK (28 tests)

Compose compiler: PASS
```

The JUnit suite covers default privacy projection, untrusted enum scrubbing, detail/text separation, source integrity and unavailable content, bounded parsing/UTF-8/streams, endpoint validation, one-use previews, AES-GCM roundtrip/tamper/wrong key, response parsing/redaction, isolated client options and exact request/error behavior. Calls use fake responses; no remote endpoint is contacted.

Compose verification additionally compiled all six production data files plus the final panel with the Compose 2.4.20 compiler plugin, real Android API/Compose API jars, generated resource IDs, and existing project widget classes. The final panel compilation was rerun after the configuration-entry change. The JVM suite's data source snapshot was unchanged by that final UI-only change.

## Known verification gaps

- AndroidKeyStore and AtomicFile persistence must still be exercised on a device, including process restart, corrupt/truncated configuration and key invalidation.
- No Compose UI interaction/instrumented test or three-skin rendering test ran. Cancellation operation guards were code-reviewed and compiled, not device-exercised.
- No live HTTP/TLS, redirect/status-follow-up, proxy or timing test ran. Exact request/error unit tests use fake Call responses.
- No full APK or end-to-end broker/UI integration claim is made here.

## Final production SHA-256 snapshot

| File | SHA-256 |
| --- | --- |
| [ScriptAiCipher.kt](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/java/me/weishu/claudsu/data/scriptreview/ai/ScriptAiCipher.kt>) | 78CA0C76A0E34B3C1A682E26C503F9BE267016A71E199BF9A21CF6DCE292480B |
| [ScriptAiClient.kt](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/java/me/weishu/claudsu/data/scriptreview/ai/ScriptAiClient.kt>) | 5FE15D03DF0FA7228C8867A18B1016122F6C035C0DF60F8EC151F0DD33BFA79A |
| [ScriptAiConfig.kt](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/java/me/weishu/claudsu/data/scriptreview/ai/ScriptAiConfig.kt>) | 080052628201F7197DFA60B476782965C68D0DE5439587D87A4F1B53789AA6A8 |
| [ScriptAiJson.kt](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/java/me/weishu/claudsu/data/scriptreview/ai/ScriptAiJson.kt>) | 2DE9B7A6FED917BD1F3004D2B30CE5FFCEAE4CE3046FF303C67A03057C356E1A |
| [ScriptAiPayload.kt](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/java/me/weishu/claudsu/data/scriptreview/ai/ScriptAiPayload.kt>) | A4FCD7F4D8438859D036E53315EB14AB70973DDE9FE3EB52FCD58625B25D991C |
| [ScriptAiVault.kt](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/java/me/weishu/claudsu/data/scriptreview/ai/ScriptAiVault.kt>) | AC4E095BCCE6344DF94DBC106F0D50ECBBABC4008C89798CB729F94CE5BC0BAF |
| [ScriptAiPanels.kt](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/java/me/weishu/claudsu/ui/screen/scriptreview/ai/ScriptAiPanels.kt>) | 37B0FDA70D94C4E3321400A6DBC42B4EADC00050A463EB07B230DDA7FB249C85 |
| [English strings](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/res/values/script_ai.xml>) | 0ED8ADF923A255FD2617125D731975E6BC22C752194BD4F0224FFB0E7BFDED3C |
| [Chinese strings](<E:/ClaudSU/full/ClaudSU/manager/app/src/main/res/values-zh-rCN/script_ai.xml>) | B72DEB6D08883C44F29ECE4B507C5EF60E6EEBAD9E359C76870450775C446303 |
