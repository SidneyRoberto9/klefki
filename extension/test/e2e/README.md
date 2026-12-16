# End-to-end test (real Chromium on `sid`)

The browser runs only on `sid`; the relay runs here. After `npm run build`, from `extension/`:

```bash
test/e2e/run.sh
```

It picks free ports (relay here, tunnel port on sid, page servers on sid), finds a `playwright-core` with an installed
Chromium under `~/.npm/_npx` on sid, runs `e2e.spec.mjs` over an `ssh -R` tunnel, and on any exit (also Ctrl-C or a
failure) kills the relay, the tunnel and leftover remote processes and removes the remote temp dir. Set `SHOTS_OUT=<dir>` to copy the popup
captures back here before the cleanup.
