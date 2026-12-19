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

test("the status text is set after the live region is on screen, so it is announced", async () => {
  const { chip } = chipOn();
  const live = chip.root.querySelector("[role=status]")!;
  assert.equal(live.textContent, "", "an announcement needs a region that was there empty first");
  await new Promise((r) => setTimeout(r, 150));
  assert.equal(live.textContent, "Abra o Klefki no celular");
  assert.equal(chip.root.querySelector(".chip")!.getAttribute("aria-hidden"), "true", "the visible copy is not read twice");
});

test("the chip has no fixed tag, id, class or attribute a page could query for", () => {
  const { document, chip } = chipOn();
  assert.ok(!document.querySelector("klefki-chip"));
  assert.equal(chip.host.tagName.toLowerCase(), "div"); // the same element name as any page container
  assert.deepEqual([...chip.host.attributes].map((a) => a.name), ["style"]);
  assert.equal(chip.host.isConnected, true);
});

test("the host carries no unique inline value a page could select on; its styling lives in the shadow root", () => {
  const { chip } = chipOn();
  const inline = chip.host.getAttribute("style") ?? "";
  assert.doesNotMatch(inline, /2147483647|z-index/);
  assert.match(chip.root.querySelector("style")!.textContent ?? "", /z-index:\s*2147483647/);
});
