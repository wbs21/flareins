const WEAK_CODES = new Set([
  "12345678",
  "123456789",
  "password",
  "password1",
  "flareins",
  "localsend",
  "qwertyui",
  "00000000",
  "11111111",
  "88888888",
]);

/** Local-only policy. The code is never sent over the wire. */
export function validateSyncCode(value: string): string | null {
  const code = value.trim();
  if (code.length < 8) return "Use at least 8 characters";
  if (code.length > 64) return "Use at most 64 characters";
  if (WEAK_CODES.has(code.toLowerCase())) return "This connection code is too common";
  if (new Set(code).size < 4) return "Use at least 4 different characters";
  return null;
}
