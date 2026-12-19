/**
 * Unified single-password authentication & HMAC-SHA256 session cookie + CSRF.
 */

import {
  adminJson,
  base64UrlToUtf8,
  checkRateLimit,
  clearKvRateLimit,
  clientIp,
  getKvRateLimit,
  hmacSha256B64Url,
  parseCookies,
  randomHex,
  readJsonBody,
  recordKvFailure,
  safeJsonParse,
  sameOriginOk,
  timingSafeEqual,
  utf8ToBase64Url,
} from './security.js';

export const SESSION_COOKIE_NAME = 'minexa_admin_session';
export const SESSION_TTL_SECONDS = 12 * 3600; // 12 hours

export function hasAuthSecrets(env) {
  return Boolean(
    env &&
    typeof env.ADMIN_PASSWORD === 'string' &&
    env.ADMIN_PASSWORD.length >= 1 &&
    typeof env.SESSION_SECRET === 'string' &&
    env.SESSION_SECRET.length >= 16
  );
}

/** Verify session cookie using HMAC-SHA256 and check expiration. */
export async function authenticateRequest(request, env) {
  if (!hasAuthSecrets(env)) {
    return { ok: false, configured: false, session: null };
  }
  const cookies = parseCookies(request.headers.get('Cookie') || '');
  const token = cookies[SESSION_COOKIE_NAME];
  if (!token) {
    return { ok: false, configured: true, session: null };
  }
  const dotIdx = token.indexOf('.');
  if (dotIdx <= 0) {
    return { ok: false, configured: true, session: null };
  }
  const payloadB64 = token.slice(0, dotIdx);
  const sigB64 = token.slice(dotIdx + 1);
  if (!payloadB64 || !sigB64) {
    return { ok: false, configured: true, session: null };
  }

  const expectedSig = await hmacSha256B64Url(payloadB64, env.SESSION_SECRET);
  if (!timingSafeEqual(sigB64, expectedSig)) {
    return { ok: false, configured: true, session: null };
  }

  let payload;
  try {
    payload = safeJsonParse(base64UrlToUtf8(payloadB64), null);
  } catch {
    return { ok: false, configured: true, session: null };
  }

  if (!payload || typeof payload.exp !== 'number' || typeof payload.csrf !== 'string') {
    return { ok: false, configured: true, session: null };
  }
  if (Math.floor(Date.now() / 1000) >= payload.exp) {
    return { ok: false, configured: true, session: null };
  }

  return { ok: true, configured: true, session: payload };
}

export function verifyCsrf(request, session) {
  const token = request.headers.get('X-CSRF-Token') || '';
  return Boolean(session && session.csrf && timingSafeEqual(token, session.csrf));
}

function buildSessionCookieHeader(value, url, maxAge) {
  const isHttps = url.protocol === 'https:';
  const attrs = [
    `${SESSION_COOKIE_NAME}=${value}`,
    'Path=/',
    `Max-Age=${maxAge}`,
    'HttpOnly',
    'SameSite=Strict',
  ];
  if (isHttps) attrs.push('Secure');
  return attrs.join('; ');
}

export async function handleLogin(request, url, env) {
  if (!sameOriginOk(request, url)) {
    return adminJson({ ok: false, error: '非法跨站请求来源' }, 403);
  }
  if (!hasAuthSecrets(env)) {
    return adminJson({ ok: false, error: '服务尚未配置 ADMIN_PASSWORD 或 SESSION_SECRET' }, 503);
  }

  const ip = clientIp(request);
  const allowedRl = await checkRateLimit(env.RL_LOGIN, ip);
  const rlKey = `rl:login:${ip}`;
  const kvRl = await getKvRateLimit(env.DONATE_KV, rlKey);
  if (!allowedRl || kvRl.blocked) {
    return adminJson({ ok: false, error: '尝试次数过多，请 15 分钟后再试' }, 429);
  }

  const body = await readJsonBody(request, 4096);
  if (!body.ok) {
    return adminJson({ ok: false, error: body.error }, body.status);
  }
  const password = typeof body.data.password === 'string' ? body.data.password : '';
  if (!timingSafeEqual(password, env.ADMIN_PASSWORD)) {
    await recordKvFailure(env.DONATE_KV, rlKey);
    return adminJson({ ok: false, error: '密码错误' }, 401);
  }

  await clearKvRateLimit(env.DONATE_KV, rlKey);

  const nowSec = Math.floor(Date.now() / 1000);
  const sessionPayload = {
    iat: nowSec,
    exp: nowSec + SESSION_TTL_SECONDS,
    csrf: randomHex(24),
    jti: randomHex(12),
  };
  const payloadB64 = utf8ToBase64Url(JSON.stringify(sessionPayload));
  const sigB64 = await hmacSha256B64Url(payloadB64, env.SESSION_SECRET);
  const cookieVal = `${payloadB64}.${sigB64}`;

  return adminJson(
    { ok: true },
    200,
    { 'Set-Cookie': buildSessionCookieHeader(cookieVal, url, SESSION_TTL_SECONDS) }
  );
}

export async function handleLogout(request, url, session) {
  if (!sameOriginOk(request, url)) {
    return adminJson({ ok: false, error: '非法跨站请求来源' }, 403);
  }
  if (!verifyCsrf(request, session)) {
    return adminJson({ ok: false, error: 'CSRF 校验失败' }, 403);
  }
  return adminJson(
    { ok: true },
    200,
    { 'Set-Cookie': buildSessionCookieHeader('', url, 0) }
  );
}
