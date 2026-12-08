import fs from "node:fs";
import path from "node:path";
import { decompressFromBase64Bounded } from "./boundedLz.js";
import {
  assertNoSymbolicLinks,
  ensureSafeDirectory,
  replaceFileSync,
} from "./pathSafety.js";

interface ExcalidrawFile {
  dataURL?: string;
  mimeType?: string;
}

interface ExcalidrawElement {
  type: string;
  x: number;
  y: number;
  width: number;
  height: number;
  angle?: number;
  strokeColor?: string;
  backgroundColor?: string;
  strokeWidth?: number;
  strokeStyle?: string;
  opacity?: number;
  points?: number[][];
  text?: string;
  fontSize?: number;
  textAlign?: string;
  fileId?: string;
  isDeleted?: boolean;
}

interface ExcalidrawScene {
  elements?: ExcalidrawElement[];
  appState?: { viewBackgroundColor?: string };
  files?: Record<string, ExcalidrawFile>;
}

const DRAWING_BLOCK = /```(compressed-json|json)\s*\n([\s\S]*?)\n```/i;
const MAX_SOURCE_BYTES = 20 * 1024 * 1024;
const MAX_COMPRESSED_BYTES = 8 * 1024 * 1024;
const MAX_ELEMENTS = 10_000;
const MAX_TOTAL_POINTS = 200_000;
const MAX_SVG_BYTES = 32 * 1024 * 1024;
const MAX_EMBEDDED_IMAGE_CHARS = 8 * 1024 * 1024;
const MAX_TOTAL_EMBEDDED_IMAGE_CHARS = 16 * 1024 * 1024;
const MAX_COORDINATE = 1_000_000;
const SAFE_IMAGE_DATA_URL = /^data:image\/(?:png|jpe?g|gif|webp|avif|bmp);base64,/i;

/** Generates and caches lightweight SVG previews for Excalidraw markdown files. */
export class ExcalidrawPreviewGenerator {
  constructor(private readonly vaultRoot: string) {}

  async generate(relativePath: string, content: string): Promise<string | null> {
    if (!isExcalidrawPath(relativePath)) return null;
    if (Buffer.byteLength(content, "utf8") > MAX_SOURCE_BYTES) {
      throw new Error("Excalidraw file exceeds preview size limit");
    }
    const match = DRAWING_BLOCK.exec(content);
    if (!match) return null;
    const encoding = match[1].toLowerCase();
    const raw = match[2].replace(/\s+/g, "");
    if (Buffer.byteLength(raw, "utf8") > MAX_COMPRESSED_BYTES) {
      throw new Error("Excalidraw compressed scene exceeds size limit");
    }
    const json = encoding === "json"
      ? match[2].trim()
      : decompressFromBase64Bounded(raw, MAX_SOURCE_BYTES);
    if (!json) throw new Error("cannot decompress Excalidraw drawing");
    if (Buffer.byteLength(json, "utf8") > MAX_SOURCE_BYTES) {
      throw new Error("Excalidraw scene exceeds preview size limit");
    }
    const scene = JSON.parse(json) as ExcalidrawScene;
    if ((scene.elements?.length ?? 0) > MAX_ELEMENTS) {
      throw new Error("Excalidraw scene contains too many elements");
    }
    let totalPoints = 0;
    for (const element of scene.elements ?? []) {
      totalPoints += Array.isArray(element.points) ? element.points.length : 0;
      if (totalPoints > MAX_TOTAL_POINTS) {
        throw new Error("Excalidraw scene contains too many points");
      }
    }
    const svg = renderScene(scene);
    if (Buffer.byteLength(svg, "utf8") > MAX_SVG_BYTES) {
      throw new Error("Excalidraw preview exceeds output size limit");
    }
    const previewPath = previewPathFor(relativePath);
    const absolute = this.resolve(previewPath);
    ensureSafeDirectory(this.vaultRoot, path.dirname(absolute), "preview");
    if (fs.existsSync(absolute) && fs.readFileSync(absolute, "utf8") === svg) return previewPath;
    const temporary = `${absolute}.${Date.now()}.tmp`;
    try {
      fs.writeFileSync(temporary, svg, "utf8");
      replaceFileSync(temporary, absolute);
    } catch (error) {
      try { fs.unlinkSync(temporary); } catch {}
      throw error;
    }
    return previewPath;
  }

  delete(relativePath: string): void {
    if (!isExcalidrawPath(relativePath)) return;
    try {
      const preview = this.resolve(previewPathFor(relativePath));
      if (fs.existsSync(preview)) fs.unlinkSync(preview);
    } catch {
      // Preview cleanup is best effort.
    }
  }

  private resolve(relative: string): string {
    const root = path.resolve(this.vaultRoot);
    const absolute = path.resolve(root, relative);
    assertNoSymbolicLinks(root, absolute, "preview");
    return absolute;
  }
}

export function previewPathFor(sourcePath: string): string {
  const normalized = sourcePath.replace(/\\/g, "/").replace(/^\/+/, "");
  const parts = normalized.split("/");
  if (!isExcalidrawPath(normalized) || parts.some((part) => part === ".." || part === ".")) {
    throw new Error("invalid Excalidraw path");
  }
  return `attachments/excalidraw-previews/${normalized.replace(/\.excalidraw\.md$/i, ".svg")}`;
}

export function isExcalidrawPath(value: string): boolean {
  return value.toLowerCase().endsWith(".excalidraw.md");
}

function renderScene(scene: ExcalidrawScene): string {
  const elements = (scene.elements ?? []).filter((element) => !element.isDeleted);
  const bounds = sceneBounds(elements);
  const padding = 24;
  const width = Math.max(320, bounds.maxX - bounds.minX + padding * 2);
  const height = Math.max(180, bounds.maxY - bounds.minY + padding * 2);
  const background = safeColor(scene.appState?.viewBackgroundColor, "#ffffff");
  const budget = { embeddedImageChars: MAX_TOTAL_EMBEDDED_IMAGE_CHARS };
  const body = elements
    .map((element) => renderElement(element, scene.files ?? {}, budget))
    .join("");
  return [
    `<svg xmlns="http://www.w3.org/2000/svg" width="${Math.ceil(width)}" height="${Math.ceil(height)}" `,
    `viewBox="${bounds.minX - padding} ${bounds.minY - padding} ${width} ${height}">`,
    `<defs>`,
    `<marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto"><path d="M 0 0 L 10 5 L 0 10 z" fill="context-stroke"/></marker>`,
    `</defs>`,
    `<rect x="${bounds.minX - padding}" y="${bounds.minY - padding}" width="${width}" height="${height}" fill="${background}"/>`,
    body,
    `</svg>`,
  ].join("");
}

function renderElement(
  element: ExcalidrawElement,
  files: Record<string, ExcalidrawFile>,
  budget: { embeddedImageChars: number }
): string {
  const width = positive(element.width);
  const height = positive(element.height);
  if (width <= 0 || height <= 0) {
    if (element.type === "line" || element.type === "arrow" || element.type === "freedraw") {
      return renderLinear(element);
    }
    if (element.type === "text" && element.text) return renderText(element);
    return "";
  }

  const x = finite(element.x);
  const y = finite(element.y);
  const angle = finite(element.angle);
  const degrees = angle * 180 / Math.PI;
  const transform = angle === 0 ? "" : ` transform="rotate(${degrees} ${x + width / 2} ${y + height / 2})"`;
  const style = commonStyle(element);
  const opacity = ` opacity="${clamp(finite(element.opacity, 100), 0, 100) / 100}"`;

  switch (element.type) {
    case "rectangle":
      return `<rect x="${x}" y="${y}" width="${width}" height="${height}"${style}${opacity}${transform}/>`;
    case "diamond": {
      const points = [
        `${x + width / 2},${y}`,
        `${x + width},${y + height / 2}`,
        `${x + width / 2},${y + height}`,
        `${x},${y + height / 2}`,
      ].join(" ");
      return `<polygon points="${points}"${style}${opacity}${transform}/>`;
    }
    case "ellipse":
      return `<ellipse cx="${x + width / 2}" cy="${y + height / 2}" rx="${width / 2}" ry="${height / 2}"${style}${opacity}${transform}/>`;
    case "image": {
      const dataUrl = element.fileId ? files[element.fileId]?.dataURL : undefined;
      if (
        !dataUrl ||
        dataUrl.length > MAX_EMBEDDED_IMAGE_CHARS ||
        dataUrl.length > budget.embeddedImageChars ||
        !SAFE_IMAGE_DATA_URL.test(dataUrl)
      ) {
        return `<rect x="${x}" y="${y}" width="${width}" height="${height}" fill="#f3f3f3" stroke="#999"${opacity}${transform}/>`;
      }
      budget.embeddedImageChars -= dataUrl.length;
      return `<image x="${x}" y="${y}" width="${width}" height="${height}" href="${escapeXml(dataUrl)}" preserveAspectRatio="xMidYMid meet"${opacity}${transform}/>`;
    }
    case "text":
      return renderText(element);
    case "line":
    case "arrow":
    case "freedraw":
      return renderLinear(element);
    default:
      return `<rect x="${x}" y="${y}" width="${width}" height="${height}" fill="none" stroke="#999" stroke-dasharray="4 4"${opacity}${transform}/>`;
  }
}

function renderText(element: ExcalidrawElement): string {
  const text = element.text ?? "";
  if (!text) return "";
  const x = finite(element.x);
  const y = finite(element.y);
  const fontSize = clamp(positive(element.fontSize) || 16, 8, 512);
  const anchor = element.textAlign === "center" ? "middle" : element.textAlign === "right" ? "end" : "start";
  const anchorX = element.textAlign === "center" ? positive(element.width) / 2 : element.textAlign === "right" ? positive(element.width) : 0;
  const angle = finite(element.angle);
  const transform = `translate(${x} ${y})${angle === 0 ? "" : ` rotate(${angle * 180 / Math.PI} ${positive(element.width) / 2} ${positive(element.height) / 2})`}`;
  const lines = text.split("\n");
  const tspans = lines.map((line, index) =>
    `<tspan x="${anchorX}" dy="${index === 0 ? fontSize : fontSize * 1.25}">${escapeXml(line)}</tspan>`
  ).join("");
  const color = safeColor(element.strokeColor, "#1e1e1e");
  const opacity = clamp(finite(element.opacity, 100), 0, 100) / 100;
  return `<text transform="${transform}" font-family="Segoe UI, sans-serif" font-size="${fontSize}" text-anchor="${anchor}" fill="${color}" opacity="${opacity}">${tspans}</text>`;
}

function renderLinear(element: ExcalidrawElement): string {
  const points = (element.points ?? []).filter((point) => point.length >= 2);
  if (points.length < 2) return "";
  const x = finite(element.x);
  const y = finite(element.y);
  const angle = finite(element.angle);
  const transform = `translate(${x} ${y})${angle === 0 ? "" : ` rotate(${angle * 180 / Math.PI} ${positive(element.width) / 2} ${positive(element.height) / 2})`}`;
  const color = safeColor(element.strokeColor, "#1e1e1e");
  const width = clamp(positive(element.strokeWidth) || 2, 1, 64);
  const opacity = clamp(finite(element.opacity, 100), 0, 100) / 100;
  const dash = element.strokeStyle === "dashed" ? ` stroke-dasharray="8 6"` : element.strokeStyle === "dotted" ? ` stroke-dasharray="2 4"` : "";
  const marker = element.type === "arrow" ? ` marker-end="url(#arrow)"` : "";
  const pathPoints = points.map((point) => `${finite(point[0])},${finite(point[1])}`).join(" ");
  return `<polyline transform="${transform}" points="${pathPoints}" fill="none" stroke="${color}" stroke-width="${width}" stroke-linecap="round" stroke-linejoin="round"${dash}${marker} opacity="${opacity}"/>`;
}

function commonStyle(element: ExcalidrawElement): string {
  const fill = element.backgroundColor === "transparent" || !element.backgroundColor
    ? "none"
    : safeColor(element.backgroundColor, "none");
  const stroke = safeColor(element.strokeColor, "#1e1e1e");
  const strokeWidth = clamp(positive(element.strokeWidth) || 2, 1, 64);
  const dash = element.strokeStyle === "dashed" ? ` stroke-dasharray="8 6"` : element.strokeStyle === "dotted" ? ` stroke-dasharray="2 4"` : "";
  return ` fill="${fill}" stroke="${stroke}" stroke-width="${strokeWidth}"${dash}`;
}

function sceneBounds(elements: ExcalidrawElement[]): { minX: number; minY: number; maxX: number; maxY: number } {
  if (elements.length === 0) return { minX: 0, minY: 0, maxX: 320, maxY: 180 };
  let minX = Number.POSITIVE_INFINITY;
  let minY = Number.POSITIVE_INFINITY;
  let maxX = Number.NEGATIVE_INFINITY;
  let maxY = Number.NEGATIVE_INFINITY;
  for (const element of elements) {
    const x = finite(element.x);
    const y = finite(element.y);
    const width = positive(element.width);
    const height = positive(element.height);
    const angle = finite(element.angle);
    const centerX = x + width / 2;
    const centerY = y + height / 2;
    const cos = Math.cos(angle);
    const sin = Math.sin(angle);
    const corners = [
      [x, y],
      [x + width, y],
      [x + width, y + height],
      [x, y + height],
    ].map(([pointX, pointY]) => {
      const dx = pointX - centerX;
      const dy = pointY - centerY;
      return [
        centerX + dx * cos - dy * sin,
        centerY + dx * sin + dy * cos,
      ];
    });
    for (const [cornerX, cornerY] of corners) {
      minX = Math.min(minX, cornerX);
      minY = Math.min(minY, cornerY);
      maxX = Math.max(maxX, cornerX);
      maxY = Math.max(maxY, cornerY);
    }
  }
  if (!Number.isFinite(minX)) return { minX: 0, minY: 0, maxX: 320, maxY: 180 };
  return { minX, minY, maxX: Math.max(maxX, minX + 1), maxY: Math.max(maxY, minY + 1) };
}

function safeColor(value: string | undefined, fallback: string): string {
  return value && /^#(?:[0-9a-f]{3}|[0-9a-f]{4}|[0-9a-f]{6}|[0-9a-f]{8})$/i.test(value)
    ? value
    : fallback;
}

function positive(value: number | undefined): number {
  return Number.isFinite(value) && Number(value) > 0
    ? Math.min(MAX_COORDINATE, Number(value))
    : 0;
}

function finite(value: number | undefined, fallback = 0): number {
  return Number.isFinite(value)
    ? Math.max(-MAX_COORDINATE, Math.min(MAX_COORDINATE, Number(value)))
    : fallback;
}

function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

function escapeXml(value: string): string {
  return value
    .replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/g, "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&apos;");
}
