# Texts and languages

Every module keeps its English texts in `strings/en.yaml`; the build turns them into Kotlin (`S.chat.send`). How to write one is described in [ui.md](../../docs/dev/ui.md).

## Texts nobody shows

`python3 tools/i18n/text_audit.py --check` fails when no code uses a text.

## Language packs

Users translate the app on the phone with their own model, or add a file, under Settings, Language. A pack that comes with the app is the same file in `app/src/main/assets/languages/<tag>.json`:

```sh
export EZER_TRANSLATE_KEY=...
./gradlew translate -Planguage=hi -Purl=https://example.com/v1 -Pmodel=some-model
```

The command saves after each request and a second run asks only for what is missing or was made for an English text that has changed. Then:

1. Read the lines of the texts marked `critical: true` yourself. They speak of deleting, money and access. The app shows the English below them.
2. Add the language to `app/src/main/res/xml/locales_config.xml`.
3. Run `./gradlew :core:repoTest`. `LanguagePacksInRepoTest` checks every line the way the app does and prints how many texts are still English.

## Test language

`./gradlew translate -Planguage=qps` needs no model. It writes `core/build/languages/qps.json`: English with accents, a third longer, in brackets. Add it on a phone under Settings, Language. A word without accents is not in a `strings/en.yaml`, and a missing bracket was cut off.
