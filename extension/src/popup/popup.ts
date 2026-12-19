// Popup: one state at a time, drawn from the snapshot the service worker keeps (src/messages.ts).
import { renderSVG } from "uqr";
import type { Message, PopupState, RequestReply, Snapshot } from "../messages.ts";
import { UNPAIR_NOTE } from "../texts.ts";

const send = <T>(m: Message): Promise<T> => chrome.runtime.sendMessage(m);
const body = document.getElementById("body")!;
const deviceLabel = document.getElementById("device")!;
const status = document.getElementById("status")!; // the live region: what a state change says, without the countdown
let shown = "";
let tick: number | undefined;
let confirming = false; // "Desparear" was pressed and the confirmation is on screen
let backFromConfirm = false; // "Voltar" was pressed: the focus goes back to the button that opened the question
const FRESH_MS = 10 * 60_000; // a pairing this young still shows "Não foi você?"
const NEEDS_ACTION = new Set<PopupState>(["unpaired", "revoked", "expired", "nomatch", "notfilled", "nofield", "offline"]);

type Kid = Node | string;
const el = (tag: string, cls: string | null, ...kids: Kid[]) => {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  e.append(...kids);
  return e;
};
const strong = (t: string) => el("strong", null, t);

const ICONS = {
  phone: '<rect width="14" height="20" x="5" y="2" rx="2" ry="2"/><path d="M12 18h.01"/>',
  check: '<circle cx="12" cy="12" r="10"/><path d="m9 12 2 2 4-4"/>',
  clock: '<circle cx="12" cy="12" r="10"/><path d="M12 6v6l4 2"/>',
};
const icon = (name: keyof typeof ICONS) => {
  const doc = new DOMParser().parseFromString(
    `<svg xmlns="http://www.w3.org/2000/svg" class="i" viewBox="0 0 24 24" aria-hidden="true">${ICONS[name]}</svg>`,
    "image/svg+xml",
  );
  return document.importNode(doc.documentElement, true);
};

type Tone = "primary" | "secondary" | "ghost" | "danger";
const button = (label: string, tone: Tone, onClick: () => void) => {
  const b = el("button", "bt", label) as HTMLButtonElement;
  b.type = "button";
  b.dataset.tone = tone;
  b.addEventListener("click", onClick);
  return b;
};

const activeTab = async () => (await chrome.tabs.query({ active: true, currentWindow: true }))[0] as
  | { id?: number; url?: string }
  | undefined;

const askAgain = async () => {
  const tab = await activeTab();
  const origin = new URL(tab?.url ?? "about:blank").origin;
  if (tab?.id !== undefined && /^https?:/.test(origin)) await send<RequestReply>({ type: "request", tabId: tab.id, origin });
  await refresh();
};
const act = (m: Message) => async () => {
  await send(m);
  await refresh();
};
const month = ["jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez"];

const timer = (deadline: number) => {
  const fill = el("span", "fill");
  const sec = el("span", "sec");
  const root = el("div", "timer", el("span", "track", fill), sec);
  root.setAttribute("role", "timer");
  const draw = () => {
    const left = Math.max(0, deadline - Date.now());
    fill.style.transform = `scaleX(${left / 60_000})`;
    sec.textContent = `${Math.ceil(left / 1000)} s`;
    root.toggleAttribute("data-warn", left <= 5_000);
  };
  draw();
  tick = window.setInterval(draw, 250);
  return root;
};

const askUnpair = () => {
  confirming = true;
  void refresh();
};

const qr = (uri: string) => {
  const svg = renderSVG(uri, { ecc: "M", border: 2, whiteColor: "#e8e9eb", blackColor: "#0f1011" });
  const box = el("div", "qr");
  box.setAttribute("role", "img");
  box.setAttribute("aria-label", "QR de pareamento. Leia com o Klefki no celular.");
  box.dataset.pairUri = uri; // read by the end-to-end test
  box.append(document.importNode(new DOMParser().parseFromString(svg, "image/svg+xml").documentElement, true));
  return box;
};

const views = (s: Snapshot): Kid[] => {
  const site = s.site ?? "";
  switch (s.state) {
    case "unpaired":
      return [
        el("p", "title", "Parear com o celular"),
        el("p", "sub", "Leia o QR no Klefki para ligar este computador."),
        button("Parear", "primary", act({ type: "pair:start" })),
      ];
    case "pairing":
      return [
        el("p", "title", "Parear com o celular"),
        el(
          "div",
          "steps",
          el("div", null, "1.", el("span", null, "No Klefki: Ajustes › Computadores pareados › Parear computador")),
          el("div", null, "2.", el("span", null, "Aponte a câmera para este QR")),
        ),
        qr(s.pairUri ?? ""),
        el("p", "hint", "O QR vale por 2 min. O pareamento é cifrado de ponta a ponta."),
      ];
    case "confirm": {
      if (!s.sas)
        return [
          el("p", "title", `Parear com ${s.peer ?? "o celular"}?`),
          el("p", "sub", "Este pareamento não tem código de confirmação (versão antiga do Klefki no celular). Só continue se você acabou de ler o QR."),
          button("Parear mesmo assim", "primary", act({ type: "pair:confirm" })),
          button("Cancelar", "secondary", act({ type: "pair:cancel" })),
        ];
      const sas = s.sas;
      return [
        el("p", "title", "Confira se o código no celular é o mesmo"),
        el("p", "sas", `${sas.slice(0, 3)} ${sas.slice(3)}`),
        ...(s.confirmed
          ? [el("p", "sub", "Confirme também no celular para concluir.")]
          : [button("Os códigos são iguais", "primary", act({ type: "pair:confirm" }))]),
        button("Cancelar", "secondary", act({ type: "pair:cancel" })),
      ];
    }
    case "revoked":
      return [
        el("p", "title", "O pareamento foi removido no celular"),
        el("p", "sub", "Para usar de novo, pareie outra vez."),
        button("Parear", "primary", act({ type: "pair:start" })),
      ];
    case "idle": {
      if (confirming) {
        return [
          el("p", "title", "Desparear este computador?"),
          el("p", "sub", UNPAIR_NOTE),
          button("Voltar", "secondary", () => {
            confirming = false;
            backFromConfirm = true;
            void refresh();
          }),
          button("Desparear", "danger", async () => {
            confirming = false;
            await act({ type: "unpair" })();
          }),
        ];
      }
      const d = new Date(s.pairedAt ?? Date.now());
      const fresh = Date.now() - (s.pairedAt ?? 0) < FRESH_MS;
      const notYou = el("button", null, "Desparear");
      notYou.addEventListener("click", askUnpair);
      return [
        el("p", "title", "Nenhum pedido aberto"),
        el("p", "sub", "Quando uma página pedir o código, o pedido aparece aqui."),
        el("div", "device", icon("phone"), `Pareado com ${s.device ?? "o celular"}`, el("span", "when", `em ${d.getDate()} ${month[d.getMonth()]}`)),
        ...(s.legacy ? [el("p", "hint", "Pareamento sem código de confirmação. Atualize o Klefki no celular e pareie de novo.")] : []),
        ...(fresh ? [el("p", "sub", "Não foi você? ", notYou, ".")] : []),
        button("Desparear", "ghost", askUnpair),
      ];
    }
    case "waiting":
      return [
        el("p", "title", "Abra o Klefki no celular"),
        el("p", "sub", "Depois do desbloqueio, o código de ", strong(site), " entra neste campo."),
        timer(s.deadline ?? Date.now()),
        button("Cancelar pedido", "ghost", act({ type: "request:cancel" })),
      ];
    case "filled":
      return [
        el(
          "div",
          "row",
          el("span", "ok", icon("check")),
          el("div", null, el("p", "title", `Código preenchido em ${site}`), el("p", "sub", "Confira e envie o formulário.")),
        ),
      ];
    case "expired":
      return [
        el(
          "div",
          "row",
          el("span", "dim", icon("clock")),
          el("div", null, el("p", "title", "Pedido expirou"), el("p", "sub", "Ninguém abriu o app em 60 s.")),
        ),
        button("Pedir de novo", "secondary", askAgain),
      ];
    case "nomatch":
      return [
        el("p", "title", "O celular não tem conta para ", strong(site)),
        el("p", "sub", "Se o código deste site chega por SMS ou e-mail, ignore. Se você não abriu este site de propósito, feche a aba."),
        button("Fechar", "ghost", async () => {
          await send({ type: "request:cancel" });
          window.close();
        }),
      ];
    case "notfilled":
      return [
        el("p", "title", "Código não preenchido"),
        el("p", "sub", s.moved ? `A aba saiu de ${site} antes do código chegar.` : `Nenhum campo livre para preencher em ${site}.`),
        button("Pedir de novo", "secondary", askAgain),
      ];
    case "nofield":
      return [
        el("p", "title", "Nenhum campo de código nesta página"),
        el("p", "sub", "O código vai para o campo em foco."),
        button("Pedir código mesmo assim", "primary", askAgain),
      ];
    case "offline": {
      const options = el("button", null, "Opções");
      options.addEventListener("click", () => chrome.runtime.openOptionsPage());
      return [
        el("p", "title", "Sem conexão com o repasse"),
        el("p", "sub", "Confira o endereço em ", options, "."),
        button("Tentar de novo", "ghost", act({ type: "retry" })),
      ];
    }
  }
};

const refresh = async () => {
  const tab = await activeTab();
  const s = await send<Snapshot>({ type: "state", tabId: tab?.id });
  if (s.state !== "idle") confirming = false;
  const key = JSON.stringify([s, confirming]);
  if (key === shown) return;
  shown = key;
  window.clearInterval(tick);
  deviceLabel.textContent = s.device ? `${s.device} · pareado` : "não pareado";
  body.replaceChildren(...views(s));
  status.textContent = [...body.querySelectorAll(".title, .sub")].map((n) => n.textContent).join(". ");
  // The new state is announced by the live region (#body); a state that waits for a click also gets the focus, which the
  // replaced buttons took with them. The confirmation puts it on "Voltar", the safe answer.
  if (NEEDS_ACTION.has(s.state) || (s.state === "confirm" && !s.confirmed) || confirming || backFromConfirm) (body.querySelector("button.bt") as HTMLButtonElement | null)?.focus();
  backFromConfirm = false;
};

// The open port tells the service worker a popup is showing (it keeps renewing the QR) and pings on every change.
const connect = () => {
  const port = chrome.runtime.connect({ name: "popup" });
  port.onMessage.addListener(() => void refresh());
  port.onDisconnect.addListener(() => setTimeout(() => (connect(), void refresh()), 500)); // service worker restarted
};
connect();
void refresh();
