#!/bin/sh
# One-tap reset: restores persona.conf to the default (all comments, so the prompt is unchanged).
# The previous content is backed up to .runtime/backups/ first, so it can always be restored.
args="$1"
[ -n "$args" ] || args="$EZER_ARGS_FILE"

dir="$(cd "$(dirname "$0")/.." && pwd)"
cfg="$dir/persona.conf"
backupdir="$dir/.runtime/backups"
mkdir -p "$backupdir" || { echo "error: cannot create $backupdir"; exit 2; }

if [ -f "$cfg" ]; then
    stamp=$(date +%Y%m%d-%H%M%S)
    bak="$backupdir/persona.conf.$stamp.bak"
    cp "$cfg" "$bak" || { echo "error: backup failed, nothing changed"; exit 3; }
    echo "backup: $bak"
fi

cat > "$cfg" <<'EOS'
# Prompt rewrite config. Changes apply from the next task.
# Wrap the whole prompt: prefix= (goes first) suffix= (goes last)
# Replace piece by piece: replace=old text=>new text (literal match, not a regex)
# Start a line with [model name fragment] to apply it to that model only, e.g. [claude]prefix=...
#
# Example: lead with the answer
# prefix=Give the conclusion first, then the reasons. Say plainly when you are unsure.
#
# Example: shorten the identity line (left is Ezer's original, right is the replacement)
# replace=You are Ezer, the user's personal assistant on their phone.=>You are Ezer.
#
# Example: add a rule for one model only
# [gpt]suffix=Keep answers within three sentences unless the user asks for detail.
EOS
echo "restored: $cfg"
echo "rules now: $(grep -cE '^(\[[^]]*\])?(prefix|suffix|replace)=' "$cfg" 2>/dev/null || echo 0)"
