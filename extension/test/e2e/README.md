# End-to-end test (real Chromium on `sid`)

Browser runs only on `sid`; relay runs here. Run from `extension/` on sid-pc after `npm run build`.

```bash
PORT=18080 node ../relay/server.mjs &                      # relay (RELAY_PID=$!)
D=$(ssh sid mktemp -d)
tar -c dist/chrome src/protocol.ts test/e2e | ssh sid "tar -x -C $D"
ssh -o ExitOnForwardFailure=yes -R 28790:localhost:18080 sid "cd $D && \
  export PATH=\$HOME/.nvm/versions/node/v24.13.0/bin:\$PATH \
    XDG_RUNTIME_DIR=/run/user/1000 WAYLAND_DISPLAY=wayland-0 DISPLAY=:0 XDG_SESSION_TYPE=wayland \
    PW_CORE=\$HOME/.npm/_npx/6bcb61ec6d5aea22/node_modules/playwright-core \
    RELAY=http://localhost:28790 SHOTS=$D/shots BASE=28781 && node test/e2e/e2e.spec.mjs"
ssh sid "rm -rf $D"; kill %1                               # cleanup
```

`28790` (remote tunnel port) and `BASE..BASE+2` (page servers, started by the spec on sid) must be free on sid; never 5173.
`PW_CORE` is any `playwright-core` >= 1.63 under `~/.npm/_npx/*/node_modules` on sid. Screenshots land in `$SHOTS`.
