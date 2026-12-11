import { createHash } from "node:crypto";

/**
 * Stable text form used to break ties in record-level sync. Mirrors
 * `core-org/.../CanonicalContent.kt`; both platforms must hash identically.
 */
export function normalizeContent(text: string): string {
  const lines = text.replace(/\r\n/g, "\n").replace(/\r/g, "\n").split("\n");
  const trimmed = lines.map((line) => line.replace(/[ \t]+$/g, ""));
  let end = trimmed.length - 1;
  while (end >= 0 && trimmed[end].length === 0) end--;
  if (end < 0) return "";
  return `${trimmed.slice(0, end + 1).join("\n")}\n`;
}

export function canonicalHash(text: string): string {
  return createHash("sha256").update(normalizeContent(text), "utf8").digest("hex");
}

/** Lexicographic ordering of the canonical hash; smaller wins. */
export function canonicalSortedFirst(a: string, b: string): string {
  const left = normalizeContent(a);
  const right = normalizeContent(b);
  if (left === right) return left;
  return canonicalHash(left) <= canonicalHash(right) ? left : right;
}
