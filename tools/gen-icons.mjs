// Gera shared/.../ui/components/LucidePaths.kt a partir do lucide-static fixado em package.json.
// Uso (de qualquer pasta): cd tools && npm ci && npm run gen-icons
// O componente Icon do Doop (ch3l01fxsf) é a especificação visual: os ícones em que ele difere
// do lucide-static fixado ficam em doop-overrides.json (marcação copiada do Doop).
// Licença do Lucide (ISC) em shared/src/commonMain/composeResources/files/LUCIDE-LICENSE.txt.
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const dir = resolve(here, "node_modules/lucide-static");
const out = resolve(here, "../shared/src/commonMain/kotlin/dev/sid/klefki/ui/components/LucidePaths.kt");
const overrides = JSON.parse(readFileSync(resolve(here, "doop-overrides.json"), "utf8"));

// nome no Doop -> arquivo do Lucide (quando o nome mudou no Lucide)
const names = {
  copy: "copy", check: "check", plus: "plus", search: "search", x: "x", scan: "scan-line",
  qr: "qr-code", keyboard: "keyboard", "file-up": "file-up", lock: "lock",
  fingerprint: "fingerprint-pattern", "more-vertical": "ellipsis-vertical",
  "grip-vertical": "grip-vertical", trash: "trash", pencil: "pencil", eye: "eye",
  "eye-off": "eye-off", settings: "settings", "chevron-left": "chevron-left",
  "chevron-right": "chevron-right", "alert-triangle": "triangle-alert", clock: "clock",
  download: "download", upload: "upload", "shield-check": "shield-check", refresh: "refresh-cw",
  "camera-off": "camera-off", key: "key", "arrow-left": "arrow-left", paste: "clipboard-paste",
  info: "info", "circle-check": "circle-check", flashlight: "flashlight", code: "code-xml",
  "arrow-up": "arrow-up", delete: "delete", "share-2": "share-2", "external-link": "external-link",
  "chevron-up": "chevron-up", "chevron-down": "chevron-down", folder: "folder",
  "folder-plus": "folder-plus", "folder-input": "folder-input", ungroup: "ungroup",
  camera: "camera", laptop: "laptop", globe: "globe", send: "send", unlink: "unlink",
  puzzle: "puzzle", "scan-face": "scan-face", smartphone: "smartphone", link: "link", cloud: "cloud", "cloud-off": "cloud-off", history: "history", pin: "pin", "pin-off": "pin-off",
};

const attrs = (tag) => Object.fromEntries([...tag.matchAll(/([\w-]+)=["']([^"']*)["']/g)].map((m) => [m[1], m[2]]));
const n = (v, d = 0) => (v === undefined ? d : Number(v));

function toPath(tag, a) {
  if (tag === "path") return a.d;
  if (tag === "line") return `M${a.x1} ${a.y1}L${a.x2} ${a.y2}`;
  if (tag === "circle") {
    const [cx, cy, r] = [n(a.cx), n(a.cy), n(a.r)];
    return `M${cx - r} ${cy}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0`;
  }
  if (tag === "rect") {
    const [x, y, w, h] = [n(a.x), n(a.y), n(a.width), n(a.height)];
    const rx = Math.min(n(a.rx, n(a.ry)), w / 2);
    const ry = Math.min(n(a.ry, rx), h / 2);
    return `M${x + rx} ${y}h${w - 2 * rx}a${rx} ${ry} 0 0 1 ${rx} ${ry}v${h - 2 * ry}a${rx} ${ry} 0 0 1 ${-rx} ${ry}h${-(w - 2 * rx)}a${rx} ${ry} 0 0 1 ${-rx} ${-ry}v${-(h - 2 * ry)}a${rx} ${ry} 0 0 1 ${rx} ${-ry}z`;
  }
  throw new Error(`elemento não suportado: ${tag}`);
}

const version = JSON.parse(readFileSync(`${dir}/package.json`, "utf8")).version;
const rows = Object.entries(names).map(([name, file]) => {
  const svg = overrides[name] ?? readFileSync(`${dir}/icons/${file}.svg`, "utf8");
  const ds = [...svg.matchAll(/<(path|line|circle|rect)\b([^>]*?)\/?>/g)].map((m) => toPath(m[1], attrs(m[2])));
  return `    "${name}" to listOf(${ds.map((d) => `"${d}"`).join(", ")}),`;
});

writeFileSync(
  out,
  `// Gerado por tools/gen-icons.mjs a partir de lucide-static ${version} (ISC) e doop-overrides.json. Não edite.
package dev.sid.klefki.ui.components

internal val lucidePaths: Map<String, List<String>> = mapOf(
${rows.join("\n")}
)
`,
);
console.log(`${rows.length} ícones, lucide-static ${version}, ${Object.keys(overrides).length} do Doop`);
