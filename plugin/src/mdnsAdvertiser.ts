import dgram from "node:dgram";
import os from "node:os";
import { selectLanAddress } from "./lanAddress.js";
import { SERVICE_DOMAIN, SERVICE_TYPE } from "./protocol.js";
import { resolvedDeviceName } from "./deviceName.js";
import { UdpRateLimiter } from "./udpRateLimiter.js";

const MDNS_ADDR = "224.0.0.251";
const MDNS_PORT = 5353;

const TYPE_A = 1;
const TYPE_PTR = 12;
const TYPE_TXT = 16;
const TYPE_SRV = 33;
const CLASS_IN = 1;
const CLASS_CACHE_FLUSH = 0x8001;
const MAX_QUESTIONS = 32;

interface Question {
  name: string;
  type: number;
}

/** Minimal DNS name codec with bounded compression-pointer support. */
function decodeName(
  buf: Buffer,
  offset: number,
  depth = 0,
  visited = new Set<number>()
): { name: string; next: number } {
  if (depth > 8 || offset < 0 || offset >= buf.length || visited.has(offset)) {
    throw new Error("invalid DNS name");
  }
  visited.add(offset);
  const labels: string[] = [];
  let cursor = offset;
  while (cursor < buf.length) {
    const len = buf[cursor];
    if (len === 0) return { name: [...labels, ""].join("."), next: cursor + 1 };
    if ((len & 0xc0) === 0xc0) {
      if (cursor + 1 >= buf.length) throw new Error("truncated DNS pointer");
      const pointer = ((len & 0x3f) << 8) | buf[cursor + 1];
      const target = decodeName(buf, pointer, depth + 1, visited);
      return { name: [...labels, target.name].join("."), next: cursor + 2 };
    }
    if ((len & 0xc0) !== 0 || len > 63 || cursor + 1 + len > buf.length) {
      throw new Error("invalid DNS label");
    }
    labels.push(buf.subarray(cursor + 1, cursor + 1 + len).toString("utf8"));
    cursor += 1 + len;
    if (labels.length > 128) throw new Error("DNS name too long");
  }
  throw new Error("truncated DNS name");
}

function encodeName(name: string): Buffer {
  const chunks: Buffer[] = [];
  let encodedBytes = 1;
  for (const label of name.split(".")) {
    if (!label) continue;
    const bytes = Buffer.from(label, "utf8");
    if (bytes.length === 0 || bytes.length > 63) {
      throw new Error("invalid DNS label length");
    }
    encodedBytes += 1 + bytes.length;
    if (encodedBytes > 255) throw new Error("DNS name too long");
    chunks.push(Buffer.from([bytes.length]), bytes);
  }
  chunks.push(Buffer.from([0]));
  return Buffer.concat(chunks);
}

function parseQuestions(msg: Buffer): { id: number; questions: Question[] } {
  if (msg.length < 12) return { id: 0, questions: [] };
  const id = msg.readUInt16BE(0);
  const qdcount = msg.readUInt16BE(4);
  const questions: Question[] = [];
  const seen = new Set<string>();
  let cursor = 12;
  for (let i = 0; i < qdcount && cursor < msg.length && questions.length < MAX_QUESTIONS; i++) {
    try {
      const parsed = decodeName(msg, cursor);
      cursor = parsed.next;
      if (cursor + 4 > msg.length) break;
      const type = msg.readUInt16BE(cursor);
      cursor += 4; // skip qtype + qclass
      const name = parsed.name.toLowerCase();
      const key = `${type}\u0000${name}`;
      if (seen.has(key)) continue;
      seen.add(key);
      questions.push({ name, type });
    } catch {
      break;
    }
  }
  return { id, questions };
}

function record(name: string, type: number, ttl: number, rdata: Buffer, flush = false): Buffer {
  const head = Buffer.alloc(10);
  head.writeUInt16BE(type, 0);
  head.writeUInt16BE(flush ? CLASS_CACHE_FLUSH : CLASS_IN, 2);
  head.writeUInt32BE(ttl, 4);
  head.writeUInt16BE(rdata.length, 8);
  return Buffer.concat([encodeName(name), head, rdata]);
}

function lanIPv4(): string {
  return selectLanAddress() ?? "127.0.0.1";
}

/**
 * Answers mDNS/DNS-SD queries for the FlareIns service:
 *   _services._dns-sd._udp.local.  PTR -> _flareins._tcp.local.
 *   _flareins._tcp.local.          PTR -> <instance>._flareins._tcp.local.
 *   <instance>._flareins._tcp.local. SRV/TXT, <host>.local. A
 */
export class MdnsAdvertiser {
  private socket: dgram.Socket | null = null;
  private readonly instance: string;
  private readonly hostname: string;
  private readonly serviceName: string;
  private readonly serviceTypeDiscovery = `_services._dns-sd._udp.${SERVICE_DOMAIN}`;
  private readonly rateLimiter = new UdpRateLimiter(200, 10_000);

  constructor(
    private readonly port: number,
    deviceName?: string,
    private readonly codeTags: () => string[] = () => []
  ) {
    this.instance = resolvedDeviceName(deviceName);
    this.hostname = `${os.hostname().split(".")[0] || "flareins"}.local.`;
    this.serviceName = `${SERVICE_TYPE}.${SERVICE_DOMAIN}`;
  }

  get instanceFqdn(): string {
    return `${this.instance}.${this.serviceName}`;
  }

  get hostFqdn(): string {
    return this.hostname;
  }

  async start(): Promise<boolean> {
    if (this.socket) return true;
    const sock = dgram.createSocket({ type: "udp4", reuseAddr: true });
    sock.on("error", () => {
      if (this.socket === sock) this.socket = null;
      try { sock.close(); } catch {}
    });
    sock.on("message", (msg, remote) => this.handle(msg, remote.address, sock));
    this.socket = sock;
    return await new Promise<boolean>((resolve) => {
      let settled = false;
      const finish = (ready: boolean) => {
        if (settled) return;
        settled = true;
        resolve(ready);
      };
      sock.once("error", () => finish(false));
      sock.bind(MDNS_PORT, () => {
        if (this.socket !== sock) {
          finish(false);
          return;
        }
        try { sock.addMembership(MDNS_ADDR); } catch { /* already a member */ }
        try { sock.setMulticastLoopback(true); } catch { /* optional */ }
        finish(true);
      });
    });
  }

  stop(): void {
    try { this.socket?.close(); } catch {}
    this.socket = null;
  }

  /** Exposed for tests: build the answer record set for a set of questions. */
  buildAnswer(questions: Question[]): Buffer {
    const parts: Buffer[] = [];
    const answer = (q: Question) => {
      const lower = q.name.toLowerCase();
      const meta: Buffer[] = [];

      if (q.type === TYPE_PTR && lower === this.serviceTypeDiscovery) {
        meta.push(record(this.serviceTypeDiscovery, TYPE_PTR, 4500, encodeName(this.serviceName)));
      }
      if (q.type === TYPE_PTR && lower === this.serviceName) {
        meta.push(record(this.serviceName, TYPE_PTR, 4500, encodeName(this.instanceFqdn)));
      }
      if (lower === this.instanceFqdn.toLowerCase()) {
        if (q.type === TYPE_SRV) {
          const srv = Buffer.alloc(6);
          srv.writeUInt16BE(0, 0); // priority
          srv.writeUInt16BE(0, 2); // weight
          srv.writeUInt16BE(this.port, 4);
          meta.push(record(this.instanceFqdn, TYPE_SRV, 120, Buffer.concat([srv, encodeName(this.hostname)])));
        }
        if (q.type === TYPE_TXT) {
          const strings = [Buffer.from("v=1", "utf8")];
          const tags = this.codeTags();
          if (tags.length > 0) {
            const tag = Buffer.from(`c=${tags.join(",")}`, "utf8");
            if (tag.length <= 255) strings.push(tag);
          }
          const txt = Buffer.concat(strings.flatMap((value) => [Buffer.from([value.length]), value]));
          meta.push(record(this.instanceFqdn, TYPE_TXT, 4500, txt));
        }
        if (q.type === TYPE_A) {
          const ip = lanIPv4().split(".").map(Number);
          meta.push(record(this.hostname, TYPE_A, 120, Buffer.from(ip)));
        }
      }
      if (q.type === TYPE_A && lower === this.hostname.toLowerCase()) {
        const ip = lanIPv4().split(".").map(Number);
        meta.push(record(this.hostname, TYPE_A, 120, Buffer.from(ip)));
      }
      parts.push(...meta);
    };
    questions.forEach(answer);

    const header = Buffer.alloc(12);
    header.writeUInt16BE(0, 0);
    header.writeUInt16BE(0x8400, 2); // QR=1, AA=1
    header.writeUInt16BE(0, 4); // QDCOUNT
    header.writeUInt16BE(parts.length, 6); // ANCOUNT
    return Buffer.concat([header, ...parts]);
  }

  private handle(msg: Buffer, source: string, sock: dgram.Socket): void {
    try {
      if (msg.length < 12 || !this.rateLimiter.allow(source)) return;
      const flags = msg.readUInt16BE(2);
      if ((flags & 0x8000) !== 0 || ((flags >> 11) & 0xf) !== 0) return;
      const { questions } = parseQuestions(msg);
      if (questions.length === 0) return;
      const answer = this.buildAnswer(questions);
      if (answer.readUInt16BE(6) === 0) return; // nothing to say
      sock.send(answer, MDNS_PORT, MDNS_ADDR, () => {
        // Multicast responses are best effort.
      });
    } catch {
      // Ignore malformed packets instead of terminating the advertiser.
    }
  }
}
