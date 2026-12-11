import type { Message } from "./protocol.js";

export function isPairingField(value: unknown, maxLength: number): value is string {
  return typeof value === "string" && value.trim().length > 0 && value.length <= maxLength;
}

export function estimateMessageBytes(message: Message): number {
  if ("content" in message && typeof message.content === "string") {
    return Buffer.byteLength(message.content, "utf8") + 512;
  }
  if ("snapshots" in message && Array.isArray(message.snapshots)) {
    let bytes = 512;
    for (const snapshot of message.snapshots) {
      if (typeof snapshot?.content === "string") {
        bytes += Buffer.byteLength(snapshot.content, "utf8") + 512;
      }
    }
    return bytes;
  }
  return Buffer.byteLength(JSON.stringify(message), "utf8");
}
