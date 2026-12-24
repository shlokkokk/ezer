#!/usr/bin/env bash
# Checks shared by CI and local runs: each CI job runs one section, locally run with no args for everything.
#   tools/check.sh            # everything
#   tools/check.sh core cli   # only these sections: core | cli | app | relay
# Needs: JDK 17 for core and app; app also needs the Android SDK and Go (the APK bundles the companions/tailscale binary); cli needs Python 3.10+; relay needs Go.
set -euo pipefail
cd "$(dirname "$0")/.."
PY="${PYTHON:-python3}"

core() {
  ./gradlew -p build-logic test --stacktrace
  ./gradlew :core:test --stacktrace
}

cli() {
  # cliTest runs cliContractTest first (calls the Python CLI in a real subprocess), then the unittests under companions/ezer/tests.
  ./gradlew :core:cliTest -PezerPython="$PY" --stacktrace
  "$PY" -m unittest discover -s tools/i18n -v
  "$PY" tools/i18n/translations.py check
  "$PY" tools/i18n/text_audit.py --check
  "$PY" -m unittest discover -s tools -p 'test_pull_logs.py' -v
  "$PY" -m unittest discover -s tools -p 'test_repo_paths.py' -v
  "$PY" -m unittest discover -s tools/voice-models -v
  "$PY" -m unittest discover -s plugins -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/mcp/tests -p 'test_*.py' -v
  "$PY" tools/mcp/build_catalog.py --check
  "$PY" -m unittest discover -s tools/sandbox -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/release -p 'test_*.py' -v
}

app-build() {
  (cd companions/tailscale && go vet ./... && go test ./...)
  # assembleDebug covers packaging paths unit tests cannot reach; device tests are compiled, not run.
  # No module names on the tests: every Android module runs its own.
  ./gradlew testDebugUnitTest :app:assembleDebug compileDebugAndroidTestKotlin --stacktrace
}

app-lint() {
  # Existing issues are frozen in each module's lint-baseline.xml; only new error-level issues fail.
  ./gradlew lintDebug --stacktrace
}

app-lint-main() {
  # Without test sources. Pull requests run this, main runs app-lint.
  ./gradlew lintDebug -PlintTests=false --stacktrace
}

app() {
  app-build
  app-lint
}

relay() {
  (cd companions/relay && go test ./...)
  # relayTest builds the real gateway with go build, then runs the full Kotlin -> gateway -> tunnel path on loopback.
  ./gradlew :core:relayTest --stacktrace
}

steps=("$@")
[ ${#steps[@]} -eq 0 ] && steps=(core cli app relay)
for s in "${steps[@]}"; do
  case "$s" in
    core|cli|app|app-build|app-lint|app-lint-main|relay) echo "== $s"; "$s" ;;
    *) echo "Unknown check section: $s (choose core, cli, app, app-build, app-lint, app-lint-main, relay)" >&2; exit 2 ;;
  esac
done
