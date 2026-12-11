import net from "node:net";
import { type LanRouteContext, type PairingManager, type PairingRequest } from "./lanHandshake.js";
import { acceptLanConnection, LanConnectionRegistry } from "./lanConnections.js";
import { MdnsAdvertiser } from "./mdnsAdvertiser.js";
import { DiscoveryResponder } from "./discovery.js";
import { VaultSync } from "./vaultSync.js";
import { AuthRateLimiter } from "./rateLimiter.js";
import { t } from "./i18n.js";
import { RecoveryStore } from "./recoveryStore.js";
import { VcStore } from "./vcStore.js";
import { join } from "node:path";
import { LanMessageRouter } from "./lanMessageRouter.js";
import type { Message } from "./protocol.js";

export type { PairingManager, PairingRequest } from "./lanHandshake.js";

export interface LanServerOptions {
  port: number;
  syncCode: string;
  /** Read the current discovery code live so changing it never restarts paired links. */
  currentSyncCode?: () => string;
  vaultRoot: string;
  deviceName?: string;
  discoveryPort?: number;
  syncRecoveryHistory?: boolean;
  pairing: PairingManager;
  /** Reject handshakes once the connection code has expired. */
  codeExpired?: () => boolean;
  /** Permanent keys assigned at first pairing, used after code expiry. */
  permanentSecrets?: () => Array<{ clientId: string; secret: string }>;
  onPermanentKey?: (clientId: string, secret: string) => void;
  /** Discovery tags; only the live short-lived code is advertised. */
  discoveryTags?: () => string[];
  /** Device ids explicitly removed by the user. */
  blockedDeviceIds?: Set<string>;
  onChange?: (status: string) => void;
  onDebug?: (message: string) => void;
}

const MAX_CONNECTIONS = 16;
/** TCP transport, handshake and lifecycle; protocol routes live in LanMessageRouter. */
export class LanServer {
  private server: net.Server | null = null;
  private advertiser: MdnsAdvertiser | null = null;
  private discovery: DiscoveryResponder | null = null;
  private readonly sync: VaultSync;
  private readonly recovery: RecoveryStore;
  private readonly vc: VcStore;
  private readonly rateLimiter = new AuthRateLimiter();
  private readonly connections = new LanConnectionRegistry();
  private mutationQueue: Promise<void> = Promise.resolve();
  private readonly router: LanMessageRouter;
  private actualPort = 0;

  constructor(private readonly options: LanServerOptions) {
    this.sync = new VaultSync(options.vaultRoot);
    this.recovery = new RecoveryStore(options.vaultRoot);
    this.vc = new VcStore(join(options.vaultRoot, ".flareins"));
    this.router = new LanMessageRouter({
      sync: this.sync,
      vc: this.vc,
      recovery: this.recovery,
      syncRecoveryHistory: options.syncRecoveryHistory ?? false,
    });
  }

  /** Records a desktop-side deletion immediately so the next file list carries a tombstone. */
  recordLocalDelete(path: string): void {
    this.vc.recordLocalDelete(path);
  }

  /** Pushes a vault rename to all connected clients that support rename-v1. */
  broadcastRename(from: string, to: string): void {
    let hash: string;
    try {
      hash = this.sync.hash(to) ?? "";
    } catch {
      return;
    }
    const existingFrom = this.vc.meta(from);
    const existingTarget = this.vc.meta(to);
    if (
      existingFrom?.state === "deleted" &&
      existingTarget?.state === "live" &&
      existingTarget.hash === hash
    ) {
      return;
    }
    const vc = this.vc.recordLocalRename(from, to, hash);
    const message: Message = {
      type: "fileRename",
      from,
      to,
      baseHash: "",
      mtime: Date.now(),
      vc,
    };
    this.connections.broadcast(message);
  }

  async start(): Promise<void> {
    if (this.server) return;
    const server = net.createServer((socket) => this.handle(socket));
    this.server = server;
    server.on("error", (error) => {
      this.options.onChange?.(t("status.serverError", { error: error.message }));
    });
    try {
      await new Promise<void>((resolve, reject) => {
        const onStartupError = (error: Error) => reject(error);
        server.once("error", onStartupError);
        server.listen(this.options.port, "0.0.0.0", () => {
          server.off("error", onStartupError);
          resolve();
        });
      });
      const address = server.address();
      const actualPort = typeof address === "object" && address ? address.port : this.options.port;
      this.actualPort = actualPort;
      const tags = this.options.discoveryTags ?? (() => []);
      this.advertiser = new MdnsAdvertiser(actualPort, this.options.deviceName, tags);
      const mdnsReady = await this.advertiser.start();
      this.discovery = new DiscoveryResponder(
        actualPort,
        this.options.deviceName,
        this.options.discoveryPort,
        tags
      );
      const discoveryReady = await this.discovery.start();
      const suffix = mdnsReady || discoveryReady ? "" : " (discovery unavailable)";
      this.options.onChange?.(t("status.listening", { port: `${actualPort}${suffix}` }));
    } catch (error) {
      this.advertiser?.stop();
      this.advertiser = null;
      this.discovery?.stop();
      this.discovery = null;
      if (server.listening) await closeServer(server, this.options.onDebug);
      this.server = null;
      throw error;
    }
  }

  async stop(): Promise<void> {
    this.advertiser?.stop();
    this.advertiser = null;
    this.discovery?.stop();
    this.discovery = null;
    const server = this.server;
    this.server = null;
    this.actualPort = 0;
    this.connections.destroyAll();
    try {
      this.vc.flush();
    } catch (error) {
      this.options.onDebug?.(`vector-clock flush failed: ${String((error as Error).message ?? error)}`);
    }
    if (server?.listening) await closeServer(server, this.options.onDebug);
    this.options.onChange?.(t("status.stopped"));
  }

  get fileCount(): number {
    return this.sync.list().length;
  }

  get port(): number {
    return this.actualPort;
  }

  /**
   * A pairing code is short lived, so a phone that failed a few times with an
   * expired code must not stay blocked when the user generates a fresh QR.
   */
  resetAuthRateLimit(): void {
    this.rateLimiter.reset();
    this.options.onDebug?.("pairing rate limit cleared");
  }

  private handle(socket: net.Socket): void {
    acceptLanConnection({
      socket,
      rateLimiter: this.rateLimiter,
      maxConnections: MAX_CONNECTIONS,
      connectionCount: this.connections.size,
      onOpen: () => this.connections.add(socket),
      onClose: () => this.connections.remove(socket),
      onAuthenticated: (authenticated, send) => this.connections.setSender(authenticated, send),
      onDebug: this.options.onDebug,
      handshake: {
        syncCode: this.options.syncCode,
        currentSyncCode: this.options.currentSyncCode,
        codeExpired: this.options.codeExpired,
        permanentSecrets: this.options.permanentSecrets,
        pairing: this.options.pairing,
        syncRecoveryHistory: this.options.syncRecoveryHistory ?? false,
        blockedDeviceIds: this.options.blockedDeviceIds,
        onPermanentKey: this.options.onPermanentKey,
        route: (message, send, context) => this.route(message, send, context),
        withMutationLock: (operation) => this.withMutationLock(operation),
      },
    });
  }

  /** Serializes disk mutations so two paired devices cannot lost-update a path. */
  private async withMutationLock<T>(operation: () => Promise<T>): Promise<T> {
    const previous = this.mutationQueue;
    let release!: () => void;
    this.mutationQueue = new Promise<void>((resolve) => { release = resolve; });
    await previous.catch(() => undefined);
    try {
      return await operation();
    } finally {
      release();
    }
  }

  private async route(
    message: Message,
    send: (message: Message) => void,
    context: LanRouteContext,
  ): Promise<void> {
    await this.router.route(
      message,
      send,
      context.supportsAttachments,
      context.supportsBidirectional,
      context.supportsHistory,
      context.clientDeviceName ?? "mobile",
      context.supportsRename,
      context.supportsChunks,
      context.supportsPagedList,
      context.transfers,
      send,
    );
  }
}

/** Stops accepting connections and force-closes any socket that ignores destroy. */
async function closeServer(server: net.Server, onDebug?: (message: string) => void): Promise<void> {
  await new Promise<void>((resolve) => {
    const timeout = setTimeout(() => {
      onDebug?.("timed out waiting for LAN sockets to close; forcing them closed");
      (server as net.Server & { closeAllConnections?: () => void }).closeAllConnections?.();
    }, 2_000);
    try {
      server.close((error) => {
        clearTimeout(timeout);
        if (error) onDebug?.(`LAN server close failed: ${error.message}`);
        resolve();
      });
    } catch (error) {
      clearTimeout(timeout);
      onDebug?.(`LAN server close failed: ${String((error as Error).message ?? error)}`);
      resolve();
    }
  });
}
