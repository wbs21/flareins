import { compare, type VcStore } from "./vcStore.js";
import type { VectorClock } from "./protocol.js";

export interface CausalState {
  vc?: VectorClock;
  state?: "live" | "deleted";
}

/** Reconciles the live disk hash with the last vector-clock view of a path. */
export function localCausalState(
  vcStore: VcStore,
  path: string,
  currentHash: string | null,
): CausalState {
  const existing = vcStore.meta(path);
  if (currentHash === null) {
    if (existing?.state === "live") {
      return { vc: vcStore.recordLocalDelete(path), state: "deleted" };
    }
    return { vc: existing?.vc, state: existing?.state };
  }
  if (existing?.state !== "live" || existing.hash !== currentHash) {
    return { vc: vcStore.recordLocal(path, currentHash), state: "live" };
  }
  return { vc: existing.vc, state: "live" };
}

/** True when an incoming clock causally supersedes the local clock. */
export function incomingWins(
  incoming: VectorClock,
  current: VectorClock | undefined,
  equalIsWin = false,
): boolean {
  if (!current) return true;
  const order = compare(incoming, current);
  return order === "a-dominates" || (equalIsWin && order === "equal");
}
