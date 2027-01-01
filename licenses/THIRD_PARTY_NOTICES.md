# Third-party notices

## Calls feature (calls/) implementation

- Source: https://github.com/DzsGatsby/FlashPhone (an Apache-2.0 fork of the upstream project)
- License: Apache-2.0
- Usage: The calls feature (dialing, answering, hanging up, AI answering, human takeover, PCM audio bridge, realtime voice client) is incorporated under the upstream
  Apache-2.0 license, covering:
  - `feature/calls/src/main/java/com/shlok/ezer/calls/`
  - `device/src/main/java/com/shlok/ezer/cap/phone/shell/ShellCallAudio.kt`
  - `core/src/main/kotlin/com/shlok/ezer/core/calls/`
  - `feature/calls/src/test/java/com/shlok/ezer/calls/`
  - `app/src/test/java/com/shlok/ezer/calls/`
  - `device/src/test/java/com/shlok/ezer/cap/phone/shell/ShellCallAudioTest.kt`
  - `core/src/test/kotlin/com/shlok/ezer/core/mcp/McpCallToolsTest.kt`
- Modifications: Product copy such as the default greeting was adapted for Ezer ("Ezer AI phone assistant"), with the related test assertions updated accordingly.
- Additional port: FlashPhone v1.1.6–v1.1.12 (through `8bcd8d89a20141f47d4d24c61debc42dabaa2676`):
  foreground voice briefing (`calls/briefing/`, `calls/ui/CallVoiceBriefingHost.kt`), call-bound DTMF
  (`CallDtmfExecutor`, `calls/ui/CallDtmfKeypad.kt`), protocol/ASR fixes and their unit/UI tests.
  Adapted to Ezer voice profiles, provider interface, existing task form, theme and translations;
  FlashPhone standalone navigation, recording and remote-device services are not included.
- Follow-up port: FlashPhone v1.1.13 (`554e69207de151329f71821f915cde997f8e69fc`),
  per-carrier-call task binding and compact latest-transcript context; adapted to Ezer's
  existing call card and transcript role labels, with ownership/lifetime regressions.
- Follow-up port: FlashPhone v1.1.14 (`4f61f27fc3fc7c5b71262e775090ee9724d8bb6b`) and v1.1.15
  (`9b7b8fb75d0323e33a2bdd6a38ebb417b058eb78`, including `b19eed6a73505adbfa766ec6f1e117ae1ed0df78`), background standby
  recovery: a periodic, persisted JobScheduler check (`calls/CallStandbyRecoveryJob.kt`) that re-requests
  only the incoming standby the owner already granted, one start rule shared with the visible-resume
  path (`calls/CallStandbyPolicy.kt`), translated helper guidance, and the blocked-standby notification
  opening the existing standby checklist (`calls/CallStandbyService.kt`, `calls/ui/CallSettingsScreen.kt`,
  `ui/MainActivity.kt`, with `app/src/androidTest/java/com/shlok/ezer/calls/ui/CallStandbyNotificationRouteTest.kt`).
  Adapted to Ezer's split call runtime, full-exit semantics and existing translations, with policy unit tests.
- Follow-up port: FlashPhone v1.1.16 (`2a46887f26a6f09f7fc664702d4e193c0b81e5b4`), dialer and
  call-history interactions: a collapsible dial pad whose keys and backspace edit at the
  cursor/selection (`calls/ui/CallDialNumberEdit.kt`, `calls/ui/CallTaskScreen.kt`), clearing
  the one-off task draft with an in-memory undo, and clearing the history search / resetting
  filters (`calls/ui/CallHistorySection.kt`), with their unit/UI tests. Adapted to Ezer's existing
  task form, theme and translations; SIM choice, outgoing review and locked dialling are unchanged.
  FlashPhone's standalone dialer layout, recording storage/playback and persisted drafts are not included.
- Service: Realtime voice uses the provider the user selects in the voice catalog (OpenAI Realtime, or the standard engine of "recognition + chat model + read aloud"); credentials are entered by the user.

## scrcpy

- Project: https://github.com/Genymobile/scrcpy
- License: Apache-2.0
- Usage: The technique of obtaining a system context as the shell user (ActivityThread / a Context with a spoofed package name) follows scrcpy.
  The source file header keeps the attribution:
  - `device/src/main/java/com/shlok/ezer/cap/phone/shell/ShellContext.kt`

## Apache Commons Compress

- Project: https://commons.apache.org/
- Artifact: `org.apache.commons:commons-compress:1.28.0`
- License: Apache-2.0
- Usage: Used as a library dependency for streaming extraction of the sandbox root filesystem tar.gz
  (`core/src/main/kotlin/com/shlok/ezer/core/cap/sandbox/RootfsExtractor.kt`).
- NOTICE:

```
Apache Commons Compress
Copyright 2002-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## SnakeYAML Engine

- Project: https://bitbucket.org/snakeyaml/snakeyaml-engine
- Artifact: `org.snakeyaml:snakeyaml-engine:2.10`
- License: Apache-2.0
- Usage: Used as a library dependency to parse the YAML header of SKILL.md when importing skills from elsewhere
  (`core/src/main/kotlin/com/shlok/ezer/core/learn/skills/SkillYaml.kt`).

## Apache Commons Codec

- Project: https://commons.apache.org/
- Artifact: `commons-codec:commons-codec:1.19.0`
- License: Apache-2.0
- Usage: Transitive dependency of Apache Commons Compress.
- NOTICE:

```
Apache Commons Codec
Copyright 2002-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## Apache Commons IO

- Project: https://commons.apache.org/
- Artifact: `commons-io:commons-io:2.20.0`
- License: Apache-2.0
- Usage: Transitive dependency of Apache Commons Compress.
- NOTICE:

```
Apache Commons IO
Copyright 2002-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## Apache Commons Lang

- Project: https://commons.apache.org/
- Artifact: `org.apache.commons:commons-lang3:3.18.0`
- License: Apache-2.0
- Usage: Transitive dependency of Apache Commons Compress.
- NOTICE:

```
Apache Commons Lang
Copyright 2001-2025 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (https://www.apache.org/).
```

## Kotlin standard library

- Project: https://kotlinlang.org/
- Artifacts: `org.jetbrains.kotlin:kotlin-stdlib:2.5.0`, `kotlin-stdlib-common:2.5.0`, `kotlin-stdlib-jdk7:1.9.10`,
  `kotlin-stdlib-jdk8:1.9.10`;`org.jetbrains:annotations:23.0.0`
- License: Apache-2.0 (per their respective POMs)
- Usage: Used as a library dependency, bundled in the APK.

## kotlinx.coroutines

- Project: https://github.com/Kotlin/kotlinx.coroutines
- Artifacts: `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0`, `kotlinx-coroutines-core-jvm:1.11.0`, `kotlinx-coroutines-android:1.11.0`
- License: Apache-2.0 (per their respective POMs)
- Usage: Used as a library dependency, bundled in the APK.

## kotlinx.serialization

- Project: https://github.com/Kotlin/kotlinx.serialization
- Artifacts: `org.jetbrains.kotlinx:kotlinx-serialization-core:1.10.0`, `kotlinx-serialization-json:1.10.0` (and their `-jvm` variants)
- License: Apache-2.0 (per their respective POMs)
- Usage: Used as a library dependency, bundled in the APK.

## OpenTelemetry

- Project: https://github.com/open-telemetry/opentelemetry-proto-java
- Artifacts: OTLP trace, common, resource and collector schemas from `io.opentelemetry.proto:opentelemetry-proto:1.11.1-alpha` (build-time only).
- License: Apache-2.0
- Usage: Generate lite OTLP trace messages.

## Protocol Buffers

- Project: https://github.com/protocolbuffers/protobuf
- Artifact: `com.google.protobuf:protobuf-javalite:4.36.2`
- License: BSD-3-Clause (see `feature/about/src/main/assets/licenses/Protocol-Buffers.txt`).
- Usage: Official OTLP messages.

## OkHttp

- Project: https://square.github.io/okhttp/
- Artifact: `com.squareup.okhttp3:okhttp:4.12.0`
- License: Apache-2.0 (per the POM)
- Usage: Used as a library dependency to access model APIs.

## Okio

- Project: https://github.com/square/okio/
- Artifacts: `com.squareup.okio:okio:3.6.0`, `okio-jvm:3.6.0`
- License: Apache-2.0 (per their respective POMs)
- Usage: Dependency of OkHttp.

## AndroidX (including Jetpack Compose)

- Project: https://developer.android.com/jetpack/androidx
- License: Apache-2.0 (per their respective POMs; `androidx.compose:compose-bom:2026.12.00` is only a version list and contains no code)
- Artifacts (all AndroidX components on the release runtime classpath):
  - Compose 1.13.1: `compose.runtime:runtime`, `runtime-saveable`; `compose.ui:ui`, `ui-geometry`, `ui-graphics`, `ui-text`,
    `ui-unit`, `ui-util`; `compose.foundation:foundation`, `foundation-layout`; `compose.animation:animation`, `animation-core`;
    `compose.material:material-icons-core`, `material-ripple` (each including its `-android` variant)
  - `compose.material3:material3:1.5.0`
  - Navigation 3 1.2.2: `androidx.navigation3:navigation3-runtime`, `androidx.navigation3:navigation3-ui`
  - `activity:activity`, `activity-ktx`, `activity-compose`: 1.12.0
  - `window:window`, `window-core`: 1.5.0 (fold posture and hinge information)
  - `lifecycle:*` (common, common-java8, livedata-core, process, runtime, runtime-compose, runtime-ktx, viewmodel,
    viewmodel-ktx, viewmodel-savedstate): 2.10.0
  - `core:core`, `core-ktx`: 1.19.0; `annotation:annotation`: 1.10.0; `annotation-experimental`: 1.4.1;
    `arch.core:core-common`, `core-runtime`: 2.2.0; `collection:collection`, `collection-ktx`: 1.6.0;
    `savedstate:savedstate`, `savedstate-ktx`: 1.5.0; `emoji2:emoji2`: 1.7.0; `profileinstaller`: 1.4.0;
    `startup:startup-runtime`:1.1.1;`concurrent:concurrent-futures`:1.1.0;`autofill`:1.0.0;
    `customview:customview-poolingcontainer`:1.0.0;`graphics:graphics-path`:1.1.0;`interpolator`:1.0.0;
    `tracing`: 1.2.0; `versionedparcelable`: 1.1.1; `webkit:webkit`: 1.12.1 (built-in browser)
- Usage: UI and system component libraries, bundled in the APK.

## PRoot

- Project: PRoot
- Copyright: Copyright (C) 2015 STMicroelectronics (see `AUTHORS` in the source archive for the list of authors)
- License: GPL-2.0-or-later, full text in `licenses/GPL-2.0.txt`
- Source: https://github.com/proot-me/proot/archive/refs/tags/v5.4.0.tar.gz
- Version: 5.4.0
- SHA-256 (source archive): 29248aac2a7ce10c3bd5ee5602742ec33b2532310ff9cf73b79f3c133e5a5f68
- Usage: Standalone executable. Compiled from the source above by `tools/sandbox/build-native.sh` into
  `device/src/main/jniLibs/arm64-v8a/libproot.so` and its loader `libproot_loader.so`, shipped with the APK;
  Ezer only runs it as a child process and does not link it. The source URL, version and checksum are also recorded in `tools/sandbox/sources.lock`.
  `libproot.so` does not embed the loader (only an empty placeholder); at runtime it uses `libproot_loader.so` through `PROOT_LOADER`.
- Modifications: Four patches, also released under GPL-2.0-or-later:
  `tools/sandbox/patches/proot-0001-exitkill.patch` (adds `PTRACE_O_EXITKILL` to the trace options: the kernel kills all traced processes when PRoot exits);
  `tools/sandbox/patches/proot-0002-seccomp-trap-enosys.patch` (system calls blocked with SIGSYS by seccomp filters other than PRoot's now return
  `-ENOSYS` with the signal cancelled; on arm64, faccessat2 with only the `AT_EACCESS` flag is reissued as faccessat);
  `tools/sandbox/patches/proot-0003-arm64-new-path-syscalls.patch` (adds path-taking system calls introduced after statx to the arm64 syscall number table:
  faccessat2 and fchmodat2 get path translation, while execveat, openat2, io_uring_setup, the new mount APIs and *xattrat/file_*attr return `-ENOSYS`;
  and fixes the out-of-bounds check in the syscall number lookup);
  `tools/sandbox/patches/proot-0004-link2symlink-fstat-nonfile.patch` (when fstat is called on non-file descriptors such as pipes and sockets, the link2symlink extension
  no longer reads an uninitialized stat structure and turns successful calls into failures).
- Bundled component uthash (BSD license, Copyright (c) Troy D. Hanson): referenced by the PRoot source tree as a submodule,
  used only by the `care` extension; that directory is empty in the source archive and Ezer's build does not include `care`, so `libproot.so` contains no uthash code.

## talloc

- Project: talloc (Samba)
- Copyright: Copyright (C) Andrew Tridgell 2004;Copyright (C) Stefan Metzmacher 2006
- License: LGPL-3.0-or-later, full text in `licenses/LGPL-3.0.txt`; LGPL-3.0 is a set of additional permissions on top of GPL-3.0,
  full text of GPL-3.0 in `licenses/GPL-3.0.txt`
- Source: https://www.samba.org/ftp/talloc/talloc-2.4.3.tar.gz
- Version: 2.4.3
- SHA-256 (source archive): dc46c40b9f46bb34dd97fe41f548b0e8b247b77a918576733c528e83abd854dd
- Usage: Only `talloc.c` is compiled (unmodified), statically linked into the standalone executable `libproot.so`; Ezer itself does not link it.
  All source code and build scripts needed for relinking are in `tools/sandbox/`.

## Alpine Linux

- Project: https://alpinelinux.org/
- Version: 3.22.7 (aarch64 minimal root filesystem), plus Python 3.12, Node 22, Pillow, pypdf and their dependencies
- License: Each package's own license (GPL, LGPL, MIT, BSD, MPL and others); the name, version and license of each package are in
  `device/src/main/assets/runtime/packages.json`, and the app's "Open source licenses" page also lists them one by one
- Usage: **Shipped with the APK** as `device/src/main/assets/runtime/rootfs.tar.xz`, generated by `tools/sandbox/build-runtime.py`
  from the official Alpine repositories per `tools/sandbox/runtime/sources.lock` after verifying signatures; Ezer only runs its programs as child processes and does not link them.
  The corresponding source code of GPL/LGPL/MPL packages (Alpine build recipes and upstream sources) is published with each release as `ezer-<version>-gpl-sources.tar.gz`,
  as described in `tools/sandbox/README.md`.

## Guava ListenableFuture (pulled in by AndroidX libraries)

- Project: https://github.com/google/guava
- Artifact: `com.google.guava:listenablefuture:1.0`: Apache-2.0 (per the Maven POM)
- Usage: Used as a library dependency, unmodified.

## XZ for Java

- Project: https://tukaani.org/xz/java.html
- Version: 1.10(org.tukaani:xz)
- License: 0BSD(BSD Zero Clause License);Copyright (C) The XZ for Java authors and contributors
- Usage: Extracts the bundled runtime environment on first launch.

## ZXing

- Project: https://github.com/zxing/zxing
- Artifact: `com.google.zxing:core:3.5.3`
- License: Apache-2.0 (per the Maven POM)
- Usage: Used as a library dependency, unmodified; only used to generate QR codes locally on the device.

## commonmark-java

- Project: https://github.com/commonmark/commonmark-java
- Artifacts: `org.commonmark:commonmark:0.30.1`, `commonmark-ext-gfm-tables:0.30.1`, `commonmark-ext-gfm-strikethrough:0.30.1`
- License: BSD-2-Clause
- Usage: Used as a library dependency, unmodified; parses the Markdown of answers in chats into a syntax tree, which Ezer's own UI code then renders
  (`design/src/main/java/com/shlok/ezer/ui/MarkdownModel.kt`).
- License text:

```
Copyright (c) 2015, Atlassian Pty Ltd
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

* Redistributions of source code must retain the above copyright notice, this
  list of conditions and the following disclaimer.

* Redistributions in binary form must reproduce the above copyright notice,
  this list of conditions and the following disclaimer in the documentation
  and/or other materials provided with the distribution.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

## xterm.js

- Project: https://github.com/xtermjs/xterm.js
- Version: `@xterm/xterm` 5.5.0, `@xterm/addon-fit` 0.10.0
- License: MIT
- Usage: Terminal emulator for the user terminal page, bundled in the APK under `feature/tools/src/main/assets/terminal/`.

```
Copyright (c) 2017-2019, The xterm.js authors (https://github.com/xtermjs/xterm.js)
Copyright (c) 2014-2016, SourceLair Private Company (https://www.sourcelair.com)
Copyright (c) 2012-2013, Christopher Jeffrey (https://github.com/chjj/)

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

## Shizuku API

- Project: https://github.com/RikkaApps/Shizuku-API
- Artifacts: `dev.rikka.shizuku:api:13.1.5`, `dev.rikka.shizuku:provider:13.1.5`
- License: Apache-2.0
- Usage: Library dependency used to optionally bind a local privileged user service when Shizuku is already installed, running, and authorized by the user.
## MCP service brand logos (mcp/mcp-logos.json)

- Source: https://www.npmjs.com/package/simple-icons (Simple Icons, pinned versions 16.38.1 + 14.11.0 + 11.15.0)
- License: CC0 1.0 (the icon glyphs themselves); each brand mark (GitHub, Slack, OpenAI, Google, Notion and others) remains the property of its brand owner and is used here only to identify "connectable services".
- Usage: Brand outline paths and official brand colors in `feature/mcp/src/main/assets/mcp/mcp-logos.json`, generated by `tools/mcp/build_logos.py`, rendered by `McpLogos` as self-colored vector icons in the service catalog, lists and management pages.

The mark of DuckDuckGo in `design/src/main/res/drawable/logo_duckduckgo.xml` comes from the same package, version 16.42.0.

## MCP service brand logos, supplementary set (mcp/mcp-logos.json)

- Source: https://www.npmjs.com/package/@lobehub/icons-static-svg (Lobe Icons, pinned version 1.106.0), only adding AI/search services missing from the set above (Cohere, Groq, xAI and others)
- License: MIT; each brand mark remains the property of its brand owner and is used here only to identify "connectable services".
- Usage: Same as above; `tools/mcp/build_logos.py` takes single-color paths and writes them into `feature/mcp/src/main/assets/mcp/mcp-logos.json`.

```text
MIT License

Copyright (c) 2023 LobeHub

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## sherpa-onnx

- Project: https://github.com/k2-fsa/sherpa-onnx
- Artifact: `sherpa-onnx-static-link-onnxruntime-2.0.3.aar` (GitHub Release v2.0.3, unmodified; placed at `app/libs/sherpa-onnx-2.0.3-static.aar`, SHA-256 in `app/libs/README.md`)
- License: Apache-2.0;Copyright (c) Xiaomi Corporation and the k2-fsa/sherpa-onnx contributors
- Usage: Used as a library dependency, unmodified; on-device offline speech recognition (`OfflineRecognizer`). Only arm64-v8a native libraries are packaged.

## sherpa-onnx keyword model (GigaSpeech, 3.3M)

- Project: https://github.com/k2-fsa/sherpa-onnx
- Files: `voice/src/main/assets/wake/` (encoder, decoder and joiner in int8, and `tokens.txt`, unmodified), from `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`. Hears the wake-up phrase on the phone
- License: Apache-2.0

## Speech embedding (Google)

- Project: https://www.kaggle.com/models/google/speech-embedding ("Training Keyword Spotters with Limited and Synthesized Speech Data", https://arxiv.org/abs/2002.01322), in the form published by https://github.com/dscripka/openWakeWord (release v0.5.1, `embedding_model.onnx`)
- File: `core/src/main/resources/wake/voice.bin`. Changed: only the weights, written as 16-bit numbers in the order `VoiceShape` reads them, with the mel filters in front and the average of speech and 97 numbers that tell speech from other sounds behind. Those were made for Ezer with Speech Commands v0.02 (https://arxiv.org/abs/1804.03209, Google, CC BY 4.0) and ESC-10 (https://github.com/karolpiczak/ESC-50, Karol J. Piczak, CC BY 3.0); no recording is in Ezer. Hears the wake-up phrase in the voice of the user, on the phone
- License: Apache-2.0;Copyright Google LLC

## ONNX Runtime

- Project: https://github.com/microsoft/onnxruntime
- Version: Statically linked into `libsherpa-onnx-jni.so` by the official sherpa-onnx 2.0.3 build
- License: MIT;Copyright (c) Microsoft Corporation
- Usage: Inference engine of sherpa-onnx, shipped with sherpa-onnx, unmodified.

```
MIT License

Copyright (c) Microsoft Corporation

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## SenseVoice Small (offline recognition voice pack)

- Project: https://github.com/FunAudioLLM/SenseVoice (FunAudioLLM, Tongyi Lab, Alibaba Group); ONNX conversion: k2-fsa/sherpa-onnx
- License: FunASR Model License 1.1 (FunASR Model Open Source License Agreement 1.1); Copyright (C) 2023-2028 Alibaba Group
- Usage: Not shipped with the APK; after the user chooses to download the `sensevoice-small-int8` voice pack in settings, the model files are stored on the phone together with this license for on-device offline recognition. The model name and attribution are kept as required by section 2.2 of the license.

```
FunASR Model Open Source License Agreement

Version: 1.1

Copyright (C) [2023-2028] [Alibaba Group]. All rights reserved.

Thank you for choosing the FunASR open-source model. The FunASR open-source model includes a range of free and open industrial models for you to use, modify, share, and learn from.

To ensure better community collaboration, we have established the following agreement, and we hope you will read and comply with its terms.
Definitions

In this agreement, [FunASR Software] refers to FunASR open-source model weights and their derivatives, including finetuned models; [You] refers to individuals or organizations using, modifying, sharing, and learning from [FunASR Software].

2 License and Restrictions

2.1 License

You are free to use, copy, modify, and share [FunASR Software] under the terms of this agreement.

2.2 Restrictions

When using, copying, modifying, and sharing [FunASR Software], you must attribute the source and author information and retain relevant model names in [FunASR Software].

3 Responsibility and Risk

[FunASR Software] is provided for reference and learning purposes only, and Alibaba Group assumes no responsibility for any direct or indirect losses resulting from your use or modification of [FunASR Software]. You should assume all risks associated with using and modifying [FunASR Software].

4 Community Conduct Guidelines

4.1 Encouraged Behavior

The community welcomes developers and users to engage in discussions about [FunASR Software]. Participants are encouraged to interact in a friendly, polite, and respectful manner to foster constructive discussion and collaboration.

4.2 Prohibited Behavior

Individual or organizational users shall not engage in unjustified denigration, malicious smearing, or baseless insults against [FunASR Software]. Such behavior is considered a violation of the spirit of community cooperation. If a user is found to be engaging in the prohibited behavior mentioned above, it will be considered an automatic forfeiture of all licenses under this agreement.

5 Termination

If you violate any terms of this agreement, your license will automatically terminate, and you must cease using, copying, modifying, and sharing [FunASR Software].

6 Revisions

This agreement may be updated and revised occasionally. The revised agreement will be published in the official repository of [FunASR Software] and will take effect automatically. Continuing to use, copy, modify, and share [FunASR Software] indicates your acceptance of the revised agreement.

7 Miscellaneous

This agreement is governed by the laws of [Country/Region]. If any provision is deemed illegal, invalid, or unenforceable, that provision shall be considered severed from this agreement, and the remaining provisions shall continue to be valid and binding.

If you have any questions or comments regarding this agreement, please contact us.

Copyright © [2023-2028] [Alibaba Group]. All rights reserved.


```

## Dolphin Base (offline recognition voice pack)

- Project: https://github.com/DataoceanAI/Dolphin (DataoceanAI); CTC branch and ONNX conversion: k2-fsa/sherpa-onnx
- License: Apache-2.0;Copyright 2025 DataoceanAI
- Usage: Not shipped with the APK; after the user downloads the `dolphin-base-ctc-int8` voice pack, the model files are stored on the phone together with the full license text for on-device offline recognition.

## Dolphin Small (offline recognition voice pack)

- Project: https://github.com/DataoceanAI/Dolphin (DataoceanAI); CTC branch and ONNX conversion: k2-fsa/sherpa-onnx
- License: Apache-2.0;Copyright 2025 DataoceanAI
- Usage: Not shipped with the APK; after the user downloads the `dolphin-small-ctc-int8` voice pack, the model files are stored on the phone together with the full license text for on-device offline recognition.

## Whisper (offline recognition voice pack)

- Project: https://github.com/openai/whisper; ONNX conversion: k2-fsa/sherpa-onnx
- License: MIT;Copyright (c) 2022 OpenAI
- Usage: Not shipped with the APK; after the user downloads the `whisper-base-int8` or `whisper-small-int8` voice pack, the model files are stored on the phone together with this license for on-device offline recognition.

```
MIT License

Copyright (c) 2022 OpenAI

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Tailscale (tsnet) and its Go dependencies

- Project: https://github.com/tailscale/tailscale
- Version: tailscale.com v1.106.4 (dependency versions in `companions/tailscale/go.sum`)
- Copyright: Copyright (c) 2020 Tailscale Inc & contributors.
- License: BSD-3-Clause; the license texts of the Go standard library and each dependency module (BSD-3-Clause, MIT, Apache-2.0 and others) are all collected in
  `feature/about/src/main/assets/licenses/Tailscale.txt` (generated by `companions/tailscale/notices.py` from the built program).
- Usage: `companions/tailscale` is compiled into `libezerts.so` (arm64) and shipped with the APK; when "Use Tailscale" is chosen on the remote page, Ezer runs it as a child process
  and does not link it.

## models.dev

- Project: https://models.dev
- License: MIT
- Usage: The built-in model data (context, image input, tool calling, thinking) is generated from models.dev data, only filling fields missing from providers' model lists:
  - `core/src/main/resources/models/catalog.json` (generated by `tools/models/refresh-catalog.py`)

```
MIT License

Copyright (c) 2025 models.dev

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Lobe Icons

- Source: https://github.com/lobehub/lobe-icons (npm package `@lobehub/icons-static-svg` 1.107.0)
- License: MIT
- Usage: the logos of AI services in the lists of providers and of two search engines in the browser, converted to vector drawables (`logo_*.xml` in `design/src/main/res/drawable/`). The logos are trademarks of
  their owners and only tell the services apart; they do not mean that an owner endorses Ezer.

```
MIT License

Copyright (c) 2023 LobeHub

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## jsoup

- Project: https://jsoup.org/
- Artifact: `org.jsoup:jsoup:1.18.3`
- License: MIT
- Usage: Used as a library dependency, unmodified; when web_fetch fetches a page directly it parses the HTML into readable text
  (`core/src/main/kotlin/com/shlok/ezer/core/search/HtmlReader.kt`).
- License text:

```
The MIT License

Copyright (c) 2009-2025 Jonathan Hedley <https://jsoup.org/>

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions
of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO
THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS
IN THE SOFTWARE.
```

## Tesseract4Android

- Project: https://github.com/adaptech-cz/Tesseract4Android
- Artifact: `tesseract4android-4.9.0.aar` (JitPack, unmodified; placed in `app/libs/`, SHA-256 in `app/libs/README.md`)
- License: Apache-2.0; includes Tesseract OCR (Apache-2.0), Leptonica (BSD-2-Clause), libpng (libpng license), libjpeg (IJG license)

## ML Kit text recognition

- Project: https://developers.google.com/ml-kit/vision/text-recognition/v2
- License: ML Kit Terms of Service (https://developers.google.com/ml-kit/terms), not open source
- Artifacts: `com.google.mlkit:text-recognition:16.0.1`, `text-recognition-chinese:16.0.1`
- Usage: Reads text on the screen, on the device.

## tessdata_fast (uig)

- Project: https://github.com/tesseract-ocr/tessdata_fast
- Artifact: `uig.traineddata` (unmodified; placed in `device/src/main/assets/tessdata/`)
- License: Apache-2.0


## Dagger / Hilt

- Project: https://dagger.dev/hilt/
- Artifacts: `com.google.dagger:hilt-android:2.61`, `com.google.dagger:hilt-compiler:2.61` (build-time only)
- License: Apache-2.0
- Usage: Used as a library dependency, unmodified, for compile-time dependency injection via KSP.
