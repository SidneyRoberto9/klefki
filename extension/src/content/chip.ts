// The small chip next to the OTP field. Lives in a closed shadow root: the page cannot restyle or read it, and its
// CSS cannot leak into the page. Texts and states are frame 7.5.
import type { OtpField } from "./detect.ts";

export type ChipState = "detected" | "filled" | "other";

const TEXT: Record<ChipState, string> = {
  detected: "Abra o Klefki no celular",
  filled: "Preenchido",
  other: "Não preenchido: outro site",
};

// lucide smartphone / check, as in the popup
const ICON: Record<ChipState, [string, Record<string, string>][]> = {
  detected: [
    ["rect", { width: "14", height: "20", x: "5", y: "2", rx: "2", ry: "2" }],
    ["path", { d: "M12 18h.01" }],
  ],
  filled: [["path", { d: "M20 6 9 17l-5-5" }]],
  other: [],
};

// `tokens` is the :root block of ui.css (same names and values as the popup), re-targeted at :host.
const css = (tokens: string) => `
${tokens}
:host{z-index:2147483647!important}
.chip{display:inline-flex;align-items:center;gap:var(--spacing-1);height:32px;padding:0 var(--spacing-2);border-radius:var(--radius-control);
  background:var(--color-accent-soft);color:var(--color-ink);font-family:var(--font-body);font-size:var(--text-xs);line-height:1;white-space:nowrap}
.chip[data-state=filled]{background:var(--color-surface-2)}
.chip[data-state=filled] svg{color:var(--color-ok)}
.chip[data-state=other]{background:var(--color-surface-2);color:var(--color-ink-dim)}
svg{width:16px;height:16px;flex:none;fill:none;stroke:currentColor;stroke-width:1.75;stroke-linecap:round;stroke-linejoin:round}
svg:empty{display:none}
.sr{position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0 0 0 0);white-space:nowrap}`;

const SVG = "http://www.w3.org/2000/svg";

export const tokensFrom = (uiCss: string) => (/:root\s*\{[^}]*\}/.exec(uiCss)?.[0] ?? "").replace(":root", ":host");

const first = (t: OtpField) => (Array.isArray(t) ? t[0] : t);
const last = (t: OtpField) => (Array.isArray(t) ? t[t.length - 1] : t);

export function createChip(doc: Document, uiCss: string) {
  // A plain div, no tag of its own: a page cannot ask "is the extension installed and paired?" with one selector.
  const host = doc.createElement("div");
  const root = host.attachShadow({ mode: "closed" });
  const styleEl = doc.createElement("style");
  styleEl.textContent = css(tokensFrom(uiCss));
  const chip = doc.createElement("span");
  chip.className = "chip";
  chip.setAttribute("aria-hidden", "true"); // read through `live` below, not twice
  // A live region only announces what is written into it after it is on screen: it is shown empty first and filled a
  // moment later (a region created already filled is silent).
  const live = doc.createElement("span");
  live.setAttribute("role", "status");
  live.className = "sr";
  const icon = doc.createElementNS(SVG, "svg");
  icon.setAttribute("viewBox", "0 0 24 24");
  icon.setAttribute("aria-hidden", "true");
  const label = doc.createElement("span");
  chip.append(icon, label);
  root.append(styleEl, chip, live);
  let announce: ReturnType<typeof setTimeout> | undefined;
  let target: OtpField | null = null;

  // Inline + !important: a page rule such as `div {…}` or `* {…}` must not move or hide the chip. The z-index is the one
  // value unique to this chip, so it lives in the shadow root (`:host`, !important) and not in the host's own style attribute.
  const style = (props: Record<string, string>) => {
    for (const [k, v] of Object.entries(props)) host.style.setProperty(k, v, "important");
  };
  style({ all: "initial", position: "fixed", "pointer-events": "none", display: "none" });

  // Inside the right end of a wide field (frame 7.5); below the field when it is narrow or split in boxes,
  // so the chip never covers the digits. ponytail: positioned on detect/scroll/resize, not on every layout shift.
  const place = () => {
    if (!target) return;
    const a = first(target).getBoundingClientRect();
    const b = last(target).getBoundingClientRect();
    const inside = !Array.isArray(target) && a.width >= 280;
    style(
      inside
        ? { top: `${a.top + (a.height - 32) / 2}px`, right: `${doc.documentElement.clientWidth - a.right + 4}px`, left: "auto" }
        : { top: `${b.bottom + 4}px`, left: `${a.left}px`, right: "auto" },
    );
  };
  // Scroll fires far more often than frames: one placement per animation frame, none while the chip is hidden.
  const win = doc.defaultView;
  let raf = 0;
  const follow = () => {
    if (raf || host.style.getPropertyValue("display") === "none") return;
    raf = win!.requestAnimationFrame(() => {
      raf = 0;
      place();
    });
  };
  win?.addEventListener("scroll", follow, true);
  win?.addEventListener("resize", follow);

  return {
    host,
    root,
    get state() {
      return host.style.getPropertyValue("display") === "none" ? null : (chip.dataset.state as ChipState);
    },
    show(to: OtpField, state: ChipState) {
      target = to;
      chip.dataset.state = state;
      label.textContent = TEXT[state];
      live.textContent = "";
      clearTimeout(announce);
      announce = setTimeout(() => (live.textContent = TEXT[state]), 100);
      icon.replaceChildren(
        ...ICON[state].map(([tag, attrs]) => {
          const n = doc.createElementNS(SVG, tag);
          for (const [k, v] of Object.entries(attrs)) n.setAttribute(k, v);
          return n;
        }),
      );
      if (!host.isConnected) doc.documentElement.appendChild(host);
      style({ display: "block" });
      place();
    },
    hide() {
      style({ display: "none" });
    },
    place,
  };
}
