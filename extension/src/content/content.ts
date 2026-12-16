// Content script (top frame only). Detects the OTP field, shows the chip, asks the background for a code and
// types it into the field when it arrives. It never submits the form: nothing here calls submit, requestSubmit,
// dispatches `submit` or presses Enter.
import type { FillReply, Message, RequestReply, ToContent } from "../messages.ts";
import uiCss from "../ui.css";
import { createChip } from "./chip.ts";
import { findOtpField, type OtpField } from "./detect.ts";
import { fill } from "./fill.ts";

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
let lastFill: string | null = null; // what we last typed: only that, or an empty field, may be replaced

const els = (t: OtpField) => (Array.isArray(t) ? t : [t]);
const same = (a: OtpField | null, b: OtpField | null) =>
  a === b || (!!a && !!b && els(a).length === els(b).length && els(a).every((e, i) => e === els(b)[i]));

const scan = () => {
  const found = findOtpField(document);
  const appeared = found && !field;
  const gone = !found && field;
  field = found;
  if (reported !== !!found) {
    reported = !!found;
    void send({ type: "field", found: !!found });
  }
  if (gone) {
    chip.hide();
    if (requested) void send({ type: "request:cancel" }); // "forbidden" (no open request) is fine
    requested = false;
  }
  if (found && appeared && !requested) {
    requested = true;
    // The chip shows only if the background accepted the request (not when unpaired, or on a non-http origin).
    void send({ type: "request", origin: location.origin }).then((r: RequestReply | undefined) => {
      if (r?.ok && field) chip.show(field, "detected");
    });
  }
  if (chip.state) chip.place();
  return field;
};

const onFill = (code: string, origin: string): boolean => {
  const target = field && els(field).every((e) => e.isConnected) ? field : scan(); // re-detect if the page re-rendered
  if (!target) return false;
  if (origin !== location.origin) {
    chip.show(target, "other"); // the background checked too; this is the second lock
    return false;
  }
  if (!fill(target, code, lastFill)) return false;
  lastFill = code;
  chip.show(target, "filled");
  return true;
};

chrome.runtime.onMessage.addListener((msg: ToContent, sender: { id?: string }, reply: (r: FillReply) => void) => {
  if (sender.id !== chrome.runtime.id) return;
  if (msg?.type === "fill") reply({ filled: onFill(String(msg.code), String(msg.origin)) });
  else if (msg?.type === "cancelled") chip.hide(); // `requested` stays true: a cancel must not trigger a new request
});

// SPA login flows render the OTP step late, so keep watching, debounced. Our own chip is ignored.
let timer: ReturnType<typeof setTimeout> | undefined;
new MutationObserver((records) => {
  if (records.every((r) => r.target === chip.host)) return;
  clearTimeout(timer);
  timer = setTimeout(scan, 300);
}).observe(document.documentElement, {
  childList: true,
  subtree: true,
  attributes: true,
  attributeFilter: ["style", "class", "hidden", "disabled", "aria-hidden", "type", "maxlength", "autocomplete"],
});

scan();
