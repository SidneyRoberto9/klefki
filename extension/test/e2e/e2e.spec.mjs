// End-to-end: real Chromium with the unpacked extension, fake phone, local relay. Runs on `sid` (see README.md).
// Env: PW_CORE (path of playwright-core, required), RELAY (relay URL as seen from here, required), SHOTS (capture dir),
// E2E_TMP (where the browser profile goes). Page servers take OS-assigned free ports. Use run.sh.
import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pairPhone, pairPhoneV2 } from "./fake-phone.mjs";

const here = new URL(".", import.meta.url).pathname;
const need = (name, ok = (v) => v) => {
  const v = process.env[name];
  if (!v || !ok(v)) {
    console.error(`FAIL: env ${name} is missing or invalid (${v ?? "unset"}); run test/e2e/run.sh`);
    process.exit(2);
  }
  return v;
};
const PW_CORE = need("PW_CORE", (v) => existsSync(join(v, "package.json")));
const RELAY = need("RELAY");
const { chromium } = createRequire(import.meta.url)(PW_CORE);
const SHOTS = process.env.SHOTS ?? join(here, "shots");
const EXT = join(here, "../../dist/chrome");
const CODE = "482913";
const page = readFileSync(join(here, "otp-page.html"));
mkdirSync(SHOTS, { recursive: true });

const servers = [];
const serve = () =>
  new Promise((resolve, reject) => {
    const s = createServer((req, res) => {
      const blank = req.url === "/blank";
      res.setHeader("content-type", "text/html");
      res.end(blank ? "<!doctype html><title>blank</title><p>no field here</p>" : page);
    });
    servers.push(s);
    s.once("error", reject);
    s.listen(0, "127.0.0.1", () => resolve(s.address().port));
  });

const log = (...a) => console.log(...a);
const text = async (p) => (await p.locator("#body").innerText()).replace(/\n+/g, " | ");
const shot = async (p, name) => {
  await p.locator("body").screenshot({ path: join(SHOTS, `${name}.png`) });
  log(`  capture ${name}.png`);
};
const ok = (name, cond, evidence) => {
  assert.equal(cond, true, `${name}: ${evidence}`);
  log(`PASS ${name} :: ${evidence}`);
};

const profile = mkdtempSync(join(process.env.E2E_TMP ?? tmpdir(), "klefki-profile-"));
const errors = [];
let failed = false;
let ctx;
try {
  const [pa, pb, pc] = [await serve(), await serve(), await serve()];
  const A = `http://localhost:${pa}`;
  const B = `http://localhost:${pb}`;
  const C = `http://localhost:${pc}`;
  const elsewhere = `http://127.0.0.1:${pb}/blank`; // another origin than B
  ctx = await chromium.launchPersistentContext(profile, {
    headless: false,
    viewport: { width: 1000, height: 700 },
    args: [`--disable-extensions-except=${EXT}`, `--load-extension=${EXT}`],
  });
  let [sw] = ctx.serviceWorkers();
  if (!sw) sw = await ctx.waitForEvent("serviceworker", { timeout: 15_000 });
  const id = new URL(sw.url()).host;
  const ext = (path) => `chrome-extension://${id}/${path}`;
  // Records every tabs.sendMessage payload in the worker. Idempotent (never wraps twice); `__patched` lets a test prove
  // the hook survived (a recycled worker loses it), so "nothing was sent" cannot pass vacuously.
  const logSent = () =>
    sw.evaluate(() => {
      globalThis.__sent = [];
      if (globalThis.__patched) return;
      const orig = chrome.tabs.sendMessage.bind(chrome.tabs);
      chrome.tabs.sendMessage = (...a) => (globalThis.__sent.push(JSON.stringify(a[1])), orig(...a));
      globalThis.__patched = true;
    });
  const hookAlive = () => sw.evaluate(() => globalThis.__patched === true && Array.isArray(globalThis.__sent));
  const tabIdOf = (url) => sw.evaluate(async (u) => (await chrome.tabs.query({ url: u }))[0]?.id ?? -1, url);

  // The toolbar popup cannot be opened by Playwright: open popup.html in a tab and point its "active tab" at `site`.
  const openPopup = async (site) => {
    const p = await ctx.newPage();
    p.on("pageerror", (e) => errors.push(String(e)));
    p.on("console", (m) => m.type() === "error" && errors.push(m.text()));
    if (site) {
      await p.addInitScript((s) => {
        chrome.tabs.query = async () => [s];
      }, site);
    }
    await p.goto(ext("popup/popup.html"));
    return p;
  };
  const siteOf = async (origin) => ({ id: await tabIdOf(`${origin}/*`), url: `${origin}/` });
  const newSite = async (origin) => {
    const p = await ctx.newPage();
    await p.goto(`${origin}/`);
    return p;
  };

  // --- 1. pair
  const opt = await ctx.newPage();
  await opt.goto(ext("options/options.html"));
  await opt.waitForFunction(() => document.getElementById("relay").value !== "");
  await opt.fill("#relay", RELAY);
  await opt.click("text=Salvar");
  await opt.waitForSelector("text=Salvo.");
  await opt.close();

  const popup = await openPopup();
  await shot(popup, "0-unpaired");
  await popup.getByRole("button", { name: "Parear", exact: true }).click();
  await popup.waitForSelector("[data-pair-uri]");
  const uri = await popup.getAttribute("[data-pair-uri]", "data-pair-uri");
  await shot(popup, "1-pairing");
  const phone = await pairPhone(uri);
  await popup.waitForSelector(`text=Parear com ${phone.name}?`, { timeout: 15_000 });
  await shot(popup, "1b-v1-ask");
  ok("v1: the reply waits for a click, with a warning", (await text(popup)).includes("não tem código de confirmação") && (await popup.locator("#device").innerText()) === "não pareado", await text(popup));
  await popup.getByRole("button", { name: "Parear mesmo assim", exact: true }).click();
  await popup.waitForSelector("text=Nenhum pedido aberto", { timeout: 15_000 });
  await shot(popup, "2-idle");
  ok("pair (v1 phone, as v0.4.0 answers the v2 QR)", (await popup.locator("#device").innerText()).includes(`${phone.name} · pareado`), await text(popup));
  ok("the QR offers v2 and keeps v=1", uri.startsWith("klefki://pair?v=1&") && uri.endsWith("&p=2"), uri);
  ok("v1: the popup warns there was no confirmation code", (await text(popup)).includes("Pareamento sem código de confirmação. Atualize o Klefki no celular"), await text(popup));
  await popup.close();

  // --- 2. page asks, phone answers with the code
  await logSent();
  const pageA = await newSite(A);
  const reqA = await phone.waitRequest(A);
  ok("request sent by the page on load", reqA.t === "req" && reqA.o === A, JSON.stringify({ t: reqA.t, o: reqA.o }));
  let pop = await openPopup(await siteOf(A));
  await pop.waitForSelector("text=Abra o Klefki no celular");
  await shot(pop, "3-waiting");
  await phone.respond(reqA, { code: CODE });
  await pop.waitForSelector("text=/Código preenchido em/");
  await shot(pop, "4-filled");
  const valueA = await pageA.inputValue("#otp");
  ok("fill: field has the code", valueA === CODE, `value=${valueA} popup="${await text(pop)}"`);
  const sentA = await sw.evaluate(() => globalThis.__sent);
  ok("fill: message sent to the tab", sentA.some((s) => s.includes('"fill"') && s.includes(CODE) && s.includes(A)), `sent=${JSON.stringify(sentA)}`);
  ok("fill: form never submitted", (await pageA.evaluate(() => window.__submits)) === 0, "submits=0");
  await pop.close();

  // --- 3. tab leaves the origin before the code arrives
  const pageB = await newSite(B);
  const reqB = await phone.waitRequest(B);
  const siteB = await siteOf(B);
  await logSent();
  await pageB.goto(elsewhere);
  await pageB.waitForLoadState("load");
  await phone.respond(reqB, { code: CODE });
  pop = await openPopup(siteB);
  await pop.waitForSelector("text=Código não preenchido", { timeout: 15_000 });
  await shot(pop, "5-notfilled");
  ok("navigate away: hook still alive (worker not recycled)", await hookAlive(), "__patched=true");
  const sent = await sw.evaluate(() => globalThis.__sent);
  ok("navigate away: no fill message sent", sent.every((s) => !s.includes('"fill"')), `sent=${JSON.stringify(sent)} popup="${await text(pop)}"`);
  await pageB.goBack();
  await pageB.waitForSelector("#otp");
  const valueB = await pageB.inputValue("#otp");
  ok("navigate away: field empty", valueB === "", `value="${valueB}"`);
  ok("navigate away: form never submitted", (await pageB.evaluate(() => window.__submits)) === 0, "submits=0");
  // The reloaded page asks again: read it now so it cannot be mistaken for the next one. That request keeps waiting for a
  // live tab, so the next tab would get "busy" (and retry) until it ends: closing this tab ends it at once.
  await phone.waitRequest(B);
  await pageB.close();
  await pop.close();

  // --- 4. phone has no account for the site
  const pageC = await newSite(C);
  const reqC = await phone.waitRequest(C);
  await phone.respond(reqC, { reject: "nomatch" });
  pop = await openPopup(await siteOf(C));
  await pop.waitForSelector("text=O celular não tem conta para");
  await shot(pop, "6-nomatch");
  const shown = await text(pop);
  ok("nomatch", shown.includes(`O celular não tem conta para ${new URL(C).host}`), shown);
  ok("nomatch: field empty", (await pageC.inputValue("#otp")) === "", "value=''");
  ok("nomatch: form never submitted", (await pageC.evaluate(() => window.__submits)) === 0, "submits=0");
  await pop.close();

  // --- 5. unpair, then pair a v2 phone: the code shows on both screens, nothing is stored before the phone confirms
  pop = await openPopup();
  await pop.evaluate(() => chrome.runtime.sendMessage({ type: "request:cancel" })); // the nomatch of step 4 is still on screen
  await pop.waitForSelector("text=Nenhum pedido aberto");
  await pop.getByRole("button", { name: "Desparear", exact: true }).last().click();
  await pop.getByRole("button", { name: "Desparear", exact: true }).last().click();
  await pop.waitForSelector("text=Parear com o celular");
  await pop.getByRole("button", { name: "Parear", exact: true }).click();
  await pop.waitForSelector("[data-pair-uri]");
  const phone2 = await pairPhoneV2(await pop.getAttribute("[data-pair-uri]", "data-pair-uri"));
  await pop.waitForSelector("text=Confira se o código no celular é o mesmo", { timeout: 15_000 });
  await shot(pop, "7-confirm");
  const shownSas = (await pop.locator(".sas").innerText()).replace(/\s/g, "");
  ok("v2: the popup shows the phone's code", shownSas === phone2.sas, `popup=${shownSas} phone=${phone2.sas}`);
  const phoneConfirmed = phone2.confirm(90_000); // the person taps "Confirmar" on the phone; it waits for the extension's ack
  await new Promise((r) => setTimeout(r, 35_000)); // longer than Chrome's 30 s idle limit for the service worker
  ok("v2: the phone's confirmation alone does not pair", (await pop.locator("#device").innerText()) === "não pareado" && (await text(pop)).includes("Confira se o código"), await text(pop));
  await pop.getByRole("button", { name: "Os códigos são iguais", exact: true }).click();
  await phoneConfirmed; // the phone took the extension's ack; only then does the extension store the session
  await pop.waitForSelector("text=Nenhum pedido aberto", { timeout: 15_000 });
  ok("v2: no warning on a confirmed pairing", !(await text(pop)).includes("sem código de confirmação"), await text(pop));
  ok("v2: paired after the phone's ack", (await pop.locator("#device").innerText()).includes(`${phone2.name} · pareado`), await text(pop));
  await pop.close();

  // --- 6. v2 request on its own channel
  await pageA.reload();
  const reqA2 = await phone2.waitRequest(A);
  ok("v2: request arrives on a per-request channel", reqA2.t === "req" && reqA2.ch !== phone2.info.channel, `i=${reqA2.i}`);
  await phone2.respond(reqA2, { code: "135790" });
  await pageA.waitForFunction(() => document.getElementById("otp").value === "135790", null, { timeout: 15_000 });
  ok("v2: code filled", (await pageA.inputValue("#otp")) === "135790", "value=135790");
  await pageA.reload();
  const reqA3 = await phone2.waitRequest(A);
  ok("v2: the next request uses another channel", reqA3.ch !== reqA2.ch && reqA3.i === reqA2.i + 1, `i=${reqA3.i}`);

  // --- 7. the phone removed this computer: the extension forgets it and says so
  await phone2.respond(reqA3, { revoked: true });
  pop = await openPopup(await siteOf(A));
  await pop.waitForSelector("text=O pareamento foi removido no celular", { timeout: 15_000 });
  await shot(pop, "8-revoked");
  ok("v2: revoked by the phone", (await pop.locator("#device").innerText()) === "não pareado", await text(pop));
  await pop.close();

  ok("no page or console errors", errors.length === 0, JSON.stringify(errors));
} catch (e) {
  failed = true;
  log("FAIL", e.message, JSON.stringify(errors));
} finally {
  await ctx?.close().catch(() => {});
  servers.forEach((s) => s.close());
  rmSync(profile, { recursive: true, force: true });
}
process.exit(failed ? 1 : 0);
