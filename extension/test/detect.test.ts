import { test } from "node:test";
import assert from "node:assert/strict";
import { parseHTML } from "linkedom";
import { findOtpField } from "../src/content/detect.ts";

const page = (html: string) => parseHTML(`<!doctype html><html><body>${html}</body></html>`).document as unknown as Document;
const boxes = (n: number, extra = "") => Array.from({ length: n }, () => `<input maxlength="1" ${extra}>`).join("");

test("autocomplete=one-time-code wins", () => {
  const doc = page(`<form><input name="code" maxlength="6"><input id="x" autocomplete="one-time-code"></form>`);
  assert.equal((findOtpField(doc) as HTMLInputElement).id, "x");
});

test("autocomplete token list still matches", () => {
  const doc = page(`<input id="x" autocomplete="section-login one-time-code">`);
  assert.equal((findOtpField(doc) as HTMLInputElement).id, "x");
});

test("name=otp maxlength=6 matches", () => {
  const doc = page(`<input id="x" name="otp" maxlength="6">`);
  assert.equal((findOtpField(doc) as HTMLInputElement).id, "x");
});

test("weak hint needs a code-like shape", () => {
  assert.equal(findOtpField(page(`<input name="verification_code">`)), null);
  const doc = page(`<input id="x" name="verification_code" inputmode="numeric">`);
  assert.equal((findOtpField(doc) as HTMLInputElement).id, "x");
});

test("hint found through label text and placeholder", () => {
  const byLabel = page(`<label for="c">Código de verificação</label><input id="c" type="tel">`);
  assert.equal((findOtpField(byLabel) as HTMLInputElement).id, "c");
  const byPlaceholder = page(`<input id="p" placeholder="Enter 2FA code" maxlength="6">`);
  assert.equal((findOtpField(byPlaceholder) as HTMLInputElement).id, "p");
});

test("login password and plain fields are not OTP fields", () => {
  const doc = page(`<form><input name="username"><input type="password" name="password" autocomplete="current-password"><input type="password" name="token" maxlength="6"></form>`);
  assert.equal(findOtpField(doc), null);
});

test("postal and promo codes are not OTP fields", () => {
  const doc = page(`<input name="zipcode" maxlength="8"><input name="promo_code" inputmode="numeric">`);
  assert.equal(findOtpField(doc), null);
});

test("6 or 8 neighbouring one-digit inputs come back as an array", () => {
  for (const n of [6, 8]) {
    const found = findOtpField(page(`<form>${boxes(n)}</form>`));
    assert.ok(Array.isArray(found));
    assert.equal(found.length, n);
  }
});

test("split boxes named otp-N are a group, not a single field", () => {
  const doc = page(`<div>${Array.from({ length: 6 }, (_, i) => `<div><input name="otp-${i}" maxlength="1" inputmode="numeric"></div>`).join("")}</div>`);
  const found = findOtpField(doc);
  assert.ok(Array.isArray(found) && found.length === 6);
});

test("autocomplete on the first box returns the whole group", () => {
  const doc = page(`<input maxlength="1" autocomplete="one-time-code">${boxes(5)}`);
  const found = findOtpField(doc);
  assert.ok(Array.isArray(found) && found.length === 6);
});

test("odd runs of one-digit inputs are not an OTP group", () => {
  assert.equal(findOtpField(page(boxes(5))), null);
  assert.equal(findOtpField(page(boxes(7))), null);
});

test("invisible fields are ignored", () => {
  const hidden = [
    `<input type="hidden" name="otp">`,
    `<input hidden name="otp" maxlength="6">`,
    `<input aria-hidden="true" name="otp" maxlength="6">`,
    `<input disabled name="otp" maxlength="6">`,
    `<input style="display: none" name="otp" maxlength="6">`,
    `<input style="color:red;visibility:hidden" name="otp" maxlength="6">`,
    `<div style="display:none"><input name="otp" maxlength="6"></div>`,
    `<div hidden><input autocomplete="one-time-code"></div>`,
    `<div aria-hidden="true"><div><input autocomplete="one-time-code"></div></div>`,
    `<div style="display:none">${boxes(6)}</div>`,
  ];
  for (const html of hidden) assert.equal(findOtpField(page(html)), null, html);
});

test("a visible field is chosen over an invisible one", () => {
  const doc = page(`<input type="hidden" autocomplete="one-time-code"><input id="x" name="totp" maxlength="6">`);
  assert.equal((findOtpField(doc) as HTMLInputElement).id, "x");
});

test("getClientRects() empty means invisible when the API exists", () => {
  const doc = page(`<input id="x" autocomplete="one-time-code">`);
  (doc.getElementById("x") as any).getClientRects = () => [];
  assert.equal(findOtpField(doc), null);
});
