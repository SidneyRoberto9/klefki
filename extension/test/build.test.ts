import { test } from "node:test";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readdirSync, readFileSync, statSync } from "node:fs";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("..", import.meta.url));

test("the build ships the fonts as WOFF2 and the CSS asks for them", () => {
  execFileSync(process.execPath, ["scripts/build.mjs"], { cwd: root, stdio: "pipe" });
  for (const target of ["chrome", "firefox"]) {
    const fonts = readdirSync(`${root}dist/${target}/fonts`);
    assert.deepEqual(fonts.filter((f) => f.endsWith(".woff2")).sort(), ["JetBrainsMono-Regular.woff2", "JetBrainsMono-SemiBold.woff2"]);
    assert.equal(fonts.some((f) => f.endsWith(".ttf")), false);
    for (const f of fonts.filter((f) => f.endsWith(".woff2"))) {
      const file = readFileSync(`${root}dist/${target}/fonts/${f}`);
      assert.equal(file.subarray(0, 4).toString("latin1"), "wOF2");
      assert.ok(statSync(`${root}dist/${target}/fonts/${f}`).size < 150_000);
    }
    const css = readFileSync(`${root}dist/${target}/ui.css`, "utf8");
    assert.match(css, /JetBrainsMono-Regular\.woff2"\) format\("woff2"\)/);
    assert.doesNotMatch(css, /\.ttf/);
  }
});
