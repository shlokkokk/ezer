# Live speech recognition: self-hosted service and Alibaba Cloud Model Studio (Bailian)

This document has two parts:

- **Deploying your own recognition service** (the "Deployment guide" link in settings opens this page): see "Deploying a self-hosted service" below.
- **Understanding or changing the app's implementation**: read from "Entry and configuration" onwards.

## Deploying a self-hosted service

The app has only one requirement for a self-hosted service: it speaks the WebSocket messages described in "Self-hosted service messages", and the phone can reach it (usually a machine with a GPU on the local network). No account or key is needed.

### Supported models

| Model | How to deploy |
|---|---|
| Fun-ASR-Nano (`FunAudioLLM/Fun-ASR-Nano-2512`) | Use the realtime server shipped in the Fun-ASR repository, ready out of the box |
| Qwen3-ASR (`Qwen/Qwen3-ASR-1.7B`) | There is no ready-made server with the same protocol; put your own front end in front of vLLM |

Both are configured the same way in the app: enter "host:port" on the Self-hosted tab and tap "Connect and use". The app does not distinguish which model is on the other side; the UI calls both "Qwen (self-hosted)".

### Fun-ASR-Nano

Start the server with serve_realtime_ws.py from the [Fun-ASR repository](https://github.com/FunAudioLLM/Fun-ASR), installing the environment as described in its docs/realtime_demo.md. The default port is 10095, and the app adds it automatically when only a host is entered.

### Qwen3-ASR + vLLM

Three steps: vLLM hosts the model, one change to the chat template, and a front end in front that speaks the app's messages. The parameters below were run on vLLM 0.25.1.

**Step 1: start the model**

```sh
vllm serve Qwen/Qwen3-ASR-1.7B --host 127.0.0.1 --port 10098 \
  --max-model-len 4096 --gpu-memory-utilization 0.2 --chat-template chat_template.jinja
```

- `--max-model-len`: defaults to 65536 when omitted, which fails to start with a small GPU memory share. 4096 holds about 5 minutes of audio (about 13 tokens per second), which is plenty for segments of up to 60 seconds.
- `--gpu-memory-utilization`: weights take about 4 GB of GPU memory and the rest is cache for concurrent requests; size it to the GPU.
- Listen on localhost only; the front end from step 3 is what is exposed.

**Step 2: let the chat template support "start the reply with…"**

`chat_template.jinja` is the model's own chat template (the content of chat_template.json in the weights directory) with two additions: in the loop that collects system text, also accumulate the text of assistant messages; and when there is a trailing assistant message, write it verbatim as the start of the reply without an end token.

```jinja
{%- elif m.role == "assistant" -%}
  {%- set ns.has_prefix = true -%}
  {%- set ns.prefix = ns.prefix + m.content -%}
{# …system and user parts as in the model's own template… #}
{%- if ns.has_prefix -%}
{{- "<|im_start|>assistant\n" + ns.prefix -}}
{%- elif add_generation_prompt -%}
{{- "<|im_start|>assistant\n" -}}
{%- endif -%}
```

With `"add_generation_prompt": false, "continue_final_message": true` in the request body and the opening text in the last assistant message, the response contains only the text that follows it.

**Step 3: write the front end**

The front end speaks the "Self-hosted service messages" to the app and calls vLLM's chat completions API (/v1/chat/completions, with the whole audio in one user message). It needs to:

1. **Segment**: cut speech segments with a streaming VAD. A segment goes into `sentences` only when it ends (a pause, `STOP`, or 60 seconds without a pause).
2. **Preview** (one `partial` about every second): resend the segment's audio up to now; drop the last ~5 tokens of the previous result and use the rest as the reply prefix so the model only continues; the first two previews of a segment have no prefix. This is the streaming approach of the model's official SDK, so earlier text does not flip back and forth. `partial_start_ms` stays at the segment start.
3. **Finalize**: after a segment ends, decode the whole segment again without a prefix and use that result.
4. **Language**: the model's reply starts with "language <name>" plus an `<asr_text>` marker, which must be removed; a language of None means nothing was heard and counts as empty. Let the model detect the language first, and only when it differs from the one given in `LANGUAGE:` decode again with the language marker in the prefix (forcing the language from the start turns silence into filler words).
5. **Hotwords**: put the `HOTWORDS:` words in the system message.
6. **Do not cut stutters**: a phrase repeated three times was really said and is kept; only the same short span repeated dozens of times counts as the model looping.
7. **Everything else per the protocol**: `START` can be repeated; `LANGUAGE:` and `HOTWORDS:` may arrive before or after `START`; a `STOP` without any audio only gets `stopped`; when the model service is unreachable, disconnect immediately instead of making the app wait for a timeout.

**Why not use an existing endpoint**

| Existing endpoint | Problems found in testing |
|---|---|
| vLLM's built-in realtime endpoint (/v1/realtime, with the model architecture switched to Qwen3ASRRealtimeGeneration) | Fixed 5-second segments decoded independently without context and no way to set the language: text only every 5 seconds, broken or duplicated characters at the seams, and roughly 30% errors on real read speech. The vLLM main branch was checked on 2026-11-18 and its segmentation and decoding had not changed. |
| vLLM's transcription endpoint (/v1/audio/transcriptions) | Cuts audio into 30-second pieces and joins them, adding extra punctuation at the joins. |
| The streaming API of the official qwen-asr package (streaming_transcribe and others) | An in-process Python API with no WebSocket and no segmentation. A thin adapter can connect it and the final result is accurate, but audio only grows, so speaking for a few minutes exceeds the context length and errors (with a 4096 context a 5-minute recording did not finish); with a fixed language silence turns into filler words; previews default to every 2 seconds; and the package (0.0.6) pins vLLM to 0.14.0. |

**Measurements**

Same recordings and same client, comparing the Fun-ASR-Nano realtime server with the Qwen3-ASR front end above (several clips each of clear reading, reading with filler words and multi-person chat, 30 to 50 seconds each):

| | Fun-ASR-Nano | Qwen3-ASR front end |
|---|---|---|
| Final result on clear reading | No errors | No errors |
| Preview lag behind audio | About 0.3 seconds | About 0.1 seconds |
| Preview rewriting earlier text | Up to a dozen or so times per segment | At most once per segment |

## Entry and configuration

Under Settings › Voice and calls › Voice input, the "Live transcription services" group has a "Qwen live speech recognition" row. Its settings page (`voice/voice/ui/LiveSpeechSetup.kt`) has two tabs side by side, "Self-hosted" and "Bailian Singapore", each with its own settings, and opens on the one in use (or last used) (`FunAsrTab.of`). Before it is configured, tapping the row opens the settings page; afterwards tapping the radio reuses the last choice (`SpeechSettings.lastLive`: the self-hosted address, or Bailian's model and workspace; if that choice no longer works the settings page opens), and "Settings" on the right opens it for changes. The second line of the row shows what is in use, such as "Self-hosted · 192.168.1.10:10095" or "Bailian Singapore · fun-asr-realtime".

- **Self-hosted**: the page states that Fun-ASR-Nano and Qwen3-ASR are supported, and the "Deployment guide" row opens this document (`FunAsrProtocol.DEPLOY_GUIDE`). Enter the service address. "host" or "host:port" alone is completed with `ws://`, a missing port becomes 10095 (the default of serve_realtime_ws.py in the Fun-ASR repository), `http(s)://` becomes `ws(s)://`, and addresses with credentials are rejected (`FunAsrProtocol.normalize`). The address is not a secret: it is stored in the choice JSON (`SpeechChoice.FunAsr`) and also kept separately (`SpeechSettings.funAsrUrl`) to prefill after switching away and back.
- **Bailian Singapore**: only the international region is supported; it stores its own key, last model and workspace ID. The key is encrypted with `KeyCipher` and never refilled; with a key already saved, leaving the field empty keeps it while only the model or workspace changes. Listed models are `fun-asr-realtime` (default), `paraformer-realtime-v2` and `qwen-audio-3.1-asr-flash-message`, and other models using the same run-task protocol can be typed in (letters, digits and `.-_` only). The workspace ID is optional: when given, the dedicated endpoint `wss://<workspace>.<region>.maas.aliyuncs.com/api-ws/v1/inference` is used (region segment `ap-southeast-1`, as the docs recommend); otherwise the general endpoint `dashscope-intl.aliyuncs.com` is used (still supported). The ID is trimmed and lowercased, gets the `llm-` prefix if missing (console IDs start with it), and only letters, digits and hyphens are accepted (it goes into a host name, `BailianProtocol.workspace`); the page shows the address that will be used. The choice JSON contains only the model, region and workspace ID (`SpeechChoice.Bailian`). Deleting a region's key turns off voice input if that region is in use.

Both tabs have a "Recognition language" group (`AsrLanguage`): Auto (default, not specified, the service decides), Chinese, English, Japanese, Cantonese and Korean, stored per tab in the choice JSON's `language` (unknown codes count as Auto rather than invalidating the whole choice). Which languages a self-hosted service recognizes depends on the model it runs (Fun-ASR-Nano covers Chinese, English, Japanese and Chinese dialects; the multilingual version and Qwen3-ASR cover more).

"Connect and use" on both tabs first tries a connection (`probeLiveAsr`): connect, send the opening message, and if the server replies "started" (address, authentication and model all accepted) it counts as working; it then sends the closing message and disconnects, and only then saves and selects. The probe sends no audio and incurs no recognition time, and does not wait for the server's closing reply to an empty recognition. On failure the page shows the reason (`SpeechOptions.probeFailure`: key rejected, the service refused the request (error code only), or unreachable), never the server's raw text.

## Live path

`SpeechChoice.FunAsr` / `SpeechChoice.Bailian` → `SpeechResolver` → `VoiceInput` (Bailian picks the key by region and the endpoint by workspace) → `LiveSpeech` (`voice/voice/LiveAsr.kt`). The chat input and the floating capsule share this entry, and where the text goes after release is the same as for other engines: in the input field it fills the field for the user to send, in the capsule it is sent directly to the item the capsule is on. So the `Final` handed over must be the full text the server finished, never an incomplete intermediate result.

- Both are "text control messages + binary PCM audio": `LiveAsrProtocol` only defines what to send at the start and end and how to read server messages (as `Started` / `Text(stable, tail)` / `Ended` / `None`, with server errors thrown as `LiveAsrError` carrying only the error code); connecting, uploading and waiting for the final result are in `LiveSpeech`.
- `LiveAsrTransport` is a standalone OkHttp WebSocket client: no redirects, no read timeout, binary replies read as UTF-8 text; a 401/403 handshake reports `ModelError.Auth`, 429 reports a rate limit, and everything else counts as network unreachable, never exposing the server's text. Request headers are only the ones given (`Authorization: Bearer <key>` for Bailian, none for self-hosted).
- `PcmRecorder(streaming = true)` produces 16 kHz mono PCM16 in 50 ms chunks, combined into 100 ms packets (little-endian). No audio is sent until the server replies "started"; audio recorded meanwhile stays in the recorder's queue (up to about 5 seconds). Bailian packets are spaced at least 50 ms apart (the official example sends one 100 ms packet in real time, and audio buffered before connecting catches up at double speed); self-hosted services are not throttled.
- Each `Text` replaces the whole text and is never appended; `stable` is settled sentences and `tail` is the sentence still changing, and the UI draws `Partial(stable, tail)`. When joining sentences a space is added only when both sides are Latin letters or digits (`joinAsr`).
- On release, recording stops, the remaining audio is sent (including a partial final packet), then the closing message, and `Final` is emitted only once the server says it ended; a disconnect, error or final result timeout (10 seconds) counts as failure, and intermediate results are never treated as final text. The handshake and opening each wait 10 seconds; the session as a whole has no limit (`SpeechSession.unlimited`): it can be held as long as needed, is not subject to the 60-second hold-to-talk cap and shows no countdown, and the recorder streams as it records without keeping the whole recording (`unbounded` in `PcmRecorder`). When there is a lot of text, the card drops earlier finished sentences so the latest text stays visible. For self-hosted services the final result is the server re-decoding the last segment (since the last pause), and the server outputs at most 512 tokens at once, so speaking for a long time without pausing may truncate that last segment; a pause of about 3 seconds splits sentences and avoids this. Cancelling closes events, recording and the connection, and late results never surface.

### Self-hosted service messages (`FunAsrProtocol`)

Text `START` → the server replies `{"event":"started"}`; while held, audio is sent and the server replies about every half second with the full text so far, `{"sentences":[{"text","start","end"}],"partial":"…","partial_start_ms","duration_ms","is_final":false}` (`sentences` are settled sentences cut by the VAD, `partial` is the sentence being spoken, and every message is complete). Text `STOP` → first the final result with `is_final` true (with `partial` merged into `sentences`), then `{"event":"stopped"}`, and the session ends on `stopped`. If no audio was sent the server gives no final result and replies `stopped` directly, treated as not heard (empty string).

When a recognition language is set, `LANGUAGE:<language name>` is sent before `START` (the language name the Fun-ASR server expects for Chinese, English, Japanese, Cantonese or Korean; the server inserts it into its transcription prompt), and the server replies `language_set`; nothing is sent for Auto. Acknowledgements such as `hotwords_set` and `language_set` do not change the text. Each hold-to-talk uses a new connection. The Fun-ASR server decodes serially, so several simultaneous users queue.

**Stitching previews of long sentences (`PartialStitch`)**

When a sentence is long and has no pause (the VAD has not cut it yet), the Fun-ASR server decodes `partial` from only the last 15 seconds (server parameter `--partial-window-sec`), so earlier text drops out of `partial` until the segment ends and goes into `sentences` as a whole. So when `partial_start_ms` grows while `sentences` does not change, the app stitches the `partial` messages into the full text so far:

1. Find where the start of the new message falls within the displayed text: compare only letters and digits, align the first 12 characters at each position, and take the best match, allowing a few rewritten characters; if fewer than half or fewer than 3 match, estimate by time proportion.
2. The first 8 characters of the overlap keep the displayed text (the start of the new message is the front of the window with earlier context cut off, so it is the most likely to be misdecoded or duplicated), switching to the new text only where both have two identical characters in a row, and never in the middle of an English word; if no match is found, the whole message replaces from the window start.
3. When the server puts the segment into `sentences`, the kept text is dropped and the server's sentences are used.

This only affects the preview while holding; the final text always uses the server's final result.

### Bailian messages (`BailianProtocol`)

After connecting, send `run-task` (`header.action/task_id/streaming=duplex`, `payload.task_group=audio, task=asr, function=recognition, model, parameters{format=pcm, sample_rate=16000}, input{}`, with a new 32-hex-digit task_id each time), and wait for `task-started` before sending audio. In `result-generated`, `payload.output.sentence` with the same `sentence_id` replaces that whole sentence; when `sentence_end` is true the sentence is settled, and late intermediate results with the same ID no longer change it; messages with `heartbeat` true are skipped. After the audio, send `finish-task` (same task_id) and wait for `task-finished` before ending; otherwise the last sentence is lost. `task-failed` only takes `error_code`, and authentication or billing errors (InvalidApiKey, AccessDenied, Arrearage and so on) are reported as a rejected key. The Qwen dictation message models (`qwen-audio-*`) give no intermediate results by default, so `intermediate_result_enabled=true` is added at the start for them; this is the only place that distinguishes by model name (without it text does not appear while speaking). When a recognition language is set, `parameters.language_hints` carries a single language code (zh, en, ja, yue, ko; fun-asr-realtime only honors the first); nothing is passed for Auto.

## Verification and limits

`FunAsrProtocolTest`, `PartialStitchTest`, `BailianProtocolTest`, `LiveSpeechTest`, `LiveAsrTransportTest` and `LiveSpeechSettingsTest` cover: message samples for both (self-hosted samples come from real server replies, including all replies for a 40-plus-second utterance without pauses in `voice/src/test/resources/voice/funasr-long-utterance.jsonl`, where every preview with punctuation removed is a prefix of the final result), address normalization, no audio before confirmation, whole-message replacement, the trailing packet, `Final` only after the end event, disconnect and timeout failures, cancellation, probing, request headers, handshake rejection without server text, encrypted key storage and deletion, reading and writing choices with bad data falling back to Auto, the "Deployment guide" pointing to this document in the repository, and the settings page wording. WebSocket tests only connect to a local MockWebServer.

```sh
./gradlew :app:testDebugUnitTest --tests 'com.shlok.ezer.voice.*'
```

Verified on a device before the fork: self-hosted (a Fun-ASR-Nano realtime server on the LAN) shows text while holding to talk and fills the input after release; the Bailian Singapore endpoint has not been verified yet. Bailian pricing, latency and accuracy depend on the actual account.

## References

Checked 2026-11-07:

- [Fun-ASR repository](https://github.com/FunAudioLLM/Fun-ASR) (serve_realtime_ws.py, docs/realtime_demo.md)
- [Qwen3-ASR repository](https://github.com/QwenLM/Qwen3-ASR) (streaming example examples/example_qwen3_asr_vllm_streaming.py; checked 2026-11-18)
- Alibaba Cloud Model Studio docs: [real-time speech recognition](https://help.aliyun.com/zh/model-studio/real-time-speech-recognition-user-guide), [Fun-ASR real-time WebSocket API](https://help.aliyun.com/zh/model-studio/fun-asr-realtime-websocket-api)
