import { test } from "node:test";
import assert from "node:assert/strict";
import { parseHTML } from "linkedom";
import { applyFill, fill, focusedField } from "../src/content/fill.ts";

const page = (html: string) => parseHTML(`<!doctype html><html><body>${html}</body></html>`).document as unknown as Document;
const watch = (doc: Document, el: HTMLInputElement) => {
  const log: string[] = [];
  for (const t of ["input", "change"]) el.addEventListener(t, () => log.push(`${t}:${el.value}`));
  return log;
};

test("single field: value set, one input and one change, never a submit", () => {
  const doc = page(`<form id="f"><input id="x" maxlength="6"><button>Verificar</button></form>`);
  const form = doc.getElementById("f") as HTMLFormElement;
  const el = doc.getElementById("x") as HTMLInputElement;
  const submits: string[] = [];
  form.addEventListener("submit", () => submits.push("submit event"));
  (form as any).submit = () => submits.push("submit()");
  (form as any).requestSubmit = () => submits.push("requestSubmit()");
  const log = watch(doc, el);
  assert.equal(fill(el, "482913"), true);
  assert.equal(el.value, "482913");
  assert.deepEqual(log, ["input:482913", "change:482913"]);
  assert.deepEqual(submits, []);
});

test("uses the native prototype setter so React's value tracker sees a change", () => {
  const doc = page(`<input id="x">`);
  const el = doc.getElementById("x") as HTMLInputElement;
  const proto = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), "value")!;
  let tracked = "";
  Object.defineProperty(el, "value", {
    configurable: true,
    get: () => proto.get!.call(el),
    set: (v: string) => {
      tracked = v;
      proto.set!.call(el, v);
    },
  });
  assert.equal(fill(el, "123456"), true);
  assert.equal(tracked, ""); // the instance (tracker) setter was bypassed
  assert.equal(proto.get!.call(el), "123456");
});

test("split OTP: one digit per box, input and change on each", () => {
  const doc = page(`<form>${'<input maxlength="1">'.repeat(6)}</form>`);
  const els = [...doc.querySelectorAll("input")] as HTMLInputElement[];
  const logs = els.map((e) => watch(doc, e));
  assert.equal(fill(els, "482913"), true);
  assert.equal(els.map((e) => e.value).join(""), "482913");
  els.forEach((e, i) => assert.deepEqual(logs[i], [`input:${e.value}`, `change:${e.value}`]));
});

test("split OTP with the wrong code length writes nothing", () => {
  const doc = page(`<form>${'<input maxlength="1">'.repeat(6)}</form>`);
  const els = [...doc.querySelectorAll("input")] as HTMLInputElement[];
  assert.equal(fill(els, "12345678"), false);
  assert.equal(els.map((e) => e.value).join(""), "");
});

test("a field the user typed in is not overwritten, but our own earlier fill is replaced", () => {
  const doc = page(`<input id="x">`);
  const el = doc.getElementById("x") as HTMLInputElement;
  el.value = "99";
  assert.equal(fill(el, "482913", null), false);
  assert.equal(el.value, "99");
  el.value = "111111";
  assert.equal(fill(el, "482913", "111111"), true);
  assert.equal(el.value, "482913");
});

test("a maxlength shorter than the code is refused instead of truncating", () => {
  const doc = page(`<input id="x" maxlength="4">`);
  const el = doc.getElementById("x") as HTMLInputElement;
  assert.equal(fill(el, "482913"), false);
  assert.equal(el.value, "");
});

test("a malformed code is refused", () => {
  const doc = page(`<input id="x">`);
  const el = doc.getElementById("x") as HTMLInputElement;
  for (const bad of ["", "12", "12 34 56", "<b>123456</b>", "1".repeat(13)]) assert.equal(fill(el, bad), false, bad);
  assert.equal(el.value, "");
});

test("applyFill: a request from another origin writes nothing and says why", () => {
  const doc = page(`<input id="x">`);
  const el = doc.getElementById("x") as HTMLInputElement;
  const log = watch(doc, el);
  const r = applyFill(el, "482913", "https://evil.example", "https://bank.example", null, "n", "n");
  assert.deepEqual(r, { filled: false, reason: "origin" });
  assert.equal(el.value, "");
  assert.deepEqual(log, []);
});

test("applyFill: same origin fills; a field the user typed in is refused as blocked", () => {
  const doc = page(`<input id="x">`);
  const el = doc.getElementById("x") as HTMLInputElement;
  assert.deepEqual(applyFill(el, "482913", "https://bank.example", "https://bank.example", null, "n", "n"), { filled: true });
  assert.equal(el.value, "482913");
  el.value = "99";
  assert.deepEqual(applyFill(el, "111111", "https://bank.example", "https://bank.example", "482913", "n", "n"), { filled: false, reason: "blocked" });
  assert.equal(el.value, "99");
});

test("focusedField: the last focused input is the fallback target, under the same filters as detection", () => {
  const doc = page(`<input id="a" name="security_code"><input id="b" type="password"><input id="c" readonly><input id="d" autocomplete="email"><input id="e" hidden>`);
  const pick = (id: string) => focusedField(doc, doc.getElementById(id) as HTMLInputElement) !== null;
  assert.equal(pick("a"), true);
  for (const id of ["b", "c", "d", "e"]) assert.equal(pick(id), false, id);
  assert.equal(focusedField(doc, null) === null, true);
  const gone = doc.getElementById("a") as HTMLInputElement;
  gone.remove();
  assert.equal(focusedField(doc, gone) === null, true);
});

test("applyFill: a nonce other than the armed one writes nothing", () => {
  const document = page(`<input id="a" maxlength="6">`);
  const el = document.getElementById("a") as HTMLInputElement;
  const here = "https://bank.example";
  assert.deepEqual(applyFill(el, "482913", here, here, null, "other", "armed"), { filled: false, reason: "nonce" });
  assert.deepEqual(applyFill(el, "482913", here, here, null, "any", null), { filled: false, reason: "nonce" });
  assert.equal(el.value, "");
  assert.deepEqual(applyFill(el, "482913", here, here, null, "armed", "armed"), { filled: true });
});
