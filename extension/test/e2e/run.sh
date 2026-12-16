#!/usr/bin/env bash
# Runs the e2e on `sid` (browser) against a local relay. Cleans up on any exit. Usage (from anywhere): extension/test/e2e/run.sh
set -euo pipefail
cd "$(dirname "$0")/../.."
SID_NODE='$HOME/.nvm/versions/node/v24.13.0/bin'
FREE='const s=require("net").createServer().listen(0,"127.0.0.1",()=>{console.log(s.address().port);s.close()})'

[ -f dist/chrome/manifest.json ] || { echo "run npm run build first" >&2; exit 2; }
RELAY_PID=""; SSH_PID=""; D=""
cleanup() {
  [ -n "$SSH_PID" ] && kill "$SSH_PID" 2>/dev/null || true
  [ -n "$RELAY_PID" ] && kill "$RELAY_PID" 2>/dev/null || true
  if [ -n "$D" ]; then
    pat="[${D:0:1}]${D:1}" # bracket trick: the pkill below must not match its own command line
    ssh sid "pkill -f '$pat'" >/dev/null 2>&1 || true
    ssh sid "rm -rf '$D'" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM

LOCAL_PORT=$(node -e "$FREE")
REMOTE_PORT=$(ssh sid "export PATH=$SID_NODE:\$PATH; node -e '$FREE'")
PORT=$LOCAL_PORT node ../relay/server.mjs >/dev/null 2>&1 &
RELAY_PID=$!
for _ in $(seq 20); do curl -fs "localhost:$LOCAL_PORT/healthz" >/dev/null && break; sleep 0.25; done
curl -fs "localhost:$LOCAL_PORT/healthz" >/dev/null || { echo "relay did not start" >&2; exit 1; }

D=$(ssh sid mktemp -d)
tar -c dist/chrome src/protocol.ts test/e2e | ssh sid "tar -x -C '$D'"

ssh -o ExitOnForwardFailure=yes -R "$REMOTE_PORT:localhost:$LOCAL_PORT" sid "cd '$D' && \
  export PATH=$SID_NODE:\$PATH XDG_RUNTIME_DIR=/run/user/1000 WAYLAND_DISPLAY=wayland-0 DISPLAY=:0 XDG_SESSION_TYPE=wayland && \
  PW_CORE= && \
  for d in \$HOME/.npm/_npx/*/node_modules/playwright-core; do \
    exe=\$(node -e 'console.log(require(process.argv[1]).chromium.executablePath())' \"\$d\" 2>/dev/null) && [ -x \"\$exe\" ] && PW_CORE=\$d && break; \
  done; \
  [ -n \"\$PW_CORE\" ] || { echo 'no playwright-core with an installed Chromium under ~/.npm/_npx' >&2; exit 2; }; \
  echo \"playwright-core: \$PW_CORE\"; \
  PW_CORE=\$PW_CORE RELAY=http://localhost:$REMOTE_PORT SHOTS='$D/shots' E2E_TMP='$D' node test/e2e/e2e.spec.mjs" &
SSH_PID=$!
STATUS=0
wait "$SSH_PID" || STATUS=$?
SSH_PID=""
if [ -n "${SHOTS_OUT:-}" ]; then mkdir -p "$SHOTS_OUT" && scp -q "sid:$D/shots/*.png" "$SHOTS_OUT"/ || true; fi
exit "$STATUS"
