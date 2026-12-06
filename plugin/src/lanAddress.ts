import os from "node:os";

export interface LanAddressCandidate {
  name: string;
  address: string;
}

/** RFC1918 IPv4 only: the QR must never point a phone at a public address. */
export function isPrivateIpv4(address: string): boolean {
  const parts = address.split(".");
  if (parts.length !== 4) return false;
  const octets = parts.map((part) => {
    const value = Number(part);
    return Number.isInteger(value) && value >= 0 && value <= 255 ? value : NaN;
  });
  if (octets.some((value) => Number.isNaN(value))) return false;
  return (
    octets[0] === 10 ||
    (octets[0] === 192 && octets[1] === 168) ||
    (octets[0] === 172 && octets[1] >= 16 && octets[1] <= 31)
  );
}

const VIRTUAL_ADAPTER = /^(utun|tun|tap|ppp|vpn|docker|veth|br-|bridge|vmnet|vbox|virtualbox|vmware|tailscale|zerotier|hamachi|awdl|llw|lo\d*)/i;

function adapterPriority(name: string): number {
  if (/^(en0|en1|wlan|wifi|wi-fi|eth\d*|ethernet)/i.test(name)) return 0;
  if (/^(en\d+|wlan\d+|eth\d+)/i.test(name)) return 1;
  return 10;
}

/** All usable physical private IPv4 candidates, best first. */
export function lanAddressCandidates(
  interfaces: NodeJS.Dict<os.NetworkInterfaceInfo[]> = os.networkInterfaces()
): LanAddressCandidate[] {
  const candidates: LanAddressCandidate[] = [];
  for (const [name, list] of Object.entries(interfaces)) {
    if (VIRTUAL_ADAPTER.test(name)) continue;
    for (const info of list ?? []) {
      if (info.internal || info.family !== "IPv4") continue;
      if (!isPrivateIpv4(info.address)) continue;
      candidates.push({ name, address: info.address });
    }
  }
  return candidates.sort(
    (left, right) =>
      adapterPriority(left.name) - adapterPriority(right.name) ||
      left.name.localeCompare(right.name) ||
      left.address.localeCompare(right.address)
  );
}

/** The address the desktop should put in a pairing QR, or null when offline. */
export function selectLanAddress(
  interfaces: NodeJS.Dict<os.NetworkInterfaceInfo[]> = os.networkInterfaces()
): string | null {
  return lanAddressCandidates(interfaces)[0]?.address ?? null;
}
