// Bounded LZString decoder for Excalidraw scenes. The upstream decoder has no
// output limit, so a small compressed payload can expand until the process runs
// out of memory. This keeps the same wire format but aborts once the decoded
// character budget is exceeded.

const BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=";
const BASE64_VALUES = new Map<string, number>();
for (let index = 0; index < BASE64_ALPHABET.length; index++) {
  BASE64_VALUES.set(BASE64_ALPHABET[index], index);
}

export function decompressFromBase64Bounded(input: string, maxOutputChars: number): string | null {
  if (input === "") return null;
  if (!Number.isSafeInteger(maxOutputChars) || maxOutputChars < 1) {
    throw new Error("invalid decompression limit");
  }
  return decompress(
    input.length,
    32,
    (index) => {
      const value = BASE64_VALUES.get(input.charAt(index));
      if (value === undefined) throw new Error("invalid LZString base64 input");
      return value;
    },
    maxOutputChars,
  );
}

function decompress(
  length: number,
  resetValue: number,
  getNextValue: (index: number) => number,
  maxOutputChars: number,
): string | null {
  const dictionary: string[] = [];
  const result: string[] = [];
  const data = { val: getNextValue(0), position: resetValue, index: 1 };
  let outputLength = 0;
  let enlargeIn = 4;
  let dictSize = 4;
  let numBits = 3;
  let w = "";
  let entry = "";

  const push = (value: string): void => {
    if (outputLength + value.length > maxOutputChars) {
      throw new Error("decompressed data exceeds limit");
    }
    result.push(value);
    outputLength += value.length;
  };

  const readBits = (count: number): number => {
    let value = 0;
    let power = 1;
    const maxpower = Math.pow(2, count);
    while (power !== maxpower) {
      const bit = data.val & data.position;
      data.position >>= 1;
      if (data.position === 0) {
        data.position = resetValue;
        data.val = getNextValue(data.index++);
      }
      value |= (bit > 0 ? 1 : 0) * power;
      power <<= 1;
    }
    return value;
  };

  for (let index = 0; index < 3; index++) dictionary[index] = String(index);

  let code: number;
  switch ((code = readBits(2))) {
    case 0:
      w = String.fromCharCode(readBits(8));
      break;
    case 1:
      w = String.fromCharCode(readBits(16));
      break;
    case 2:
      return "";
    default:
      return null;
  }

  dictionary[3] = w;
  push(w);

  while (true) {
    if (data.index > length) return null;
    code = readBits(numBits);
    switch (code) {
      case 0:
        dictionary[dictSize++] = String.fromCharCode(readBits(8));
        code = dictSize - 1;
        enlargeIn--;
        break;
      case 1:
        dictionary[dictSize++] = String.fromCharCode(readBits(16));
        code = dictSize - 1;
        enlargeIn--;
        break;
      case 2:
        return result.join("");
    }

    if (enlargeIn === 0) {
      enlargeIn = Math.pow(2, numBits);
      numBits++;
    }

    if (dictionary[code] !== undefined) {
      entry = dictionary[code];
    } else if (code === dictSize) {
      entry = w + w.charAt(0);
    } else {
      return null;
    }
    push(entry);

    // Add w + entry[0] to the dictionary.
    dictionary[dictSize++] = w + entry.charAt(0);
    enlargeIn--;
    w = entry;

    if (enlargeIn === 0) {
      enlargeIn = Math.pow(2, numBits);
      numBits++;
    }
  }
}
