/**
 * UTILIDADES DE SEGURIDAD Y CRIPTOGRAFÍA — KREDIA (ESTÁNDAR FINTECH TIER-1)
 *
 * Implementación autocontenida en TypeScript compatible con React Native, Expo, Web y Node:
 * 1. Derivación unificada PBKDF2-HMAC-SHA256 (65.536 iteraciones, compatible byte a byte con Desktop JavaFX)
 *    con sal criptográfica (CSPRNG) y verificación en tiempo constante sin retroceso a texto plano.
 * 2. Cifrado autenticado Encrypt-then-MAC (kredia_backup_enc_v2: PBKDF2 + CTR-HMAC-SHA256 + MAC verificable)
 *    para copias de seguridad y bóveda de secretos, conservando lectura retrocompatible de v1.
 * 3. Protección contra fuerza bruta en inicios de sesión (5 intentos en 15 min -> bloqueo de 15 min).
 * 4. Enmascaramiento de documentos de identidad (Habeas Data / Privacidad en recibos).
 */

// Constantes estándar SHA-256 (FIPS 180-4)
const SHA256_K = new Uint32Array([
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
]);

const SHA256_IV = new Uint32Array([
  0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
]);

function utf8Encode(str: string): Uint8Array {
  const bytes: number[] = [];
  for (let i = 0; i < str.length; i++) {
    const code = str.charCodeAt(i);
    if (code < 0x80) {
      bytes.push(code);
    } else if (code < 0x800) {
      bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
    } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < str.length) {
      const next = str.charCodeAt(++i);
      const cp = 0x10000 + (((code & 0x3ff) << 10) | (next & 0x3ff));
      bytes.push(
        0xf0 | (cp >> 18),
        0x80 | ((cp >> 12) & 0x3f),
        0x80 | ((cp >> 6) & 0x3f),
        0x80 | (cp & 0x3f)
      );
    } else {
      bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    }
  }
  return new Uint8Array(bytes);
}

function utf8Decode(bytes: Uint8Array): string {
  let out = '';
  let i = 0;
  while (i < bytes.length) {
    const c = bytes[i++];
    if (c < 0x80) {
      out += String.fromCharCode(c);
    } else if ((c & 0xe0) === 0xc0 && i < bytes.length) {
      const c2 = bytes[i++];
      out += String.fromCharCode(((c & 0x1f) << 6) | (c2 & 0x3f));
    } else if ((c & 0xf0) === 0xe0 && i + 1 < bytes.length) {
      const c2 = bytes[i++];
      const c3 = bytes[i++];
      out += String.fromCharCode(((c & 0x0f) << 12) | ((c2 & 0x3f) << 6) | (c3 & 0x3f));
    } else if ((c & 0xf8) === 0xf0 && i + 2 < bytes.length) {
      const c2 = bytes[i++];
      const c3 = bytes[i++];
      const c4 = bytes[i++];
      let cp = ((c & 0x07) << 18) | ((c2 & 0x3f) << 12) | ((c3 & 0x3f) << 6) | (c4 & 0x3f);
      cp -= 0x10000;
      out += String.fromCharCode(0xd800 | (cp >> 10), 0xdc00 | (cp & 0x3ff));
    } else {
      out += '\ufffd';
    }
  }
  return out;
}

function hexToBytes(hex: string): Uint8Array | null {
  if (!/^[0-9a-fA-F]+$/.test(hex) || hex.length % 2 !== 0) return null;
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) {
    out[i] = parseInt(hex.substring(i * 2, i * 2 + 2), 16);
  }
  return out;
}

function bytesToHex(bytes: Uint8Array): string {
  let out = '';
  for (let i = 0; i < bytes.length; i++) {
    out += (bytes[i] < 16 ? '0' : '') + bytes[i].toString(16);
  }
  return out;
}

function constantTimeHexEquals(a: string, b: string): boolean {
  const la = a.toLowerCase();
  const lb = b.toLowerCase();
  if (la.length !== lb.length || la.length === 0) return false;
  let diff = 0;
  for (let i = 0; i < la.length; i++) {
    diff |= la.charCodeAt(i) ^ lb.charCodeAt(i);
  }
  return diff === 0;
}

function sha256Compress(state: Uint32Array, block: Uint8Array, offset: number, w: Uint32Array): void {
  for (let i = 0; i < 16; i++) {
    const j = offset + i * 4;
    w[i] = ((block[j] << 24) | (block[j + 1] << 16) | (block[j + 2] << 8) | block[j + 3]) >>> 0;
  }
  for (let i = 16; i < 64; i++) {
    const w15 = w[i - 15];
    const w2 = w[i - 2];
    const s0 = ((w15 >>> 7) | (w15 << 25)) ^ ((w15 >>> 18) | (w15 << 14)) ^ (w15 >>> 3);
    const s1 = ((w2 >>> 17) | (w2 << 15)) ^ ((w2 >>> 19) | (w2 << 13)) ^ (w2 >>> 10);
    w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0;
  }

  let a = state[0], b = state[1], c = state[2], d = state[3];
  let e = state[4], f = state[5], g = state[6], h = state[7];

  for (let i = 0; i < 64; i++) {
    const S1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7));
    const ch = (e & f) ^ (~e & g);
    const temp1 = (h + S1 + ch + SHA256_K[i] + w[i]) >>> 0;
    const S0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10));
    const maj = (a & b) ^ (a & c) ^ (b & c);
    const temp2 = (S0 + maj) >>> 0;

    h = g; g = f; f = e; e = (d + temp1) >>> 0;
    d = c; c = b; b = a; a = (temp1 + temp2) >>> 0;
  }

  state[0] = (state[0] + a) >>> 0;
  state[1] = (state[1] + b) >>> 0;
  state[2] = (state[2] + c) >>> 0;
  state[3] = (state[3] + d) >>> 0;
  state[4] = (state[4] + e) >>> 0;
  state[5] = (state[5] + f) >>> 0;
  state[6] = (state[6] + g) >>> 0;
  state[7] = (state[7] + h) >>> 0;
}

function sha256Bytes(data: Uint8Array): Uint8Array {
  const state = new Uint32Array(SHA256_IV);
  const w = new Uint32Array(64);
  const len = data.length;
  const paddedLen = Math.ceil((len + 9) / 64) * 64;
  const buf = new Uint8Array(paddedLen);
  buf.set(data);
  buf[len] = 0x80;
  const bitLenHi = Math.floor((len * 8) / 0x100000000);
  const bitLenLo = (len * 8) >>> 0;
  buf[paddedLen - 8] = (bitLenHi >>> 24) & 0xff;
  buf[paddedLen - 7] = (bitLenHi >>> 16) & 0xff;
  buf[paddedLen - 6] = (bitLenHi >>> 8) & 0xff;
  buf[paddedLen - 5] = bitLenHi & 0xff;
  buf[paddedLen - 4] = (bitLenLo >>> 24) & 0xff;
  buf[paddedLen - 3] = (bitLenLo >>> 16) & 0xff;
  buf[paddedLen - 2] = (bitLenLo >>> 8) & 0xff;
  buf[paddedLen - 1] = bitLenLo & 0xff;

  for (let off = 0; off < paddedLen; off += 64) {
    sha256Compress(state, buf, off, w);
  }
  const out = new Uint8Array(32);
  for (let i = 0; i < 8; i++) {
    out[i * 4] = (state[i] >>> 24) & 0xff;
    out[i * 4 + 1] = (state[i] >>> 16) & 0xff;
    out[i * 4 + 2] = (state[i] >>> 8) & 0xff;
    out[i * 4 + 3] = state[i] & 0xff;
  }
  return out;
}

function sha256Hex(text: string): string {
  return bytesToHex(sha256Bytes(utf8Encode(text)));
}

function hmacSha256Bytes(key: Uint8Array, data: Uint8Array): Uint8Array {
  const k = key.length > 64 ? sha256Bytes(key) : key;
  const ipad = new Uint8Array(64 + data.length);
  const opad = new Uint8Array(64 + 32);
  for (let i = 0; i < 64; i++) {
    const kb = i < k.length ? k[i] : 0;
    ipad[i] = kb ^ 0x36;
    opad[i] = kb ^ 0x5c;
  }
  ipad.set(data, 64);
  const inner = sha256Bytes(ipad);
  opad.set(inner, 64);
  return sha256Bytes(opad);
}

/**
 * Genera bytes aleatorios usando CSPRNG (`crypto.getRandomValues` o módulo `node:crypto`).
 */
function getSecureRandomBytes(byteLength: number): Uint8Array {
  const buf = new Uint8Array(byteLength);
  const gCrypto = (globalThis as any)?.crypto;
  if (gCrypto && typeof gCrypto.getRandomValues === 'function') {
    gCrypto.getRandomValues(buf);
    return buf;
  }
  try {
    // eslint-disable-next-line @typescript-eslint/no-var-requires
    const nodeCrypto = require('node:crypto');
    if (nodeCrypto && typeof nodeCrypto.randomBytes === 'function') {
      const rb: Uint8Array = nodeCrypto.randomBytes(byteLength);
      buf.set(rb);
      return buf;
    }
  } catch {}
  // Fallback de emergencia mezclando entropía temporal con SHA-256 encadenado (nunca Math.random plano)
  let seed = utf8Encode(`${Date.now()}:${Math.random()}:${typeof performance !== 'undefined' ? performance.now() : 0}`);
  let pos = 0;
  while (pos < byteLength) {
    seed = sha256Bytes(seed);
    const take = Math.min(seed.length, byteLength - pos);
    buf.set(seed.subarray(0, take), pos);
    pos += take;
  }
  return buf;
}

/**
 * Genera un salt criptográfico hexadecimal de `hexLength` caracteres (por defecto 32 hex = 128 bits).
 */
export function generateCryptoSalt(hexLength = 32): string {
  const bytes = getSecureRandomBytes(Math.ceil(hexLength / 2));
  return bytesToHex(bytes).slice(0, hexLength);
}

export const FORBIDDEN_DEFAULT_PASSWORDS = new Set([
  '123',
  '1234',
  '12345',
  '123456',
  '000',
  '0000',
  '000000',
  'admin',
  'password',
  'cobrador',
]);

/**
 * Determina si una cadena ya corresponde a un hash criptográfico soportado
 * (`<32hex>$<64hex>` PBKDF2-HMAC-SHA256 unificado o legado `sha256$<salt>$<hash>`).
 */
export function isHashedPassword(value?: string): boolean {
  if (!value) return false;
  const trimmed = value.trim();
  if (trimmed.startsWith('sha256$')) {
    const parts = trimmed.split('$');
    return parts.length === 3 && parts[1].length > 0 && parts[2].length === 64;
  }
  const parts = trimmed.split('$');
  return (
    parts.length === 2 &&
    /^[0-9a-fA-F]{32}$/.test(parts[0]) &&
    /^[0-9a-fA-F]{64}$/.test(parts[1])
  );
}

/**
 * Valida una contraseña en texto plano con política estricta.
 * Retorna mensaje de error si es inválida, o null si es válida.
 */
export function validateSecurePassword(plainPassword: string, label = 'la contraseña'): string | null {
  const clean = (plainPassword || '').trim();
  if (!clean) {
    return `Ingresa ${label}.`;
  }
  if (clean.length < 6) {
    return `Por seguridad, ${label} debe tener al menos 6 caracteres.`;
  }
  if (FORBIDDEN_DEFAULT_PASSWORDS.has(clean.toLowerCase())) {
    return `Por seguridad, ${label} no puede ser una clave común (como 123456, 000000, admin, cobrador o password).`;
  }
  return null;
}

/**
 * PBKDF2-HMAC-SHA256 (32 bytes / 256 bits) compatible byte a byte con PasswordHasher.java (Desktop).
 */
function pbkdf2HmacSha256Bytes(password: string, salt: Uint8Array, iterations = 65536): Uint8Array {
  const w = new Uint32Array(64);
  let keyBytes = utf8Encode(password);
  if (keyBytes.length > 64) {
    keyBytes = sha256Bytes(keyBytes);
  }

  const ipad = new Uint8Array(64);
  const opad = new Uint8Array(64);
  for (let i = 0; i < 64; i++) {
    const kb = i < keyBytes.length ? keyBytes[i] : 0;
    ipad[i] = kb ^ 0x36;
    opad[i] = kb ^ 0x5c;
  }

  const ipadState = new Uint32Array(SHA256_IV);
  sha256Compress(ipadState, ipad, 0, w);
  const opadState = new Uint32Array(SHA256_IV);
  sha256Compress(opadState, opad, 0, w);

  const innerState = new Uint32Array(8);
  const outerState = new Uint32Array(8);
  const block64 = new Uint8Array(64);

  const saltPlusOne = new Uint8Array(salt.length + 4);
  saltPlusOne.set(salt);
  saltPlusOne[salt.length + 3] = 1;

  const firstInnerLen = Math.ceil((saltPlusOne.length + 9) / 64) * 64;
  const firstBuf = new Uint8Array(firstInnerLen);
  firstBuf.set(saltPlusOne);
  firstBuf[saltPlusOne.length] = 0x80;
  const firstBits = (64 + saltPlusOne.length) * 8;
  firstBuf[firstInnerLen - 4] = (firstBits >>> 24) & 0xff;
  firstBuf[firstInnerLen - 3] = (firstBits >>> 16) & 0xff;
  firstBuf[firstInnerLen - 2] = (firstBits >>> 8) & 0xff;
  firstBuf[firstInnerLen - 1] = firstBits & 0xff;

  innerState.set(ipadState);
  for (let off = 0; off < firstInnerLen; off += 64) {
    sha256Compress(innerState, firstBuf, off, w);
  }

  block64.fill(0);
  for (let i = 0; i < 8; i++) {
    block64[i * 4] = (innerState[i] >>> 24) & 0xff;
    block64[i * 4 + 1] = (innerState[i] >>> 16) & 0xff;
    block64[i * 4 + 2] = (innerState[i] >>> 8) & 0xff;
    block64[i * 4 + 3] = innerState[i] & 0xff;
  }
  block64[32] = 0x80;
  block64[62] = 0x03;
  block64[63] = 0x00;
  outerState.set(opadState);
  sha256Compress(outerState, block64, 0, w);

  const u = new Uint32Array(outerState);
  const t = new Uint32Array(outerState);

  for (let iter = 1; iter < iterations; iter++) {
    for (let i = 0; i < 8; i++) {
      block64[i * 4] = (u[i] >>> 24) & 0xff;
      block64[i * 4 + 1] = (u[i] >>> 16) & 0xff;
      block64[i * 4 + 2] = (u[i] >>> 8) & 0xff;
      block64[i * 4 + 3] = u[i] & 0xff;
    }
    innerState.set(ipadState);
    sha256Compress(innerState, block64, 0, w);

    for (let i = 0; i < 8; i++) {
      block64[i * 4] = (innerState[i] >>> 24) & 0xff;
      block64[i * 4 + 1] = (innerState[i] >>> 16) & 0xff;
      block64[i * 4 + 2] = (innerState[i] >>> 8) & 0xff;
      block64[i * 4 + 3] = innerState[i] & 0xff;
    }
    outerState.set(opadState);
    sha256Compress(outerState, block64, 0, w);

    for (let i = 0; i < 8; i++) {
      u[i] = outerState[i];
      t[i] = (t[i] ^ u[i]) >>> 0;
    }
  }

  const outBytes = new Uint8Array(32);
  for (let i = 0; i < 8; i++) {
    outBytes[i * 4] = (t[i] >>> 24) & 0xff;
    outBytes[i * 4 + 1] = (t[i] >>> 16) & 0xff;
    outBytes[i * 4 + 2] = (t[i] >>> 8) & 0xff;
    outBytes[i * 4 + 3] = t[i] & 0xff;
  }
  return outBytes;
}

function pbkdf2HmacSha256Hex(password: string, salt: Uint8Array, iterations = 65536): string {
  return bytesToHex(pbkdf2HmacSha256Bytes(password, salt, iterations));
}

/**
 * Hashea una contraseña usando PBKDF2-HMAC-SHA256 (65.536 iteraciones, sal criptográfica de 128 bits),
 * 100% compatible con PasswordHasher.java (Desktop) y verify_kredia_password (Supabase).
 * Formato resultante: <32-hex-salt>$<64-hex-hash>
 * Idempotente: si ya es un hash válido, lo conserva intacto.
 */
export function hashPassword(plainPassword: string, customSalt?: string): string {
  if (!plainPassword) return '';
  if (isHashedPassword(plainPassword)) return plainPassword.trim();
  const saltHex =
    customSalt && /^[0-9a-fA-F]{32}$/.test(customSalt.trim())
      ? customSalt.trim().toLowerCase()
      : generateCryptoSalt(32);
  const saltBytes = hexToBytes(saltHex)!;
  const hashHex = pbkdf2HmacSha256Hex(plainPassword.trim(), saltBytes, 65536);
  return `${saltHex}$${hashHex}`;
}

/**
 * Valida una contraseña contra un hash criptográfico almacenado en tiempo constante.
 * Soporta:
 * - <saltHex(32)>$<hashHex(64)> (PBKDF2-HMAC-SHA256 65.536 iteraciones — estándar unificado)
 * - sha256$<salt>$<hash> (formato legado para retrocompatibilidad con cuentas anteriores)
 * NUNCA acepta contraseñas almacenadas en texto plano.
 */
export function verifyPassword(plainPassword: string, storedHash: string): boolean {
  if (!plainPassword || !storedHash) return false;
  const trimmed = plainPassword.trim();
  const stored = storedHash.trim();

  // 1. Formato legado: sha256$salt$hash
  if (stored.startsWith('sha256$')) {
    const parts = stored.split('$');
    if (parts.length === 3 && parts[1].length > 0 && parts[2].length === 64) {
      const computed = sha256Hex(`${parts[1]}:${trimmed}`);
      return constantTimeHexEquals(computed, parts[2]);
    }
    return false;
  }

  // 2. Formato unificado PBKDF2-HMAC-SHA256: saltHex(32)$hashHex(64)
  if (stored.includes('$')) {
    const parts = stored.split('$');
    if (parts.length === 2 && parts[0].length === 32 && parts[1].length === 64) {
      const saltBytes = hexToBytes(parts[0]);
      if (saltBytes) {
        const computed = pbkdf2HmacSha256Hex(trimmed, saltBytes, 65536);
        return constantTimeHexEquals(computed, parts[1]);
      }
    }
  }

  // Sin retroceso a texto plano
  return false;
}

function xorCtrStream(input: Uint8Array, encKey: Uint8Array, iv: Uint8Array): Uint8Array {
  const out = new Uint8Array(input.length);
  const blockInput = new Uint8Array(iv.length + 4);
  blockInput.set(iv, 0);
  let counter = 0;
  for (let offset = 0; offset < input.length; offset += 32) {
    blockInput[iv.length] = (counter >>> 24) & 0xff;
    blockInput[iv.length + 1] = (counter >>> 16) & 0xff;
    blockInput[iv.length + 2] = (counter >>> 8) & 0xff;
    blockInput[iv.length + 3] = counter & 0xff;
    const keystream = hmacSha256Bytes(encKey, blockInput);
    const take = Math.min(32, input.length - offset);
    for (let i = 0; i < take; i++) {
      out[offset + i] = input[offset + i] ^ keystream[i];
    }
    counter++;
  }
  return out;
}

/**
 * Cifra un payload de texto (ej. backup JSON o secreto de bóveda) usando cifrado autenticado
 * Encrypt-then-MAC (kredia_backup_enc_v2):
 * - PBKDF2-HMAC-SHA256 (16.384 iteraciones) con salt CSPRNG de 128 bits
 * - Separación de subclaves encKey / macKey vía HMAC-SHA256
 * - Cifrado de flujo CTR-HMAC-SHA256 con IV CSPRNG de 128 bits
 * - Etiqueta de integridad HMAC-SHA256 verificada en tiempo constante
 */
export function encryptBackupData(plainJson: string, passwordKey: string): string {
  if (!plainJson || !passwordKey) throw new Error('Se requiere el contenido y la contraseña.');
  const saltBytes = getSecureRandomBytes(16);
  const ivBytes = getSecureRandomBytes(16);
  const iterations = 16384;

  const masterKey = pbkdf2HmacSha256Bytes(passwordKey.trim(), saltBytes, iterations);
  const encKey = hmacSha256Bytes(masterKey, utf8Encode('kredia:backup:enc:v2'));
  const macKey = hmacSha256Bytes(masterKey, utf8Encode('kredia:backup:mac:v2'));

  const plainBytes = utf8Encode(plainJson);
  const cipherBytes = xorCtrStream(plainBytes, encKey, ivBytes);

  const saltHex = bytesToHex(saltBytes);
  const ivHex = bytesToHex(ivBytes);
  const cipherHex = bytesToHex(cipherBytes);
  const macHex = bytesToHex(
    hmacSha256Bytes(macKey, utf8Encode(`kredia_backup_enc_v2|${iterations}|${saltHex}|${ivHex}|${cipherHex}`))
  );

  return JSON.stringify({
    format: 'kredia_backup_enc_v2',
    kdf: 'PBKDF2-HMAC-SHA256',
    iterations,
    salt: saltHex,
    iv: ivHex,
    mac: macHex,
    payload: cipherHex,
    exportedAt: new Date().toISOString(),
  });
}

/**
 * Descifra un payload cifrado v2 (Encrypt-then-MAC) o v1 (legado retrocompatible).
 * Lanza excepción ante clave incorrecta o cualquier alteración de 1 bit en el archivo.
 */
export function decryptBackupData(encryptedJsonString: string, passwordKey: string): string {
  if (!encryptedJsonString || !passwordKey) throw new Error('Datos o clave faltante.');
  let parsed: any;
  try {
    parsed = JSON.parse(encryptedJsonString);
  } catch {
    throw new Error('El archivo no tiene un formato válido de respaldo.');
  }

  // Formato v2: Encrypt-then-MAC autenticado
  if (parsed.format === 'kredia_backup_enc_v2') {
    const saltBytes = hexToBytes(String(parsed.salt || ''));
    const ivBytes = hexToBytes(String(parsed.iv || ''));
    const cipherBytes = hexToBytes(String(parsed.payload || ''));
    const expectedMac = String(parsed.mac || '');
    const iterations = Number(parsed.iterations) || 16384;
    if (!saltBytes || !ivBytes || !cipherBytes || expectedMac.length !== 64 || iterations < 1000) {
      throw new Error('El archivo de respaldo cifrado está corrupto o incompleto.');
    }

    const masterKey = pbkdf2HmacSha256Bytes(passwordKey.trim(), saltBytes, iterations);
    const encKey = hmacSha256Bytes(masterKey, utf8Encode('kredia:backup:enc:v2'));
    const macKey = hmacSha256Bytes(masterKey, utf8Encode('kredia:backup:mac:v2'));

    const computedMac = bytesToHex(
      hmacSha256Bytes(
        macKey,
        utf8Encode(`kredia_backup_enc_v2|${iterations}|${parsed.salt}|${parsed.iv}|${parsed.payload}`)
      )
    );

    if (!constantTimeHexEquals(computedMac, expectedMac)) {
      throw new Error('Clave incorrecta o el archivo de copia de seguridad fue alterado.');
    }

    const plainBytes = xorCtrStream(cipherBytes, encKey, ivBytes);
    return utf8Decode(plainBytes);
  }

  // Retrocompatibilidad lectura v1 (solo lectura para respaldos históricos)
  if (parsed.format === 'kredia_backup_enc_v1' && parsed.salt && parsed.payload) {
    const keyHash = sha256Hex(`${parsed.salt}:${passwordKey.trim()}`);
    const cipherHex = String(parsed.payload);
    const decryptedChars: string[] = [];

    for (let i = 0; i < cipherHex.length; i += 4) {
      const hexSlice = cipherHex.substring(i, i + 4);
      const code = parseInt(hexSlice, 16);
      const keyChar = keyHash.charCodeAt((i / 4) % keyHash.length);
      decryptedChars.push(String.fromCharCode(code ^ keyChar));
    }

    const decryptedText = decryptedChars.join('');
    const computedChecksum = sha256Hex(decryptedText).substring(0, 16);
    if (!constantTimeHexEquals(computedChecksum, String(parsed.checksum || ''))) {
      throw new Error('Clave incorrecta o el archivo de copia de seguridad está dañado.');
    }
    return decryptedText;
  }

  return encryptedJsonString;
}

// =========================================================================
// PROTECCIÓN CONTRA FUERZA BRUTA EN INICIOS DE SESIÓN (MÓVIL / WEB)
// =========================================================================
interface LockoutEntry {
  failedCount: number;
  firstFailedMs: number;
  lockedUntilMs: number | null;
}

const MAX_FAILED_ATTEMPTS = 5;
const FAILURE_WINDOW_MS = 15 * 60 * 1000;
const LOCKOUT_DURATION_MS = 15 * 60 * 1000;

class LoginLockoutTracker {
  private attempts = new Map<string, LockoutEntry>();

  public check(username: string, nowMs: number = Date.now()): { locked: boolean; remainingMinutes: number } {
    const key = (username || '').trim().toLowerCase();
    if (!key) return { locked: false, remainingMinutes: 0 };
    const entry = this.attempts.get(key);
    if (!entry || !entry.lockedUntilMs || entry.lockedUntilMs <= nowMs) {
      return { locked: false, remainingMinutes: 0 };
    }
    return {
      locked: true,
      remainingMinutes: Math.max(1, Math.ceil((entry.lockedUntilMs - nowMs) / 60000)),
    };
  }

  public recordFailure(username: string, nowMs: number = Date.now()): { locked: boolean; failedCount: number; remainingMinutes: number } {
    const key = (username || '').trim().toLowerCase();
    if (!key) return { locked: false, failedCount: 0, remainingMinutes: 0 };
    const prev = this.attempts.get(key);
    let failedCount = 1;
    let firstFailedMs = nowMs;
    if (prev && prev.firstFailedMs + FAILURE_WINDOW_MS > nowMs) {
      failedCount = prev.failedCount + 1;
      firstFailedMs = prev.firstFailedMs;
    }
    const lockedUntilMs = failedCount >= MAX_FAILED_ATTEMPTS ? nowMs + LOCKOUT_DURATION_MS : null;
    this.attempts.set(key, { failedCount, firstFailedMs, lockedUntilMs });
    return {
      locked: lockedUntilMs !== null,
      failedCount,
      remainingMinutes: lockedUntilMs ? Math.ceil(LOCKOUT_DURATION_MS / 60000) : 0,
    };
  }

  public clear(username: string): void {
    const key = (username || '').trim().toLowerCase();
    if (key) this.attempts.delete(key);
  }

  public resetAll(): void {
    this.attempts.clear();
  }
}

export const mobileLoginLockout = new LoginLockoutTracker();

/**
 * Enmascara un número de documento colombiano dejando visibles solo los últimos 4 dígitos.
 * Ejemplo: "1020456789" -> "CC ••••6789"
 */
export function maskDocumentNumber(docNumber: string): string {
  if (!docNumber) return '';
  const clean = docNumber.trim().replace(/\D/g, '');
  if (clean.length <= 4) return clean;
  const visible = clean.slice(-4);
  return `CC ••••${visible}`;
}
