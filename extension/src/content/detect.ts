// Finds the field where the page wants a one-time code. Pure: takes a Document, touches nothing.
export type OtpField = HTMLInputElement | HTMLInputElement[];

const TEXTLIKE = new Set(["", "text", "tel", "number"]); // password, hidden, email, search... never hold a code
// All three run on `words(hint)`: lower case, camelCase and punctuation split into spaces ("otpCode", "user[otp]").
// STRONG tokens must start or end a word (`otpcode`, `smsotp`), never sit inside one (`footprint`, `hotpot`).
const STRONG = /(?<!\p{L})(otp|totp|2fa|mfa)|(otp|totp|2fa|mfa)(?!\p{L})|(?<!\p{L})(one ?time|two ?factor)(?!\p{L})/u;
const WEAK = /code|c[oó]digo|token|verification|verifica[cç][aã]o/;
const NOT_OTP =
  /zip|postal|post ?code|promo|coupon|cupom|voucher|country|area ?code|captcha|cvv|cvc|csc|security|invite|referral|gift|discount|(?<!\p{L})cep(?!\p{L})/u;
// autocomplete tokens that say "this field holds something else" (off/on/empty do not disqualify)
const OTHER_AUTOCOMPLETE = /^(cc-.+|postal-code|email|username|(new|current)-password|name|.+-name|.*address.*|country.*|tel.*|organization.*|bday.*|sex|url|transaction-.+)$/;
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

// `for` id -> text of the labels that point at it, built once per scan (not once per input).
type Labels = Map<string, string>;
const labelsOf = (doc: Document): Labels => {
  const m: Labels = new Map();
  for (const l of doc.querySelectorAll("label[for]")) {
    const id = l.getAttribute("for") ?? "";
    m.set(id, `${m.get(id) ?? ""} ${l.textContent ?? ""}`);
  }
  return m;
};

const labelText = (el: HTMLInputElement, labels: Labels) =>
  `${el.id ? (labels.get(el.id) ?? "") : ""} ${el.closest("label")?.textContent ?? ""}`;

const words = (s: string) =>
  s
    .replace(/([a-z0-9])([A-Z])/g, "$1 $2")
    .replace(/([A-Z]+)([A-Z][a-z])/g, "$1 $2")
    .replace(/[^\p{L}\p{N}]+/gu, " ")
    .toLowerCase();

const hintText = (el: HTMLInputElement, labels: Labels) =>
  words([el.getAttribute("name"), el.id, el.getAttribute("placeholder"), el.getAttribute("aria-label"), labelText(el, labels)].join(" "));

const autocompleteOf = (el: Element) => (el.getAttribute("autocomplete") ?? "").toLowerCase().split(/\s+/).filter(Boolean);

const looksLikeCode = (el: HTMLInputElement, labels: Labels) => {
  const hint = hintText(el, labels);
  if (NOT_OTP.test(hint)) return false;
  if (STRONG.test(hint)) return true;
  if (!WEAK.test(hint)) return false;
  const ml = maxLen(el);
  const mode = el.getAttribute("inputmode");
  return (ml >= 6 && ml <= 8) || mode === "numeric" || mode === "decimal" || typeOf(el) === "tel" || typeOf(el) === "number";
};

// An input that may hold a code at all: the filter findOtpField starts from, also used for the focused-input fallback.
export const eligible = (el: HTMLInputElement) =>
  TEXTLIKE.has(typeOf(el)) &&
  !el.hasAttribute("readonly") &&
  !autocompleteOf(el).some((t) => OTHER_AUTOCOMPLETE.test(t)) &&
  !invisible(el);

export function findOtpField(doc: Document): OtpField | null {
  const all = [...doc.querySelectorAll("input")].filter(eligible);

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

  const explicit = all.find((el) => autocompleteOf(el).includes("one-time-code"));
  if (explicit) {
    if (maxLen(explicit) !== 1) return explicit;
    const group = run(explicit);
    if (group) return group;
  }
  // Groups before name hints: boxes named "otp-1".. would otherwise match as one field.
  const firstBox = all.find((el) => maxLen(el) === 1 && run(el));
  if (firstBox) return run(firstBox);
  const labels = labelsOf(doc);
  return all.find((el) => maxLen(el) !== 1 && looksLikeCode(el, labels)) ?? null;
}
