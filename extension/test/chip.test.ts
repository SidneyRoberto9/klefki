import { test } from "node:test";
import assert from "node:assert/strict";
import { parseHTML } from "linkedom";
import { createChip } from "../src/content/chip.ts";

const chipOn = () => {
  const { document } = parseHTML("<!doctype html><html><body><input id=a></body></html>");
  const chip = createChip(document as unknown as Document, ":root{--x:1}");
  chip.show(document.getElementById("a") as HTMLInputElement, "detected");
  return { document, chip };
};

test("the chip has no fixed tag, id, class or attribute a page could query for", () => {
  const { document, chip } = chipOn();
  assert.ok(!document.querySelector("klefki-chip"));
  assert.equal(chip.host.tagName.toLowerCase(), "div"); // the same element name as any page container
  assert.deepEqual([...chip.host.attributes].map((a) => a.name), ["style"]);
  assert.equal(chip.host.isConnected, true);
});
