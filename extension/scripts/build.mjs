// Bundles the extension into dist/chrome and dist/firefox (same files, different manifest background).
import { build } from "esbuild";
import { cpSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import wawoff2 from "wawoff2";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const at = (...p) => join(root, ...p);
const fonts = at("..", "shared", "src", "commonMain", "composeResources");

rmSync(at("dist"), { recursive: true, force: true });
const out = at("dist", "chrome");
mkdirSync(out, { recursive: true });

await build({
  entryPoints: {
    background: at("src/background.ts"),
    content: at("src/content/content.ts"),
    "popup/popup": at("src/popup/popup.ts"),
    "options/options": at("src/options/options.ts"),
  },
  outdir: out,
  bundle: true,
  format: "iife", // no module loading in the service worker, content script or pages
  target: ["chrome116", "firefox124"],
  loader: { ".css": "text" },
  logLevel: "warning",
});

cpSync(at("icons"), join(out, "icons"), { recursive: true });
cpSync(at("src/ui.css"), join(out, "ui.css"));
for (const page of ["popup", "options"]) {
  for (const f of [`${page}.html`, `${page}.css`]) cpSync(at("src", page, f), join(out, page, f), { force: true });
}
mkdirSync(join(out, "fonts"), { recursive: true });
for (const f of ["JetBrainsMono-Regular", "JetBrainsMono-SemiBold"]) {
  // The fonts are most of the package and only the popup and options use them: ship them as WOFF2 (about a third the size).
  writeFileSync(join(out, "fonts", `${f}.woff2`), await wawoff2.compress(readFileSync(join(fonts, "font", `${f}.ttf`))));
}
cpSync(join(fonts, "files", "OFL.txt"), join(out, "fonts", "OFL.txt")); // JetBrains Mono license

const base = JSON.parse(readFileSync(at("manifest.base.json"), "utf8"));
if (process.env.KLEFKI_VERSION) base.version = process.env.KLEFKI_VERSION; // set by the release workflow
const manifests = {
  chrome: { ...base, minimum_chrome_version: "116", background: { service_worker: "background.js" } }, // AbortSignal.any
  firefox: {
    ...base,
    background: { scripts: ["background.js"] },
    browser_specific_settings: {
      gecko: { id: "klefki@sid.dev", strict_min_version: "140.0", data_collection_permissions: { required: ["none"] } },
      gecko_android: { strict_min_version: "142.0" }, // data_collection_permissions arrived on Android in 142
    },
  },
};
cpSync(out, at("dist", "firefox"), { recursive: true });
for (const [name, m] of Object.entries(manifests)) {
  writeFileSync(at("dist", name, "manifest.json"), JSON.stringify(m, null, 2) + "\n");
}
console.log("built dist/chrome and dist/firefox");
