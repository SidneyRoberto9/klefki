// Writes the code into the field the way a user typing would, so React/Vue see it. Never submits anything.
import { eligible, type OtpField } from "./detect.ts";

const CODE = /^[0-9A-Za-z]{4,12}$/;

// React tracks `value` with an instance property; the prototype setter bypasses that tracker so onChange fires.
const setValue = (el: HTMLInputElement, value: string) => {
  for (let p = Object.getPrototypeOf(el); p; p = Object.getPrototypeOf(p)) {
    const set = Object.getOwnPropertyDescriptor(p, "value")?.set;
    if (set) return void set.call(el, value);
  }
  el.value = value;
};

const type = (el: HTMLInputElement, value: string) => {
  const Ev = el.ownerDocument.defaultView?.Event ?? Event;
  setValue(el, value);
  el.dispatchEvent(new Ev("input", { bubbles: true }));
  el.dispatchEvent(new Ev("change", { bubbles: true }));
};

export const currentValue = (target: OtpField) => (Array.isArray(target) ? target : [target]).map((e) => e.value).join("");

/**
 * Fills `target` with `code`. Returns whether the field now holds the code.
 * Replaces only an empty field or one still holding `previous` (our own earlier fill): never what the user typed.
 */
export function fill(target: OtpField, code: string, previous: string | null = null): boolean {
  if (!CODE.test(code)) return false;
  const current = currentValue(target);
  if (current !== "" && current !== previous) return false;
  if (Array.isArray(target)) {
    if (target.length !== code.length) return false;
    target.forEach((el, i) => type(el, code[i]));
    return currentValue(target) === code;
  }
  const max = Number(target.getAttribute("maxlength") ?? "");
  if (max > 0 && max < code.length) return false; // truncating would submit a wrong code
  type(target, code);
  return target.value === code;
}

/**
 * Where "Pedir código mesmo assim" types when no field was detected: the focused input, or the last one that had focus
 * (clicking the toolbar may blur it), if it passes the same filters as detection.
 */
export const focusedField = (doc: Document, last: HTMLInputElement | null): HTMLInputElement | null =>
  [doc.activeElement, last].find((el): el is HTMLInputElement => el?.tagName === "INPUT" && el.isConnected && eligible(el as HTMLInputElement)) ?? null;

export type FillResult = { filled: true } | { filled: false; reason: "nonce" | "origin" | "blocked" };

/**
 * The content script's answer to a `fill` message. The background already checked the origin; this is the second lock:
 * a request made for another origin writes nothing. So does a fill whose nonce is not the one the background armed this
 * page with (an old request, or a page that was never asked). "blocked" = the field holds user input, or cannot take the code.
 */
export function applyFill(
  target: OtpField,
  code: string,
  origin: string,
  here: string,
  previous: string | null,
  nonce: string,
  armed: string | null,
): FillResult {
  if (armed === null || nonce !== armed) return { filled: false, reason: "nonce" };
  if (origin !== here) return { filled: false, reason: "origin" };
  return fill(target, code, previous) ? { filled: true } : { filled: false, reason: "blocked" };
}
