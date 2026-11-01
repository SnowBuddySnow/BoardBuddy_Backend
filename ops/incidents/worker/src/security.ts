export const MAX_BODY_BYTES = 64 * 1024;

/** @param {Uint8Array} bytes */
export function bytesToHex(bytes) {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}

/** @param {unknown} value */
function decodeHex(value) {
  if (typeof value !== "string" || !/^[a-f\d]{64}$/i.test(value)) return null;
  const result = new Uint8Array(32);
  for (let i = 0; i < result.length; i += 1) result[i] = Number.parseInt(value.slice(i * 2, i * 2 + 2), 16);
  return result;
}

/** @param {string} secret @param {string} timestamp @param {Uint8Array} body @param {string} signature */
async function verifyHmac(secret, timestamp, body, signature) {
  if (!secret || !/^\d{10}$/.test(timestamp)) return false;
  const supplied = decodeHex(signature);
  if (!supplied) return false;
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["verify"]);
  const message = new Uint8Array(new TextEncoder().encode(`${timestamp}:`).length + body.byteLength);
  message.set(new TextEncoder().encode(`${timestamp}:`));
  message.set(body, new TextEncoder().encode(`${timestamp}:`).length);
  return crypto.subtle.verify("HMAC", key, supplied, message);
}

/** @param {unknown} value @param {number} nowSeconds @param {number} [pastSeconds] @param {number} [futureSeconds] */
export function isFreshTimestamp(value, nowSeconds, pastSeconds = 300, futureSeconds = 30) {
  if (typeof value !== "string" || !/^\d{10}$/.test(value)) return false;
  const timestamp = Number(value);
  return timestamp >= nowSeconds - pastSeconds && timestamp <= nowSeconds + futureSeconds;
}

/** @param {number} status @param {string} code */
export function jsonResponse(status, code) {
  return new Response(JSON.stringify({ status: code }), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
}

/** @param {Request} request @param {number} [maxBytes] */
export async function readBoundedBody(request, maxBytes = MAX_BODY_BYTES) {
  const declaredLength = Number(request.headers.get("content-length") || 0);
  if (declaredLength > maxBytes) return null;
  const reader = request.body?.getReader();
  if (!reader) return new Uint8Array();
  const chunks = [];
  let length = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      length += value.byteLength;
      if (length > maxBytes) {
        await reader.cancel();
        return null;
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  const body = new Uint8Array(length);
  let offset = 0;
  for (const chunk of chunks) {
    body.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return body;
}

/** @param {string} secret @param {string} timestamp @param {Uint8Array} body @param {string} signature @param {number} nowSeconds */
export async function authenticateBody(secret, timestamp, body, signature, nowSeconds) {
  if (!isFreshTimestamp(timestamp, nowSeconds)) return false;
  return verifyHmac(secret, timestamp, body, signature);
}

/** @param {string} value */
export async function digestHex(value) {
  return bytesToHex(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value))));
}

/** @param {Uint8Array} value */
export async function bodyDigestHex(value) {
  return bytesToHex(new Uint8Array(await crypto.subtle.digest("SHA-256", value)));
}
