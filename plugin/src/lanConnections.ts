import type net from "node:net";
import {
  LanHandshake,
  type LanHandshakeOptions,
} from "./lanHandshake.js";
import type { AuthRateLimiter } from "./rateLimiter.js";
import type { Message } from "./protocol.js";

/** Handshake inputs owned by LanServer; per-socket auth wiring stays here. */
export type LanHandshakeWiring = Omit<
  LanHandshakeOptions,
  "socket" | "remoteKey" | "onDebug" | "onAuthenticated" |
  "onRateLimitSuccess" | "onRateLimitFailure"
>;

export interface LanConnectionOptions {
  socket: net.Socket;
  rateLimiter: AuthRateLimiter;
  maxConnections: number;
  connectionCount: number;
  onOpen(): void;
  onClose(): void;
  onAuthenticated(socket: net.Socket, send: (message: Message) => void): void;
  onDebug?: (message: string) => void;
  handshake: LanHandshakeWiring;
}

/**
 * Wires one accepted TCP socket to its handshake, per-socket inbound queue and
 * teardown. Returns null when the connection is rejected before authentication.
 */
export function acceptLanConnection(options: LanConnectionOptions): LanHandshake | null {
  const { socket, rateLimiter, onDebug } = options;
  if (options.connectionCount >= options.maxConnections) {
    socket.destroy();
    return null;
  }

  options.onOpen();
  let handshake: LanHandshake | undefined;
  socket.once("close", () => {
    handshake?.close();
    options.onClose();
  });
  socket.on("error", () => socket.destroy());

  const remoteKey = (socket.remoteAddress ?? "unknown").replace(/^::ffff:/, "");
  if (rateLimiter.isBlocked(remoteKey)) {
    onDebug?.(`blocked connection from ${remoteKey} (auth rate limit)`);
    socket.destroy();
    return null;
  }

  const connection = new LanHandshake({
    ...options.handshake,
    socket,
    remoteKey,
    onDebug,
    onAuthenticated: (send) => options.onAuthenticated(socket, send),
    onRateLimitSuccess: () => rateLimiter.recordSuccess(remoteKey),
    onRateLimitFailure: () => rateLimiter.recordFailure(remoteKey),
  });
  handshake = connection;

  // Serialize frames per socket. A single large upload or a burst of chunks
  // can otherwise re-enter the async handler and process messages out of order.
  let inboundQueue: Promise<void> = Promise.resolve();
  socket.on("data", (chunk) => {
    inboundQueue = inboundQueue
      .then(() => connection.push(chunk))
      .catch((error) => {
        onDebug?.(`LAN frame handling failed: ${String((error as Error).message ?? error)}`);
        socket.destroy();
      });
  });
  // Idle timeout keeps the LAN surface small.
  socket.setTimeout(60_000, () => socket.destroy());
  return connection;
}

/** Tracks live sockets and their authenticated senders for broadcast/teardown. */
export class LanConnectionRegistry {
  private readonly sockets = new Set<net.Socket>();
  private readonly senders = new Map<net.Socket, (message: Message) => void>();

  get size(): number {
    return this.sockets.size;
  }

  add(socket: net.Socket): void {
    this.sockets.add(socket);
  }

  remove(socket: net.Socket): void {
    this.sockets.delete(socket);
    this.senders.delete(socket);
  }

  setSender(socket: net.Socket, send: (message: Message) => void): void {
    this.senders.set(socket, send);
  }

  broadcast(message: Message): void {
    for (const socket of this.sockets) {
      if (socket.destroyed) continue;
      const send = this.senders.get(socket);
      if (!send) continue;
      try {
        send(message);
      } catch {
        // A stale connection will be removed by its close handler.
      }
    }
  }

  destroyAll(): void {
    for (const socket of this.sockets) socket.destroy();
    this.sockets.clear();
    this.senders.clear();
  }
}
