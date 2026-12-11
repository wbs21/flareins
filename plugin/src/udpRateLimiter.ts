/** Bounded, per-source fixed-window limiter for unauthenticated UDP traffic. */
export class UdpRateLimiter {
  private readonly recent = new Map<string, { startedAt: number; count: number }>();

  constructor(
    private readonly limit: number,
    private readonly windowMs: number,
    private readonly maxSources = 512,
  ) {}

  allow(address: string, now = Date.now()): boolean {
    const existing = this.recent.get(address);
    if (!existing || now - existing.startedAt >= this.windowMs) {
      this.recent.set(address, { startedAt: now, count: 1 });
      this.prune(now);
      return true;
    }
    if (existing.count >= this.limit) return false;
    existing.count++;
    return true;
  }

  clear(): void {
    this.recent.clear();
  }

  private prune(now: number): void {
    if (this.recent.size <= this.maxSources) return;
    for (const [address, bucket] of this.recent) {
      if (now - bucket.startedAt >= this.windowMs) this.recent.delete(address);
    }
    while (this.recent.size > this.maxSources) {
      const oldest = this.recent.keys().next().value as string | undefined;
      if (oldest === undefined) break;
      this.recent.delete(oldest);
    }
  }
}
