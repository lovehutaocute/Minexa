/**
 * Shared crypto, HTTP, validation, rate-limit, and response security helpers.
 */

export const MAX_LOGIN_FAIL_PER_WINDOW = 10;
export const LOGIN_WINDOW_SECONDS = 900; // 15 minutes

/** Constant-time string comparison; returns false if either value is empty. */
export function timingSafeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  const maxLen = Math.max(ab.length, bb.length);
  let diff = ab.length ^ bb.length;
  for (let i = 0; i < maxLen; i++) {
    diff |= (ab[i] || 0) ^ (bb[i] || 0);
  }
  return diff === 0 && ab.length > 0;
}

export async function sha256Hex(input) {
  const data = new TextEncoder().encode(String(input));
  const digest = await crypto.subtle.digest('SHA-256', data);
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

export async function hmacSha256B64Url(message, secret) {
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey(
    'raw',
    enc.encode(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign']
  );
  const sig = await crypto.subtle.sign('HMAC', key, enc.encode(message));
  return bytesToBase64Url(new Uint8Array(sig));
}

export function randomHex(byteLen) {
  const arr = new Uint8Array(byteLen);
  crypto.getRandomValues(arr);
  return Array.from(arr, (b) => b.toString(16).padStart(2, '0')).join('');
}

export function bytesToBase64Url(bytes) {
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

export function utf8ToBase64(str) {
  const bytes = new TextEncoder().encode(str);
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin);
}

export function base64ToUtf8(b64) {
  const bin = atob(b64);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return new TextDecoder().decode(bytes);
}

export function utf8ToBase64Url(str) {
  return bytesToBase64Url(new TextEncoder().encode(str));
}

export function base64UrlToUtf8(b64url) {
  let b64 = String(b64url || '').replace(/-/g, '+').replace(/_/g, '/');
  while (b64.length % 4) b64 += '=';
  return base64ToUtf8(b64);
}

export function safeJsonParse(raw, fallback) {
  if (!raw || typeof raw !== 'string') return fallback;
  try {
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}

export function parseCookies(header) {
  const out = {};
  if (!header || typeof header !== 'string') return out;
  for (const part of header.split(';')) {
    const idx = part.indexOf('=');
    if (idx <= 0) continue;
    const k = part.slice(0, idx).trim();
    const v = part.slice(idx + 1).trim();
    if (k) out[k] = v;
  }
  return out;
}

export function clientIp(request) {
  return (request.headers.get('CF-Connecting-IP') || 'unknown').trim();
}

export function sameOriginOk(request, url) {
  const origin = request.headers.get('Origin');
  if (origin !== null) {
    return origin === url.origin;
  }
  const sfs = request.headers.get('Sec-Fetch-Site');
  if (sfs && sfs !== 'same-origin' && sfs !== 'none') {
    return false;
  }
  return true;
}

/** Workers native Rate Limiting binding check (fail-open when unbound). */
export async function checkRateLimit(limiter, key) {
  if (!limiter || typeof limiter.limit !== 'function') return true;
  try {
    const res = await limiter.limit({ key });
    return Boolean(res && res.success);
  } catch {
    return true;
  }
}

export async function getKvRateLimit(kv, key) {
  if (!kv) return { blocked: false, count: 0 };
  const raw = await kv.get(key);
  if (!raw) return { blocked: false, count: 0 };
  const data = safeJsonParse(raw, null);
  if (!data || typeof data.count !== 'number') return { blocked: false, count: 0 };
  return { blocked: data.count >= MAX_LOGIN_FAIL_PER_WINDOW, count: data.count };
}

export async function recordKvFailure(kv, key) {
  if (!kv) return;
  const cur = await getKvRateLimit(kv, key);
  const next = { count: cur.count + 1, updatedAt: Date.now() };
  await kv.put(key, JSON.stringify(next), { expirationTtl: LOGIN_WINDOW_SECONDS });
}

export async function clearKvRateLimit(kv, key) {
  if (!kv) return;
  await kv.delete(key);
}

export async function readJsonBody(request, maxBytes = 32 * 1024) {
  const contentLen = Number(request.headers.get('Content-Length') || 0);
  if (contentLen > maxBytes) {
    return { ok: false, status: 413, error: '请求体过大' };
  }
  try {
    const text = await request.text();
    if (text.length > maxBytes) {
      return { ok: false, status: 413, error: '请求体过大' };
    }
    const data = JSON.parse(text);
    if (!data || typeof data !== 'object' || Array.isArray(data)) {
      return { ok: false, status: 400, error: 'JSON 请求体必须是对象' };
    }
    return { ok: true, data };
  } catch {
    return { ok: false, status: 400, error: 'JSON 格式错误' };
  }
}

export function sanitizeErrorMessage(err) {
  const msg = String(err && err.message ? err.message : err || 'unknown error');
  return msg
    .replace(/(ghp_|github_pat_|cfat_|Bearer\s+)[A-Za-z0-9_\-.]+/gi, '[REDACTED]')
    .slice(0, 180);
}

export function publicCorsHeaders(extra = {}) {
  return {
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
    'Access-Control-Allow-Headers': 'Content-Type, X-Key, X-Reset-Code, Authorization',
    'X-Content-Type-Options': 'nosniff',
    ...extra,
  };
}

export function publicJson(obj, status = 200, cacheControl = 'no-store') {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': cacheControl,
      ...publicCorsHeaders(),
    },
  });
}

export function publicRawJson(text, status = 200, cacheControl = 'no-store') {
  return new Response(text, {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': cacheControl,
      ...publicCorsHeaders(),
    },
  });
}

export function adminSecurityHeaders(nonce) {
  const headers = {
    'Cache-Control': 'no-store',
    'X-Robots-Tag': 'noindex, nofollow',
    'X-Content-Type-Options': 'nosniff',
    'X-Frame-Options': 'DENY',
    'Referrer-Policy': 'no-referrer',
  };
  if (nonce) {
    headers['Content-Security-Policy'] =
      `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'nonce-${nonce}'; connect-src 'self'; img-src 'self' data:; form-action 'self'; frame-ancestors 'none'; base-uri 'none'`;
  }
  return headers;
}

export function adminJson(obj, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      ...adminSecurityHeaders(),
      'Content-Type': 'application/json; charset=utf-8',
      ...extraHeaders,
    },
  });
}

export function adminHtml(html, nonce, status = 200) {
  return new Response(html, {
    status,
    headers: {
      ...adminSecurityHeaders(nonce),
      'Content-Type': 'text/html; charset=utf-8',
    },
  });
}

export function redirect302(target) {
  return new Response(null, {
    status: 302,
    headers: {
      'Location': target,
      'Cache-Control': 'no-store',
      'X-Robots-Tag': 'noindex, nofollow',
    },
  });
}

export function escapeHtml(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}
