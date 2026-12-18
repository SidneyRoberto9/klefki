import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const manifest = JSON.parse(readFileSync(new URL("../manifest.base.json", import.meta.url), "utf8"));

test("the content script is injected only into http and https pages, never file:", () => {
  assert.deepEqual(manifest.content_scripts[0].matches, ["http://*/*", "https://*/*"]);
});

test("extension pages carry an explicit CSP that allows no scripts or objects from elsewhere", () => {
  const csp = manifest.content_security_policy.extension_pages as string;
  assert.match(csp, /default-src 'self'/);
  assert.match(csp, /object-src 'none'/);
  assert.match(csp, /base-uri 'none'/);
  assert.doesNotMatch(csp, /unsafe-/);
});
