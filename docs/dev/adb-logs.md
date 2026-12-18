# Reading full run logs from a USB-connected phone

`./gradlew :app:assembleLogs` builds the local inspection package `app-logs.apk`, shown as **Ezer Logs** with package name `com.shlok.ezer.logs`. It uses the local debug signature and installs next to the regular Ezer without touching that app's conversations, keys or settings.

This build enables Android `debuggable`, so a computer authorized for USB debugging can read the app's private directory through `adb run-as`; it does not change access to any other app. Detailed traces are on by default and can be turned off in Ezer's settings. After a run ends, the existing debug build logic also mirrors `run.json`, `events.jsonl` and screenshots to the external files directory `runs/`.

After installing and configuring a model and the phone helper, run a task once, then pull the records:

```sh
adb -s SERIAL install -r app/build/outputs/apk/logs/app-logs.apk
adb -s SERIAL shell run-as com.shlok.ezer.logs ls files/runs
python3 tools/pull-logs.py --device SERIAL --output ezer-logs.tar
```

Use `--adb /absolute/path/to/adb` for an adb that is not on `PATH`. The archive contains only `files/runs` (summary, tool arguments and results, screenshots) and `no_backup/harness-traces` (recorded detailed traces); it never exports model keys or the whole app data. Export after the task finishes to get a consistent record. Traces keep the existing redaction, length limits and storage quota and never include the model's hidden reasoning; requests and responses that were not recorded before the run cannot be recovered afterwards.

The release build and this local package have different signatures, so one cannot be installed over the other, and this package cannot read old tasks from the release build's private directory. Debug flags, trace defaults and package names of other build types keep their existing configuration.
