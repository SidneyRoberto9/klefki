// Options: relay address (validated here and again in the service worker) and the paired phone.
import type { Message, RelayReply, Snapshot } from "../messages.ts";
import { normalizeRelay } from "../store.ts";

const send = <T>(m: Message): Promise<T> => chrome.runtime.sendMessage(m);
const $ = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const input = $<HTMLInputElement>("relay");
const msg = $("relay-msg");
const paired = $("paired");
const forget = $<HTMLButtonElement>("forget");

const load = async () => {
  const s = await send<Snapshot>({ type: "state" });
  input.value = s.relay;
  paired.textContent = s.device ? `${s.device}, pareado` : "Nenhum celular pareado.";
  forget.hidden = !s.device;
};

forget.addEventListener("click", async () => {
  await send({ type: "unpair" });
  await load();
});

$("relay-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!normalizeRelay(input.value)) {
    msg.textContent = "Use um endereço https (ou http://localhost para testes).";
    return;
  }
  const r = await send<RelayReply>({ type: "relay:set", url: input.value });
  msg.textContent = r.ok ? "Salvo." : "Endereço inválido.";
  if (r.ok) input.value = r.relay;
});

void load();
