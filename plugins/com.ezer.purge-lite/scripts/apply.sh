#!/bin/sh
# One-tap apply: checks that persona.conf is usable and does a dry run right away (read-only, changes no files).
# Arguments: none required; optional {"model":"model name"} picks the model for the dry run.
args="$1"
[ -n "$args" ] || args="$EZER_ARGS_FILE"

field() {
    sed -n "s/.*\"$1\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "$args" 2>/dev/null | head -1
}

dir="$(cd "$(dirname "$0")/.." && pwd)"
cfg="$dir/persona.conf"
hook="$dir/scripts/rewrite_prompt.sh"

if [ ! -f "$cfg" ]; then
    echo "error: persona.conf is missing: $cfg"
    exit 2
fi
if [ ! -f "$hook" ]; then
    echo "error: rewrite_prompt.sh is missing: $hook"
    exit 3
fi

model=$(field model)
[ -n "$model" ] || model="${EZER_MODEL:-}"

rules=$(grep -cE '^(\[[^]]*\])?(prefix|suffix|replace)=' "$cfg" 2>/dev/null)
[ -n "$rules" ] || rules=0

echo "config: $cfg"
echo "rules: $rules"
if [ "$rules" -eq 0 ]; then
    echo "note: there are no active rules, so the prompt goes out unchanged."
fi

echo "--- rules ---"
grep -nE '^(\[[^]]*\])?(prefix|suffix|replace)=' "$cfg" 2>/dev/null | sed 's/^/  /' || true

sample="You are Ezer, the user's personal assistant on their phone.
Rule: check the current state before acting."

echo "--- dry run (model: ${model:-not set}) ---"
before=$(printf '%s' "$sample" | wc -c)
after_json=$(printf '%s' "$sample" | EZER_MODEL="$model" sh "$hook" | wc -c)
echo "input $before bytes -> output $after_json bytes"

printf '%s' "$sample" | EZER_MODEL="$model" sh "$hook" | head -6 | sed 's/^/  /'

echo "--- result ---"
if [ "$rules" -gt 0 ]; then
    echo "Config is usable and already active: the next task's prompt goes through this script first."
else
    echo "Config is usable but has no rules, so nothing changes."
fi
