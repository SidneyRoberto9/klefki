import { test } from "node:test";
import assert from "node:assert/strict";
import { parseHTML } from "linkedom";
import { findOtpField } from "../src/content/detect.ts";

const page = (html: string) => parseHTML(`<!doctype html><html><body>${html}</body></html>`).document as unknown as Document;
// Never hand DOM nodes to assert: a failing diff walks the whole linkedom graph and eats all RAM. Compare primitives:
// null, the field id, or the group size.
const got = (f: ReturnType<typeof findOtpField>): string | number | null => (f === null ? null : Array.isArray(f) ? f.length : f.id);
const boxes = (n: number, extra = "") => Array.from({ length: n }, () => `<input maxlength="1" ${extra}>`).join("");

test("autocomplete=one-time-code wins", () => {
  const doc = page(`<form><input name="code" maxlength="6"><input id="x" autocomplete="one-time-code"></form>`);
  assert.equal(got(findOtpField(doc)), "x");
});

test("autocomplete token list still matches", () => {
  const doc = page(`<input id="x" autocomplete="section-login one-time-code">`);
  assert.equal(got(findOtpField(doc)), "x");
});

test("name=otp maxlength=6 matches", () => {
  const doc = page(`<input id="x" name="otp" maxlength="6">`);
  assert.equal(got(findOtpField(doc)), "x");
});

test("weak hint needs a code-like shape", () => {
  assert.equal(got(findOtpField(page(`<input name="verification_code">`))), null);
  const doc = page(`<input id="x" name="verification_code" inputmode="numeric">`);
  assert.equal(got(findOtpField(doc)), "x");
});

test("hint found through label text and placeholder", () => {
  const byLabel = page(`<label for="c">Código de verificação</label><input id="c" type="tel">`);
  assert.equal(got(findOtpField(byLabel)), "c");
  const byPlaceholder = page(`<input id="p" placeholder="Enter 2FA code" maxlength="6">`);
  assert.equal(got(findOtpField(byPlaceholder)), "p");
});

test("login password and plain fields are not OTP fields", () => {
  const doc = page(`<form><input name="username"><input type="password" name="password" autocomplete="current-password"><input type="password" name="token" maxlength="6"></form>`);
  assert.equal(got(findOtpField(doc)), null);
});

test("postal and promo codes are not OTP fields", () => {
  const doc = page(`<input name="zipcode" maxlength="8"><input name="promo_code" inputmode="numeric">`);
  assert.equal(got(findOtpField(doc)), null);
});

test("6 or 8 neighbouring one-digit inputs come back as an array", () => {
  for (const n of [6, 8]) {
    assert.equal(got(findOtpField(page(`<form>${boxes(n)}</form>`))), n);
  }
});

test("split boxes named otp-N are a group, not a single field", () => {
  const doc = page(`<div>${Array.from({ length: 6 }, (_, i) => `<div><input name="otp-${i}" maxlength="1" inputmode="numeric"></div>`).join("")}</div>`);
  assert.equal(got(findOtpField(doc)), 6);
});

test("autocomplete on the first box returns the whole group", () => {
  const doc = page(`<input maxlength="1" autocomplete="one-time-code">${boxes(5)}`);
  assert.equal(got(findOtpField(doc)), 6);
});

test("odd runs of one-digit inputs are not an OTP group", () => {
  assert.equal(got(findOtpField(page(boxes(5)))), null);
  assert.equal(got(findOtpField(page(boxes(7)))), null);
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
  for (const html of hidden) assert.equal(got(findOtpField(page(html))), null, html);
});

test("a visible field is chosen over an invisible one", () => {
  const doc = page(`<input type="hidden" autocomplete="one-time-code"><input id="x" name="totp" maxlength="6">`);
  assert.equal(got(findOtpField(doc)), "x");
});

test("getClientRects() empty means invisible when the API exists", () => {
  const doc = page(`<input id="x" autocomplete="one-time-code">`);
  (doc.getElementById("x") as any).getClientRects = () => [];
  assert.equal(got(findOtpField(doc)), null);
});

test("fused lowercase names with otp at a word edge are OTP fields", () => {
  for (const name of ["otpcode", "otpinput", "smsotp", "totpcode"]) {
    const doc = page(`<input id="x" name="${name}" maxlength="6">`);
    assert.equal(got(findOtpField(doc)), "x", name);
  }
});

test("otp is a whole token: footprint and notPrimary are not OTP fields", () => {
  const doc = page(`<input name="footprint" maxlength="6"><input name="notPrimary" maxlength="6" inputmode="numeric"><input name="hotpot" maxlength="6">`);
  assert.equal(got(findOtpField(doc)), null);
});

test("card security codes, captchas, invites and gift codes are not OTP fields", () => {
  const negatives = [
    `<input name="security_code" maxlength="4" inputmode="numeric">`,
    `<input name="code" autocomplete="cc-csc" maxlength="4" inputmode="numeric">`,
    `<input name="cvv" maxlength="4">`,
    `<input name="captcha_code" maxlength="6">`,
    `<input name="invite_code" maxlength="8">`,
    `<input name="referralCode" maxlength="8">`,
    `<input name="gift_card_code" maxlength="8" inputmode="numeric">`,
    `<input name="discount_code" maxlength="8">`,
    `<input name="code" autocomplete="postal-code" maxlength="8">`,
    `<input name="verification_code" autocomplete="email" maxlength="6">`,
  ];
  for (const html of negatives) assert.equal(got(findOtpField(page(html))), null, html);
});

test("camelCase and separated names are OTP fields", () => {
  for (const name of ["otpCode", "otp-code", "otp_code", "two_factor_code", "twoFactorCode", "totp", "mfa-token", "user[otp]"]) {
    const doc = page(`<input id="x" name="${name}">`);
    assert.equal(got(findOtpField(doc)), "x", name);
  }
});

test("a one-digit-box group of card or phone digits is not an OTP group", () => {
  assert.equal(got(findOtpField(page(boxes(6, 'autocomplete="cc-number"')))), null);
});

test("a non-OTP autocomplete token disqualifies even a one-time-code lookalike name", () => {
  assert.equal(got(findOtpField(page(`<input name="otp" autocomplete="username" maxlength="6">`))), null);
  assert.equal(got(findOtpField(page(`<input id="x" name="otp" autocomplete="off" maxlength="6">`))), "x");
});
