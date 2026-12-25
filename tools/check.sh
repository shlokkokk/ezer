#!/usr/bin/env bash
# Checks shared by CI and local runs: each CI job runs one section, locally run with no args for everything.
#   tools/check.sh            # everything
#   tools/check.sh core cli   # only these sections: core | cli | app | relay
# Needs: JDK 17 for core and app; app also needs the Android SDK and Go (the APK bundles the companions/tailscale binary); cli needs Python 3.10+; relay needs Go.
set -euo pipefail
cd "$(dirname "$0")/.."
PY="${PYTHON:-python3}"

core-build-logic() { ./gradlew -p build-logic test --stacktrace; }
core-tests() { ./gradlew :core:test --stacktrace; }
core() {
  core-build-logic
  core-tests
}

cli() {
  # cliTest runs cliContractTest first (calls the Python CLI in a real subprocess), then the unittests under companions/ezer/tests.
  ./gradlew :core:cliTest -PezerPython="$PY" --stacktrace
  "$PY" -m unittest discover -s tools/i18n -v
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

# CI spreads the Android modules over several machines. "rest" is every module that no list names, so a new module is never missed.
BASE=(platform contracts design data device voice task)
SCREENS=(app feature:chat feature:settings feature:calls feature:task feature:voice feature:tools feature:setup)
modules() { local task=$1 m; shift; for m in "$@"; do echo ":$m:$task"; done; }
without() { local m; for m in $(modules "$@"); do echo "-x $m"; done; }

tailscale() { (cd companions/tailscale && go vet ./... && go test ./...); }
unit-tests() { ./gradlew "$@" --stacktrace; }
app-tests-screens() { unit-tests $(modules testDebugUnitTest "${SCREENS[@]}"); }
app-tests-rest() {
  tailscale
  unit-tests testDebugUnitTest $(without testDebugUnitTest "${SCREENS[@]}")
}
app-tests() {
  tailscale
  # No module names: every Android module runs its own tests.
  unit-tests testDebugUnitTest
}

app-package() {
  # assembleDebug covers packaging paths unit tests cannot reach; device tests are compiled, not run.
  ./gradlew :app:assembleDebug compileDebugAndroidTestKotlin --stacktrace
}

# Existing issues are frozen in each module's lint-baseline.xml; only new error-level issues fail.
# LINT_TESTS=false leaves out test sources. Pull requests do that, main and local runs lint everything.
lint() { ./gradlew "$@" -PlintTests="${LINT_TESTS:-true}" --stacktrace; }
app-lint-base() { lint $(modules lintDebug "${BASE[@]}"); }
app-lint-screens() { lint $(modules lintDebug "${SCREENS[@]}"); }
app-lint-rest() { lint lintDebug $(without lintDebug "${BASE[@]}" "${SCREENS[@]}"); }
app-lint() { lint lintDebug; }

app() {
  app-tests
  app-package
  app-lint
}

relay() {
  (cd companions/relay && go test ./...)
  # relayTest builds the real gateway with go build, then runs the full Kotlin -> gateway -> tunnel path on loopback.
  ./gradlew :core:relayTest --stacktrace
}

steps=("$@")
[ ${#steps[@]} -eq 0 ] && steps=(core cli app relay)
parts="core core-build-logic core-tests cli app app-tests app-tests-screens app-tests-rest app-package app-lint app-lint-base app-lint-screens app-lint-rest relay"
for s in "${steps[@]}"; do
  case " $parts " in
    *" $s "*) echo "== $s"; "$s" ;;
    *) echo "Unknown check section: $s (choose from: $parts)" >&2; exit 2 ;;
  esac
done
