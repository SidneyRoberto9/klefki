// Content script (top frame only). Detects the OTP field, shows the chip, asks the background for a code and
// types it into the field when it arrives. It never submits the form: nothing here calls submit, requestSubmit,
// dispatches `submit` or presses Enter.
import type { FillReply, Message, ProbeReply, RequestReply, ToContent } from "../messages.ts";
import uiCss from "../ui.css";
import { createChip } from "./chip.ts";
import { eligible, findOtpField, type OtpField } from "./detect.ts";
import { applyFill, focusedField } from "./fill.ts";

const send = (m: Message): Promise<any> => {
  try {
    return Promise.resolve(chrome.runtime.sendMessage(m)).catch(() => undefined); // worker asleep or extension reloaded
  } catch {
    return Promise.resolve(undefined);
  }
};

const chip = createChip(document, uiCss);
let field: OtpField | null = null;
let reported: boolean | null = null; // last `found` the background was told
let requested = false; // a request was sent for this field's appearance (reset when the field goes away)
let lastRequestAt = -Infinity;
let focused: HTMLInputElement | null = null; // last eligible input the user focused: the target when no field was detected
let lastFill: string | null = null; // what we last typed: only that, or an empty field, may be replaced
let armed: string | null = null; // nonce of the request the background started for this page: a fill must carry it

// A page must not be able to churn the phone: at most one request per 10 s per page, even if the field is removed and
// re-added in a loop. ponytail: no "click the chip to ask again" override, the chip is pointer-events:none.
const MIN_REQUEST_GAP_MS = 10_000;
const DETECTED_TTL_MS = 60_000; // "Abra o Klefki no celular" is not left up forever when nothing arrives

const els = (t: OtpField) => (Array.isArray(t) ? t : [t]);
const visible = () => document.visibilityState === "visible";

let timer: ReturnType<typeof setTimeout> | undefined;
// At most one pending scan: a page mutating style/class constantly cannot postpone scanning forever (no debounce reset).
const schedule = (ms: number) => {
  if (timer) return;
  timer = setTimeout(() => {
    timer = undefined;
    scan();
  }, ms);
};

let detectedTimer: ReturnType<typeof setTimeout> | undefined;
const hideChip = () => {
  clearTimeout(detectedTimer);
  chip.hide();
};
const showChip = (to: OtpField, state: "detected" | "filled" | "other") => {
  clearTimeout(detectedTimer);
  chip.show(to, state);
  if (state === "detected") detectedTimer = setTimeout(() => chip.state === "detected" && chip.hide(), DETECTED_TTL_MS);
};

const scan = () => {
  // A hidden tab neither looks nor asks (`visibilitychange` scans again); a page without inputs has nothing to find.
  if (!visible()) return field;
  const found = document.querySelector("input") ? findOtpField(document) : null;
  const gone = !found && field;
  field = found;
  if (reported !== !!found) {
    reported = !!found;
    void send({ type: "field", found: !!found });
  }
  if (gone) {
    hideChip();
    if (requested) void send({ type: "request:cancel" }); // "forbidden" (no open request) is fine
    requested = false;
  }
  // A background tab never takes the phone's single request slot; `visibilitychange` re-scans.
  if (found && !requested && visible()) {
    const wait = lastRequestAt + MIN_REQUEST_GAP_MS - Date.now();
    if (wait > 0) schedule(wait);
    else {
      requested = true;
      lastRequestAt = Date.now();
      // The chip shows only if the background accepted the request (not when unpaired, or on a non-http origin).
      void send({ type: "request", origin: location.origin }).then((r: RequestReply | undefined) => {
        if (r?.ok && field) showChip(field, "detected");
        else if (r && !r.ok && r.error === "busy") {
          // Another tab has the phone. Ask again in 10 s, and again, until that request ends (or its tab goes away).
          requested = false;
          schedule(MIN_REQUEST_GAP_MS);
        }
      });
    }
  }
  if (chip.state) chip.place();
  return field;
};

const onFill = (code: string, origin: string, nonce: string): boolean => {
  // Pure re-detect if the page re-rendered: a fill must not emit field/request/cancel messages.
  const target = (field && els(field).every((e) => e.isConnected) ? field : findOtpField(document)) ?? focusedField(document, focused);
  if (!target) return false;
  const expected = armed;
  armed = null; // one request, one fill
  const r = applyFill(target, code, origin, location.origin, lastFill, nonce, expected);
  if (r.filled) {
    lastFill = code;
    showChip(target, "filled");
  } else if (r.reason === "origin") showChip(target, "other"); // the background checked too; this is the second lock
  else hideChip(); // the user typed there / the code does not fit: "Abra o Klefki" would be stale
  return r.filled;
};

chrome.runtime.onMessage.addListener((msg: ToContent, sender: { id?: string }, reply: (r: FillReply | ProbeReply) => void) => {
  if (sender.id !== chrome.runtime.id) return;
  if (msg?.type === "probe") reply({ found: !!field }); // the popup asks after the worker lost its notes
  else if (msg?.type === "arm") armed = String(msg.nonce);
  else if (msg?.type === "fill") reply({ filled: onFill(String(msg.code), String(msg.origin), String(msg.nonce)) });
  else if (msg?.type === "cancelled") {
    // `requested` stays true: a cancel must not trigger a new request
    armed = null;
    hideChip();
  }
});

document.addEventListener("focusin", (e) => {
  const t = e.target as HTMLInputElement;
  if (t.tagName === "INPUT" && eligible(t)) focused = t;
});

// Coming back to the tab: tell the background again (a restarted service worker forgot which tabs have a field).
document.addEventListener("visibilitychange", () => {
  if (!visible()) return;
  reported = null;
  scan();
});

// SPA login flows render the OTP step late, so keep watching, throttled. Our own chip is ignored.
new MutationObserver((records) => {
  if (!visible()) return;
  if (records.every((r) => r.target === chip.host)) return;
  schedule(300);
}).observe(document.documentElement, {
  childList: true,
  subtree: true,
  attributes: true,
  attributeFilter: ["style", "class", "hidden", "disabled", "aria-hidden", "type", "maxlength", "autocomplete"],
});

scan();
