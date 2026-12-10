import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import LZString from "lz-string";
import { ExcalidrawPreviewGenerator, previewPathFor } from "../src/excalidrawPreview.js";
import { decompressFromBase64Bounded } from "../src/boundedLz.js";

const vault = fs.mkdtempSync(path.join(os.tmpdir(), "flareins-excalidraw-"));
const sourcePath = "Excalidraw/preview-test.excalidraw.md";
const scene = {
  type: "excalidraw",
  version: 2,
  elements: [
    {
      type: "rectangle",
      x: 20,
      y: 30,
      width: 240,
      height: 120,
      strokeColor: "#1e1e1e",
      backgroundColor: "#fff3bf",
      strokeWidth: 2,
      opacity: 100,
    },
    {
      type: "arrow",
      x: 280,
      y: 90,
      width: 120,
      height: 20,
      points: [[0, 0], [120, 20]],
      strokeColor: "#1e1e1e",
      strokeWidth: 2,
      opacity: 100,
    },
    {
      type: "text",
      x: 50,
      y: 70,
      width: 160,
      height: 28,
      text: "Preview",
      fontSize: 20,
      textAlign: "left",
      strokeColor: "#1e1e1e",
      opacity: 100,
    },
    {
      type: "rectangle",
      x: 420,
      y: 30,
      width: 40,
      height: 120,
      angle: Math.PI / 2,
      strokeColor: "#c92a2a",
      backgroundColor: "transparent",
      strokeWidth: 2,
      opacity: 100,
    },
  ],
  appState: { viewBackgroundColor: "#ffffff" },
  files: {},
};
const compressed = LZString.compressToBase64(JSON.stringify(scene));
assert.equal(
  decompressFromBase64Bounded(compressed, 10_000),
  LZString.decompressFromBase64(compressed),
);
const bomb = LZString.compressToBase64("A".repeat(4096));
assert.throws(
  () => decompressFromBase64Bounded(bomb, 1024),
  /exceeds limit/,
);
const markdown = `---\nexcalidraw-plugin: parsed\n---\n## Drawing\n\`\`\`compressed-json\n${compressed}\n\`\`\`\n`;

const generator = new ExcalidrawPreviewGenerator(vault);
const preview = await generator.generate(sourcePath, markdown);
assert.equal(preview, previewPathFor(sourcePath));
const svg = fs.readFileSync(path.join(vault, preview!), "utf8");
assert.match(svg, /<svg/);
assert.match(svg, /<rect/);
assert.match(svg, />Preview</);
assert.match(svg, /<polyline/);
assert.match(svg, /rotate\(90 /);
assert.match(svg, /fill="context-stroke"/);

generator.delete(sourcePath);
assert.equal(fs.existsSync(path.join(vault, preview!)), false);
fs.rmSync(vault, { recursive: true, force: true });
console.log("Excalidraw SVG preview checks passed");
