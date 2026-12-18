import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const read = (f: string) => readFileSync(new URL(`../src/${f}`, import.meta.url), "utf8");
const token = (name: string) => /#[0-9a-f]{6}/i.exec(new RegExp(`--${name}:\\s*(#[0-9a-f]{6})`, "i").exec(read("ui.css"))?.[0] ?? "")![0];

const luminance = (hex: string) => {
  const [r, g, b] = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
};
const ratio = (a: string, b: string) => {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
};

test("the outline of a control is at least 3:1 against the page and against its own fill", () => {
  const line = token("color-control-line");
  assert.ok(ratio(line, token("color-surface-2")) >= 3, "against the input fill");
  assert.ok(ratio(line, token("color-ground")) >= 3, "against the section behind it");
  assert.ok(ratio(token("color-line"), token("color-ground")) < 3, "the decorative line stays as it is");
});

test("the options input uses that outline", () => {
  assert.match(read("options/options.css"), /input\s*\{[^}]*border:\s*1px solid var\(--color-control-line\)/);
});
