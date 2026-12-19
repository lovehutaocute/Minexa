/**
 * Minexa cumulative usage stats module (USAGE_DB: mineserve-usage).
 * Public endpoint: POST /pulse (Android App UsageTracker.kt)
 * Protected endpoints: GET /api/usage, POST /api/usage/reset (admin portal only)
 */

import {
  adminJson,
  checkRateLimit,
  clientIp,
  publicJson,
  readJsonBody,
  timingSafeEqual,
} from './security.js';

const DEVICE_ID_RE = /^[A-Za-z0-9_-]{8,128}$/;

/** Handle Android App POST /pulse heartbeat (daily deduplicated by deviceId SHA-256). */
export async function handlePulse(request, env) {
  if (!env.USAGE_DB) {
    return publicJson({ ok: false, error: 'usage db not configured' }, 503);
  }

  if (env.PULSE_TOKEN) {
    const authHeader = request.headers.get('Authorization') || '';
    const token = authHeader.startsWith('Bearer ') ? authHeader.slice(7).trim() : authHeader.trim();
    if (!timingSafeEqual(token, env.PULSE_TOKEN)) {
      return publicJson({ ok: false, error: 'unauthorized' }, 401);
    }
  }

  const ip = clientIp(request);
  const pulseAllowed = await checkRateLimit(env.RL_PULSE, ip);
  if (!pulseAllowed) {
    return publicJson({ ok: false, error: 'rate limit exceeded' }, 429);
  }

  const body = await readJsonBody(request, 2048);
  if (!body.ok) {
    return publicJson({ ok: false, error: body.error }, body.status);
  }

  const deviceId = typeof body.data.deviceId === 'string' ? body.data.deviceId.trim() : '';
  if (!DEVICE_ID_RE.test(deviceId)) {
    return publicJson({ ok: false, error: 'invalid deviceId' }, 400);
  }

  const existing = await env.USAGE_DB.prepare('SELECT hash FROM devices WHERE hash = ? LIMIT 1')
    .bind(deviceId)
    .first();

  let newUser = false;
  if (!existing) {
    const newAllowed = await checkRateLimit(env.RL_NEW, ip);
    if (!newAllowed) {
      return publicJson({ ok: false, error: 'new device rate limit exceeded' }, 429);
    }
    const now = Date.now();
    const ins = await env.USAGE_DB.prepare(
      'INSERT OR IGNORE INTO devices (hash, created_at) VALUES (?, ?)'
    )
      .bind(deviceId, now)
      .run();

    if (ins?.meta?.changes > 0) {
      newUser = true;
      await env.USAGE_DB.prepare(
        "INSERT INTO counters (key, value) VALUES ('total', 1) ON CONFLICT(key) DO UPDATE SET value = value + 1"
      ).run();
    }
  }

  const row = await env.USAGE_DB.prepare("SELECT value FROM counters WHERE key = 'total'").first();
  const total = Number(row?.value || 0);
  return publicJson({ ok: true, newUser, total });
}

/** Read detailed usage summary for authenticated admin portal. */
export async function loadUsageStats(env) {
  if (!env.USAGE_DB) {
    return { total: 0, uniqueDevices: 0, last24h: 0, last7d: 0, available: false };
  }
  const now = Date.now();
  const t24h = now - 24 * 3600 * 1000;
  const t7d = now - 7 * 24 * 3600 * 1000;

  const [counterRow, devRow, d24Row, d7Row] = await Promise.all([
    env.USAGE_DB.prepare("SELECT value FROM counters WHERE key = 'total'").first(),
    env.USAGE_DB.prepare('SELECT COUNT(*) AS c FROM devices').first(),
    env.USAGE_DB.prepare('SELECT COUNT(*) AS c FROM devices WHERE created_at >= ?').bind(t24h).first(),
    env.USAGE_DB.prepare('SELECT COUNT(*) AS c FROM devices WHERE created_at >= ?').bind(t7d).first(),
  ]);

  return {
    available: true,
    total: Number(counterRow?.value || 0),
    uniqueDevices: Number(devRow?.c || 0),
    last24h: Number(d24Row?.c || 0),
    last7d: Number(d7Row?.c || 0),
    checkedAt: new Date(now).toISOString(),
  };
}

export async function handleUsageGet(env) {
  const stats = await loadUsageStats(env);
  return adminJson({ ok: true, stats });
}

export async function handleUsageReset(request, env) {
  if (!env.USAGE_DB) {
    return adminJson({ ok: false, error: '使用统计数据库未绑定' }, 503);
  }
  const ip = clientIp(request);
  const allowed = await checkRateLimit(env.RL_RESET, ip);
  if (!allowed) {
    return adminJson({ ok: false, error: '操作过于频繁，请稍后再试' }, 429);
  }
  const body = await readJsonBody(request, 2048);
  if (!body.ok) {
    return adminJson({ ok: false, error: body.error }, body.status);
  }
  if (body.data.confirm !== 'RESET') {
    return adminJson({ ok: false, error: '请输入确认词 RESET 后再重置统计数据' }, 400);
  }

  await Promise.all([
    env.USAGE_DB.prepare('DELETE FROM devices').run(),
    env.USAGE_DB.prepare("INSERT OR REPLACE INTO counters (key, value) VALUES ('total', 0)").run(),
  ]);

  const stats = await loadUsageStats(env);
  return adminJson({ ok: true, stats });
}
