interface AttemptWindow {
  failures: number[];
  blockedUntil: number;
}

/** Sliding-window authentication limiter scoped by remote address. */
export class AuthRateLimiter {
  private readonly attempts = new Map<string, AttemptWindow>();

  constructor(
    private readonly maxFailures = 5,
    private readonly windowMs = 5 * 60_000,
    private readonly blockMs = 60_000,
    private readonly now: () => number = Date.now
  ) {}

  isBlocked(key: string): boolean {
    const entry = this.attempts.get(key);
    if (!entry) return false;
    if (entry.blockedUntil > this.now()) return true;
    this.prune(entry);
    return false;
  }

  recordFailure(key: string): boolean {
    const now = this.now();
    const entry = this.attempts.get(key) ?? { failures: [], blockedUntil: 0 };
    entry.failures = entry.failures.filter((at) => at > now - this.windowMs);
    entry.failures.push(now);
    if (entry.failures.length >= this.maxFailures) {
      entry.blockedUntil = now + this.blockMs;
      entry.failures = [];
    }
    this.attempts.set(key, entry);
    this.cleanup(now);
    return entry.blockedUntil > now;
  }

  recordSuccess(key: string): void {
    this.attempts.delete(key);
  }

  /** Forgets every failure, e.g. when the user starts a fresh pairing. */
  reset(): void {
    this.attempts.clear();
  }

  private prune(entry: AttemptWindow): void {
    const cutoff = this.now() - this.windowMs;
    entry.failures = entry.failures.filter((at) => at > cutoff);
  }

  private cleanup(now: number): void {
    for (const [key, entry] of this.attempts) {
      if (entry.blockedUntil <= now && entry.failures.every((at) => at <= now - this.windowMs)) {
        this.attempts.delete(key);
      }
    }
  }
}
