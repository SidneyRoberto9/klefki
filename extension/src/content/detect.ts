// Finds the field where the page wants a one-time code. Pure: takes a Document, touches nothing.
export type OtpField = HTMLInputElement | HTMLInputElement[];

const TEXTLIKE = new Set(["", "text", "tel", "number"]); // password, hidden, email, search... never hold a code
const STRONG = /otp|totp|2fa|mfa|one.?time/i;
const WEAK = /code|c[oó]digo|token|verification|verifica[cç][aã]o/i;
const NOT_OTP = /zip|postal|post.?code|promo|coupon|cupom|voucher|country|area.?code|\bcep\b/i;
const HIDDEN_STYLE = /(^|;)\s*(display\s*:\s*none|visibility\s*:\s*hidden)/i;

// getAttribute, not el.type: linkedom has no `type` property and it is the same thing in a browser.
const typeOf = (el: Element) => (el.getAttribute("type") ?? "").toLowerCase();
const maxLen = (el: Element) => Number(el.getAttribute("maxlength") ?? "");

// R8: type=hidden, `hidden`, aria-hidden=true, disabled, inline display:none/visibility:hidden (self or ancestors);
// in a real browser also "has no layout box" (guarded: linkedom has no getClientRects).
const invisible = (el: HTMLInputElement) => {
  if (typeOf(el) === "hidden" || el.hasAttribute("disabled")) return true;
  for (let n: Element | null = el; n; n = n.parentElement) {
    if (n.hasAttribute("hidden") || n.getAttribute("aria-hidden") === "true") return true;
    if (HIDDEN_STYLE.test(n.getAttribute("style") ?? "")) return true;
  }
  return typeof el.getClientRects === "function" && el.getClientRects().length === 0;
};

const labelText = (el: HTMLInputElement) => {
  const doc = el.ownerDocument;
  const own = el.id ? [...doc.querySelectorAll("label")].filter((l) => l.getAttribute("for") === el.id) : [];
  const wrap = el.closest("label");
  return [...own, ...(wrap ? [wrap] : [])].map((l) => l.textContent ?? "").join(" ");
};

const hintText = (el: HTMLInputElement) =>
  [el.getAttribute("name"), el.id, el.getAttribute("placeholder"), el.getAttribute("aria-label"), labelText(el)].join(" ");

const looksLikeCode = (el: HTMLInputElement) => {
  const hint = hintText(el);
  if (NOT_OTP.test(hint)) return false;
  if (STRONG.test(hint)) return true;
  if (!WEAK.test(hint)) return false;
  const ml = maxLen(el);
  const mode = el.getAttribute("inputmode");
  return (ml >= 6 && ml <= 8) || mode === "numeric" || mode === "decimal" || typeOf(el) === "tel" || typeOf(el) === "number";
};

export function findOtpField(doc: Document): OtpField | null {
  const all = [...doc.querySelectorAll("input")].filter(
    (el) => TEXTLIKE.has(typeOf(el)) && !el.hasAttribute("readonly") && !invisible(el),
  );

  // Split OTP: a run of exactly 6 or 8 neighbouring maxlength=1 inputs (neighbouring = consecutive among the visible
  // text inputs). ponytail: a run of 12 (two groups) or 4 boxes is not recognised; add if a real site needs it.
  const run = (start: HTMLInputElement) => {
    const i = all.indexOf(start);
    let a = i;
    let b = i;
    while (a > 0 && maxLen(all[a - 1]) === 1) a--;
    while (b < all.length - 1 && maxLen(all[b + 1]) === 1) b++;
    const group = all.slice(a, b + 1);
    return group.length === 6 || group.length === 8 ? group : null;
  };

  const explicit = all.find((el) => (el.getAttribute("autocomplete") ?? "").toLowerCase().split(/\s+/).includes("one-time-code"));
  if (explicit) {
    if (maxLen(explicit) !== 1) return explicit;
    const group = run(explicit);
    if (group) return group;
  }
  // Groups before name hints: boxes named "otp-1".. would otherwise match as one field.
  const firstBox = all.find((el) => maxLen(el) === 1 && run(el));
  if (firstBox) return run(firstBox);
  return all.find((el) => maxLen(el) !== 1 && looksLikeCode(el)) ?? null;
}
