import dgram from "node:dgram";
import { resolvedDeviceName } from "./deviceName.js";
import { UdpRateLimiter } from "./udpRateLimiter.js";

const DEFAULT_DISCOVERY_PORT = 53319;
const DISCOVERY_GROUP = "224.0.0.167";

interface DiscoveryRequest {
  app: string;
  type: string;
  version: number;
}

export class DiscoveryResponder {
  private socket: dgram.Socket | null = null;
  private readonly deviceName: string;
  private readonly rateLimiter = new UdpRateLimiter(20, 10_000);
  private resolveStartup: ((ready: boolean) => void) | null = null;

  constructor(
    private readonly port: number,
    deviceName?: string,
    private readonly discoveryPort = DEFAULT_DISCOVERY_PORT,
    private readonly codeTags: () => string[] = () => []
  ) {
    this.deviceName = resolvedDeviceName(deviceName);
  }

  async start(): Promise<boolean> {
    if (this.socket) return true;
    const socket = dgram.createSocket({ type: "udp4", reuseAddr: true });
    this.socket = socket;
    socket.on("message", (message, remote) => {
      try {
        if (!this.rateLimiter.allow(remote.address)) return;
        const request = JSON.parse(message.toString("utf8")) as DiscoveryRequest;
        if (
          request.app !== "flareins" ||
          request.type !== "discover" ||
          request.version !== 1
        ) {
          return;
        }
        const tags = this.codeTags();
        const response = Buffer.from(JSON.stringify({
          app: "flareins",
          type: "device",
          version: 1,
          name: this.deviceName,
          port: this.port,
          ...(tags.length > 0 ? { codeTag: tags[0], codeTags: tags } : {}),
        }));
        socket.send(response, remote.port, remote.address, () => {
          // Discovery is best effort; a failed response must not affect the server.
        });
      } catch {
        // Ignore unrelated UDP traffic.
      }
    });
    const ready = await new Promise<boolean>((resolve) => {
      let settled = false;
      const finish = (ready: boolean) => {
        if (settled) return;
        settled = true;
        if (this.resolveStartup === finish) this.resolveStartup = null;
        resolve(ready);
      };
      this.resolveStartup = finish;
      socket.on("error", () => {
        if (this.socket === socket) this.socket = null;
        try { socket.close(); } catch {}
        finish(false);
      });
      socket.once("listening", () => {
        if (this.socket !== socket) {
          finish(false);
          return;
        }
        try { socket.setBroadcast(true); } catch { /* optional */ }
        try { socket.setMulticastTTL(1); } catch { /* optional */ }
        try { socket.addMembership(DISCOVERY_GROUP); } catch { /* optional */ }
        finish(true);
      });
      socket.bind(this.discoveryPort);
    });
    return ready && this.socket === socket;
  }

  stop(): void {
    try { this.socket?.close(); } catch {}
    this.socket = null;
    this.rateLimiter.clear();
    this.resolveStartup?.(false);
    this.resolveStartup = null;
  }

}
