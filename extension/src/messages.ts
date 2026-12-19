// Internal message contract. Popup, options page and content script talk to the background with these.
export type PopupState =
  | "unpaired"
  | "pairing"
  | "confirm" // a phone's reply is on screen waiting for the click: with its code (v2) or without one (v1)
  | "revoked" // v2: the phone removed this computer (unpaired since)
  | "idle"
  | "waiting"
  | "filled"
  | "expired"
  | "nomatch"
  | "notfilled"
  | "nofield"
  | "offline";

export type Snapshot = {
  state: PopupState;
  device: string | null; // paired phone name
  pairedAt: number | null; // epoch ms
  site: string | null; // host of the request origin (or of the active tab for `nofield`)
  deadline: number | null; // `waiting`: epoch ms when the request stops being valid
  pairUri: string | null; // `pairing`: klefki://pair?... shown as QR
  pairExpiresAt: number | null; // `pairing`: epoch ms when the QR is replaced
  sas: string | null; // `confirm`: the 6 digits both screens show
  confirmed: boolean; // `confirm`: "Os códigos são iguais" was clicked here; waiting for the phone
  peer: string | null; // `confirm`: the name the replying phone gave
  legacy: boolean; // paired (or `confirm` for a reply) with protocol v1, an app before v0.5.0: no confirmation code
  relay: string; // relay used for the NEXT pairing
  tabId: number | null; // tab that owns the open request
  moved: boolean; // `notfilled`: the tab left the request origin (otherwise there was no free field to fill)
};

// Anyone -> background. From a content script only `field`, `request` and `request:cancel` are accepted, and tab and
// origin are taken from the sender (payload `tabId`/`origin` ignored). Extension pages must send `tabId` themselves.
export type Message =
  | { type: "state"; tabId?: number }
  | { type: "pair:start" }
  | { type: "pair:confirm" } // the person saw the same code on both screens (v2) or chose "Parear mesmo assim" (v1)
  | { type: "pair:cancel" } // the codes differ, or the person gave up: new QR
  | { type: "unpair" }
  | { type: "request"; tabId?: number; origin: string }
  | { type: "retry" }
  | { type: "request:cancel" }
  | { type: "field"; found: boolean }
  | { type: "relay:set"; url: string };

export type RequestReply = { ok: true; id: string } | { ok: false; error: "unpaired" | "origin" | "superseded" | "busy" };
export type RelayReply = { ok: true; relay: string } | { ok: false; error: string };

// Background -> content script (tabs.sendMessage).
export type ToContent =
  | { type: "arm"; nonce: string } // sent when a request starts: the `fill` that answers it must carry this nonce
  | { type: "fill"; code: string; origin: string; nonce: string } // reply: FillReply
  | { type: "probe" } // reply: ProbeReply (the worker forgot which tabs have a field)
  | { type: "cancelled" }; // reply ignored
export type FillReply = { filled: boolean };
export type ProbeReply = { found: boolean };
