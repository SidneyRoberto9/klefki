import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parseHTML } from "linkedom";

// The popup is a script that draws into the page it is loaded in: run it once against a linkedom page and a fake chrome,
// then feed it one snapshot per test through the port ping the service worker uses.
const { document, window, DOMParser } = parseHTML(readFileSync(new URL("../src/popup/popup.html", import.meta.url), "utf8"));
const sent: { type: string }[] = [];
const focused: string[] = [];

let ping: () => void = () => {};
let snapshot: Record<string, unknown>;
const base = {
  state: "unpaired", device: null, pairedAt: null, site: null, deadline: null, pairUri: null, pairExpiresAt: null, sas: null, confirmed: false, peer: null, legacy: false,
  relay: "https://relay.test", tabId: null, moved: false,
};
snapshot = { ...base };
(window.HTMLElement.prototype as { focus?: () => void }).focus = function (this: Element) {
  focused.push(this.textContent ?? "");
};
Object.assign(globalThis, {
  document,
  window,
  DOMParser,
  chrome: {
    runtime: {
      sendMessage: async (m: { type: string }) => (sent.push(m), m.type === "state" ? snapshot : undefined),
      connect: () => ({ onMessage: { addListener: (f: () => void) => (ping = f) }, onDisconnect: { addListener: () => {} } }),
      openOptionsPage: () => {},
    },
    tabs: { query: async () => [{ id: 1, url: "https://github.com/login" }] },
  },
});
await import("../src/popup/popup.ts");

const show = async (s: Record<string, unknown>) => {
  snapshot = { ...base, ...s };
  focused.length = 0;
  sent.length = 0;
  ping();
  await new Promise((r) => setTimeout(r, 20));
};
const body = () => document.getElementById("body")!;
const text = () => body().textContent ?? "";
const button = (label: string) => [...document.querySelectorAll("button")].find((b) => b.textContent === label) as HTMLButtonElement | undefined;
const click = async (b: HTMLButtonElement | undefined) => {
  assert.ok(b, "button not found");
  b.click();
  await new Promise((r) => setTimeout(r, 20));
};

test("a state change is announced through a status region; the 250 ms countdown is in no live region", async () => {
  const status = document.getElementById("status")!;
  assert.equal(status.getAttribute("role"), "status");
  assert.equal(body().getAttribute("aria-live"), null);
  await show({ state: "waiting", site: "github.com", deadline: Date.now() + 60_000 });
  assert.match(status.textContent ?? "", /Abra o Klefki no celular/);
  assert.doesNotMatch(status.textContent ?? "", /\d+ s/, "the countdown is not announced");
  assert.ok(body().querySelector(".timer"), "the countdown is still drawn");
  assert.ok(!document.querySelector("[aria-live]"), "nothing that holds the countdown is a live region");
  await show({ state: "expired", site: "github.com" }); // also stops the countdown interval
  assert.match(status.textContent ?? "", /Pedido expirou/);
});

test("after pairing the popup says who it is paired with and offers to undo it", async () => {
  await show({ state: "idle", device: "Pixel 8", pairedAt: Date.now() });
  assert.match(text(), /Pareado com Pixel 8/);
  assert.match(text(), /Não foi você\?/);
});

test("unpairing asks first and explains that the phone is where the pairing is revoked", async () => {
  await show({ state: "idle", device: "Pixel 8", pairedAt: Date.now() - 3_600_000 });
  assert.doesNotMatch(text(), /Não foi você\?/, "the notice is for a fresh pairing only");
  await click(button("Desparear"));
  assert.equal(sent.filter((m) => m.type === "unpair").length, 0);
  assert.match(text(), /Ajustes › Computadores pareados/);
  await click(button("Voltar"));
  assert.match(text(), /Nenhum pedido aberto/);
  assert.equal(focused.at(-1), "Desparear", "the focus the replaced Voltar took with it goes back to the button that opened the question");
  assert.equal(sent.filter((m) => m.type === "unpair").length, 0);
  await click(button("Desparear"));
  await click(button("Desparear"));
  assert.equal(sent.filter((m) => m.type === "unpair").length, 1);
});

test("the fresh-pairing notice leads to the same confirmation", async () => {
  await show({ state: "idle", device: "Pixel 8", pairedAt: Date.now() });
  const link = [...document.querySelectorAll(".sub button")].find((b) => b.textContent === "Desparear") as HTMLButtonElement;
  await click(link);
  assert.match(text(), /Ajustes › Computadores pareados/);
  assert.equal(sent.filter((m) => m.type === "unpair").length, 0);
});

test("nomatch does not call a legitimate site a scam", async () => {
  await show({ state: "nomatch", site: "github.com" });
  assert.match(text(), /chega por SMS ou e-mail, ignore/);
});

test("the QR has a text alternative", async () => {
  await show({ state: "pairing", pairUri: "klefki://pair?c=x", pairExpiresAt: Date.now() + 120_000 });
  const qr = document.querySelector(".qr")!;
  assert.equal(qr.getAttribute("role"), "img");
  assert.match(qr.getAttribute("aria-label") ?? "", /QR de pareamento/);
});

test("a state that needs an action moves focus to its first button; a passive one does not", async () => {
  await show({ state: "expired", site: "github.com" });
  assert.deepEqual(focused, ["Pedir de novo"]);
  await show({ state: "idle", device: "Pixel 8", pairedAt: Date.now() - 3_600_000 });
  assert.deepEqual(focused, []);
});

test("v2: the phone's code is shown in two groups of three, and confirmed here with a click", async () => {
  await show({ state: "confirm", sas: "451140" });
  assert.match(text(), /Confira se o código no celular é o mesmo/);
  assert.equal(body().querySelector(".sas")?.textContent, "451 140");
  assert.deepEqual(focused, ["Os códigos são iguais"]);
  await click(button("Os códigos são iguais"));
  assert.ok(sent.some((m) => m.type === "pair:confirm"));
  await show({ state: "confirm", sas: "451140", confirmed: true });
  assert.equal(button("Os códigos são iguais"), undefined);
  assert.match(document.getElementById("status")!.textContent ?? "", /Confirme também no celular/);
  await click(button("Cancelar"));
  assert.ok(sent.some((m) => m.type === "pair:cancel"));
});

test("v1: a reply without a code asks first, with a warning, before pairing", async () => {
  await show({ state: "confirm", sas: null, peer: "Galaxy", legacy: true });
  assert.match(text(), /Parear com Galaxy\?/);
  assert.match(text(), /não tem código de confirmação/);
  assert.equal(body().querySelector(".sas"), null);
  assert.deepEqual(focused, ["Parear mesmo assim"]);
  await click(button("Parear mesmo assim"));
  assert.ok(sent.some((m) => m.type === "pair:confirm"));
  await click(button("Cancelar"));
  assert.ok(sent.some((m) => m.type === "pair:cancel"));
});

test("a v1 pairing warns that it has no confirmation code", async () => {
  await show({ state: "idle", device: "Pixel 8", pairedAt: Date.now(), legacy: true });
  assert.match(text(), /sem código de confirmação/);
  assert.match(text(), /Atualize o Klefki no celular/);
  await show({ state: "idle", device: "Pixel 8", pairedAt: Date.now(), legacy: false });
  assert.doesNotMatch(text(), /sem código de confirmação/);
});

test("v2: a pairing removed on the phone says so and offers to pair again", async () => {
  await show({ state: "revoked" });
  assert.match(text(), /O pareamento foi removido no celular/);
  assert.deepEqual(focused, ["Parear"]);
  await click(button("Parear"));
  assert.ok(sent.some((m) => m.type === "pair:start"));
});

