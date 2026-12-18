# Page Translate: configuring the endpoint

The plugin ships with no keys. Translation goes through **your own OpenAI-compatible endpoint**, set with three environment variables:

| Variable | Required | Meaning | Example |
|---|---|---|---|
| `EZER_TRANSLATE_BASE` | Yes | Full chat/completions URL | `https://api.openai.com/v1/chat/completions` |
| `EZER_TRANSLATE_KEY` | Yes | API key for that service | `sk-xxxx` |
| `EZER_TRANSLATE_MODEL` | Yes | Model name (must work at that URL) | `gpt-4o-mini` |

## Setting them in Ezer

1. Open Settings > Environment variables.
2. Add the three variables above with their values exactly as given.
3. **Restart Ezer once** so the app process picks up the new environment.
4. Open a page in another language in the browser and tell Ezer "translate this page". It calls `translate` first to check the endpoint, then does the work.

## Works without configuration

When `EZER_TRANSLATE_BASE` is empty, `translate` does not fail. It splits the text at natural boundaries into numbered segments
and returns them with `mode: segments`, and Ezer translates them with the chat's current main model. The differences:

- It uses the model you already chat with, so **the page text passes through the conversation** (to your usual model provider);
- Long pages are slower;
- Quality depends on the current main model.

If you do not want page text to leave your chosen endpoint, set the three variables.

## Common services

| Service | BASE | MODEL |
|---|---|---|
| OpenAI | `https://api.openai.com/v1/chat/completions` | `gpt-4o-mini` |
| DeepSeek | `https://api.deepseek.com/chat/completions` | `deepseek-chat` |
| Qwen (Alibaba Cloud, compatible mode) | `https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions` | `qwen-plus` |
| OpenRouter | `https://openrouter.ai/api/v1/chat/completions` | `google/gemini-2.5-flash` |
| Local Ollama | `http://127.0.0.1:11434/v1/chat/completions` | `qwen2.5` |

## When something fails

Check the `error` field returned by `translate`:

- `api_failed` with a `message` containing the HTTP status and the server's response: usually an invalid key, a wrong model name or no balance;
- `too_long`: more than 40 segments at once; read the page in parts with the `offset` of `web_read_page` and translate in two passes;
- `empty_text`: no text was passed in;
- `mode: segments`: see "Works without configuration" above.

## Privacy

Once configured, **the text being translated** is sent to the endpoint you chose. The full page never enters the Ezer conversation history
and is never sent to Ezer's main model.
