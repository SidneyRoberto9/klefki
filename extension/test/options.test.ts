import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parseHTML } from "linkedom";

const { document, window } = parseHTML(readFileSync(new URL("../src/options/options.html", import.meta.url), "utf8"));
const sent: { type: string }[] = [];
let sure = false;
let device: string | null = "Pixel 8";
const legacy = true; // paired by an app before v0.5.0 (protocol v1)
Object.assign(globalThis, {
  document,
  window,
  confirm: () => sure,
  chrome: {
    runtime: {
      getManifest: () => ({ version: "9.8.7" }),
      sendMessage: async (m: { type: string; url?: string }) => {
        sent.push(m);
        if (m.type === "unpair") device = null;
        if (m.type === "state") return { device, legacy, relay: "https://relay.test" };
        if (m.type === "relay:set") return { ok: true, relay: m.url };
      },
    },
  },
});
await import("../src/options/options.ts");
const $ = (id: string) => document.getElementById(id)!;
const settle = () => new Promise((r) => setTimeout(r, 20));
await settle();

test("a v1 pairing is listed as having no confirmation code", () => {
  assert.equal($("paired").textContent, "Pixel 8, pareado sem código de confirmação");
});

test("the paired device is the phone, and the version in use is shown", () => {
  assert.equal(document.querySelector("section h2")!.textContent, "Celular pareado");
  assert.match($("version").textContent ?? "", /9\.8\.7/);
});

test("the relay input is described by its message, which is an alert; a bad address marks it invalid", async () => {
  assert.equal($("relay").getAttribute("aria-describedby"), "relay-msg");
  assert.equal($("relay-msg").getAttribute("role"), "alert");
  ($("relay") as HTMLInputElement).value = "http://not-https.example";
  $("relay-form").dispatchEvent(new window.Event("submit"));
  await settle();
  assert.match($("relay-msg").textContent ?? "", /https/);
  assert.equal($("relay").getAttribute("aria-invalid"), "true");
  ($("relay") as HTMLInputElement).value = "https://ok.example";
  $("relay-form").dispatchEvent(new window.Event("submit"));
  await settle();
  assert.equal($("relay").getAttribute("aria-invalid"), null);
});

test("forgetting the pairing asks first and says where it is revoked", async () => {
  assert.match(document.body.textContent ?? "", /Ajustes › Computadores pareados/);
  sent.length = 0;
  sure = false;
  $("forget").click();
  await settle();
  assert.equal(sent.filter((m) => m.type === "unpair").length, 0);
  sure = true;
  $("forget").click();
  await settle();
  assert.equal(sent.filter((m) => m.type === "unpair").length, 1);
});

test("with nothing paired the unpair note and the button are gone", () => {
  assert.equal($("unpair-note").textContent, "");
  assert.equal($("forget").hidden, true);
});
