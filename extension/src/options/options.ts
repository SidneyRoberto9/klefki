// Options: relay address (validated here and again in the service worker) and the paired phone.
import type { Message, RelayReply, Snapshot } from "../messages.ts";
import { normalizeRelay } from "../store.ts";
import { UNPAIR_NOTE } from "../texts.ts";

const send = <T>(m: Message): Promise<T> => chrome.runtime.sendMessage(m);
const $ = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const input = $<HTMLInputElement>("relay");
const msg = $("relay-msg");
const paired = $("paired");
const forget = $<HTMLButtonElement>("forget");

$("version").textContent = `Versão ${chrome.runtime.getManifest().version}`;

const say = (text: string, invalid: boolean) => {
  msg.textContent = text;
  if (invalid) input.setAttribute("aria-invalid", "true");
  else input.removeAttribute("aria-invalid");
};

const load = async () => {
  const s = await send<Snapshot>({ type: "state" });
  input.value = s.relay;
  paired.textContent = s.device ? `${s.device}, pareado${s.legacy ? " sem código de confirmação" : ""}` : "Nenhum celular pareado.";
  forget.hidden = !s.device;
  $("unpair-note").textContent = s.device ? UNPAIR_NOTE : "";
};

forget.addEventListener("click", async () => {
  if (!confirm(`Esquecer o pareamento neste navegador?\n\n${UNPAIR_NOTE}`)) return;
  await send({ type: "unpair" });
  await load();
});

$("relay-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!normalizeRelay(input.value)) return say("Use um endereço https (ou http://localhost para testes).", true);
  const r = await send<RelayReply>({ type: "relay:set", url: input.value });
  say(r.ok ? "Salvo." : "Endereço inválido.", !r.ok);
  if (r.ok) input.value = r.relay;
});

void load();
