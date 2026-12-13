#!/bin/bash
ROOT=/Users/guo/agent-tools/mc-t470u/MinecraftBotMod
cd "$ROOT" || exit 1
L=codex_logs
P=t504u_hosted_foreman_pause
{
  echo "started=$(date '+%F %T %z')"
  echo "branch=$(git branch --show-current)"
  echo "base=$(git rev-parse HEAD)"
  echo "model=gpt-6.3-astra"
} > "$L/${P}_START.txt"
echo $$ > "$L/${P}_exec.pid"
export JAVA_HOME=/tmp/t470u-java17/jdk-17.0.21.1+2/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
rm -f "$ROOT/t504u-hosted-foreman-pause.done" "$ROOT/t504u-hosted-foreman-pause.blocked"
codex exec -m gpt-6.3-astra -s danger-full-access -c 'approval_policy="never"' -C "$ROOT" \
  -o "$L/${P}_last_message.txt" \
  - < "$L/${P}_prompt.md" \
  > "$L/${P}_exec.out" 2> "$L/${P}_exec.err"
rc=$?
{
  echo "EXIT=$rc"
  date '+%F %T %z'
  if [ -f "$ROOT/t504u-hosted-foreman-pause.done" ]; then echo MARKER_PRESENT; else echo MARKER_MISSING; fi
  if [ -f "$ROOT/t504u-hosted-foreman-pause.blocked" ]; then echo BLOCKED_PRESENT; fi
  echo "HEAD=$(git rev-parse HEAD)"
} > "$L/${P}_exec_exit.txt"
thread=$(grep -Eo '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}' "$L/${P}_exec.out" "$L/${P}_exec.err" 2>/dev/null | head -1 || true)
if [ -n "$thread" ]; then
  echo "$thread" > "$L/${P}_thread.txt"
  codex resume --include-non-interactive "$thread" -C "$ROOT" <<'EOR' >"$L/${P}_resume_gui.out" 2>"$L/${P}_resume_gui.err" || true
Reply with only: GUI resume ack. Do not edit files.
EOR
fi
exit $rc
