/**
 * Minexa crash report & query module (CRASH_DB: minexa-crash).
 * Public endpoint (crash.xn--fjqu03a.top): POST /report (authenticated via X-Key === REPORT_KEY)
 * Protected endpoints (admin.xn--fjqu03a.top): GET /api/crash/list
 */

import {
  adminJson,
  checkRateLimit,
  clientIp,
  publicJson,
  readJsonBody,
  sha256Hex,
  timingSafeEqual,
} from './security.js';

const DEDUPE_WINDOW_MS = 24 * 3600 * 1000;
const RETENTION_DAYS_MS = 90 * 24 * 3600 * 1000;
const MAX_ROWS_RETENTION = 500;
const DEFAULT_PAGE_SIZE = 20;
const MAX_PAGE_SIZE = 50;

export function normalizeStackForFingerprint(stack) {
  return String(stack || '')
    .split('\n')
    .slice(0, 12)
    .map((line) =>
      line
        .trim()
        .replace(/0x[0-9a-fA-F]+/g, '0x?')
        .replace(/@[0-9a-fA-F]+/g, '@?')
        .replace(/:\d+\)/g, ':?)')
        .replace(/\b\d{4,}\b/g, '?')
    )
    .join('\n');
}

function clampStr(v, maxLen) {
  if (v == null) return '';
  return String(v).trim().slice(0, maxLen);
}

/** Handle Android App POST /report. */
export async function handleCrashReport(request, env) {
  if (!env.CRASH_DB) {
    return publicJson({ ok: false, error: 'crash db not configured' }, 503);
  }
  if (!env.REPORT_KEY) {
    return publicJson({ ok: false, error: 'REPORT_KEY not configured' }, 503);
  }

  const key = request.headers.get('X-Key') || '';
  if (!timingSafeEqual(key, env.REPORT_KEY)) {
    return publicJson({ ok: false, error: 'forbidden' }, 403);
  }

  const ip = clientIp(request);
  const allowed = await checkRateLimit(env.RL_REPORT, ip);
  if (!allowed) {
    return publicJson({ ok: false, error: 'rate limit exceeded' }, 429);
  }

  const body = await readJsonBody(request, 64 * 1024);
  if (!body.ok) {
    return publicJson({ ok: false, error: body.error }, body.status);
  }

  const d = body.data;
  const stack = clampStr(d.stack, 32 * 1024);
  if (!stack) {
    return publicJson({ ok: false, error: 'missing stack' }, 400);
  }

  const version = clampStr(d.version, 64);
  const versionCode = Number.isFinite(Number(d.versionCode)) ? Math.trunc(Number(d.versionCode)) : 0;
  const model = clampStr(d.model, 120);
  const android = clampStr(d.android, 64);
  const abi = clampStr(d.abi, 64);
  const thread = clampStr(d.thread, 120);
  const occurredAtRaw = Number(d.occurredAt ?? d.occurred_at ?? 0);
  const now = Date.now();
  const occurredAt = Number.isFinite(occurredAtRaw) && occurredAtRaw > 0 ? Math.trunc(occurredAtRaw) : now;

  const normalized = normalizeStackForFingerprint(stack);
  const fingerprint = await sha256Hex(`${normalized}\n${version}|${versionCode}`);

  const cutoff24h = now - DEDUPE_WINDOW_MS;
  const existing = await env.CRASH_DB.prepare(
    'SELECT id FROM crashes WHERE fingerprint = ? AND created_at >= ? ORDER BY id DESC LIMIT 1'
  )
    .bind(fingerprint, cutoff24h)
    .first();

  if (existing && existing.id != null) {
    await env.CRASH_DB.prepare(
      'UPDATE crashes SET occurrences = occurrences + 1, last_at = ? WHERE id = ?'
    )
      .bind(now, existing.id)
      .run();
    return publicJson({ ok: true, deduped: true, id: existing.id });
  }

  const res = await env.CRASH_DB.prepare(
    `INSERT INTO crashes
      (fingerprint, version, versionCode, model, android, abi, thread, stack, occurred_at, created_at, occurrences, last_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)`
  )
    .bind(fingerprint, version, versionCode, model, android, abi, thread, stack, occurredAt, now, occurredAt)
    .run();

  // Best-effort retention pruning
  try {
    const oldCutoff = now - RETENTION_DAYS_MS;
    await env.CRASH_DB.prepare('DELETE FROM crashes WHERE created_at < ?').bind(oldCutoff).run();
    await env.CRASH_DB.prepare(
      'DELETE FROM crashes WHERE id NOT IN (SELECT id FROM crashes ORDER BY id DESC LIMIT ?)'
    )
      .bind(MAX_ROWS_RETENTION)
      .run();
  } catch {
    // Non-fatal cleanup failure
  }

  return publicJson({
    ok: true,
    deduped: false,
    id: res?.meta?.last_row_id ?? null,
  });
}

/** Load crash summary counts for overview KPI cards. */
export async function loadCrashSummary(env) {
  if (!env.CRASH_DB) {
    return { available: false, rowsCount: 0, totalOccurrences: 0, recent24h: 0, latestAt: null };
  }
  const t24h = Date.now() - DEDUPE_WINDOW_MS;
  const [agg, rec] = await Promise.all([
    env.CRASH_DB.prepare(
      'SELECT COUNT(*) AS rowsCount, COALESCE(SUM(occurrences), 0) AS totalOccurrences, MAX(created_at) AS latestAt FROM crashes'
    ).first(),
    env.CRASH_DB.prepare(
      'SELECT COUNT(*) AS recent24h FROM crashes WHERE created_at >= ? OR last_at >= ?'
    )
      .bind(t24h, t24h)
      .first(),
  ]);

  return {
    available: true,
    rowsCount: Number(agg?.rowsCount || 0),
    totalOccurrences: Number(agg?.totalOccurrences || 0),
    recent24h: Number(rec?.recent24h || 0),
    latestAt: agg?.latestAt ? Number(agg.latestAt) : null,
  };
}

/** Query filtered, paginated crash records + facets for authenticated admin portal. */
export async function handleCrashList(url, env) {
  if (!env.CRASH_DB) {
    return adminJson({ ok: false, error: '崩溃数据库未绑定' }, 503);
  }

  const q = (url.searchParams.get('q') || '').trim().slice(0, 120);
  const version = (url.searchParams.get('version') || '').trim().slice(0, 64);
  const model = (url.searchParams.get('model') || '').trim().slice(0, 120);
  const android = (url.searchParams.get('android') || '').trim().slice(0, 64);
  const page = Math.max(1, Math.trunc(Number(url.searchParams.get('page') || 1) || 1));
  const pageSize = Math.min(
    MAX_PAGE_SIZE,
    Math.max(5, Math.trunc(Number(url.searchParams.get('pageSize') || DEFAULT_PAGE_SIZE) || DEFAULT_PAGE_SIZE))
  );

  const where = [];
  const binds = [];
  if (q) {
    const like = `%${q}%`;
    where.push('(stack LIKE ? OR model LIKE ? OR version LIKE ? OR thread LIKE ?)');
    binds.push(like, like, like, like);
  }
  if (version) {
    where.push('version = ?');
    binds.push(version);
  }
  if (model) {
    where.push('model = ?');
    binds.push(model);
  }
  if (android) {
    where.push('android = ?');
    binds.push(android);
  }

  const whereSql = where.length > 0 ? `WHERE ${where.join(' AND ')}` : '';
  const offset = (page - 1) * pageSize;

  const countStmt = env.CRASH_DB.prepare(`SELECT COUNT(*) AS cnt FROM crashes ${whereSql}`).bind(...binds);
  const rowsStmt = env.CRASH_DB.prepare(
    `SELECT id, fingerprint, version, versionCode, model, android, abi, thread, stack, occurred_at, created_at, occurrences, last_at
     FROM crashes ${whereSql}
     ORDER BY CASE WHEN last_at > created_at THEN last_at ELSE created_at END DESC, id DESC
     LIMIT ? OFFSET ?`
  ).bind(...binds, pageSize, offset);

  const [countRes, rowsRes, verRes, modelRes, andRes, summary] = await Promise.all([
    countStmt.first(),
    rowsStmt.all(),
    env.CRASH_DB.prepare("SELECT DISTINCT version FROM crashes WHERE version <> '' ORDER BY version DESC LIMIT 50").all(),
    env.CRASH_DB.prepare("SELECT DISTINCT model FROM crashes WHERE model <> '' ORDER BY model ASC LIMIT 80").all(),
    env.CRASH_DB.prepare("SELECT DISTINCT android FROM crashes WHERE android <> '' ORDER BY android DESC LIMIT 30").all(),
    loadCrashSummary(env),
  ]);

  const total = Number(countRes?.cnt || 0);
  const totalPages = Math.max(1, Math.ceil(total / pageSize));

  return adminJson({
    ok: true,
    total,
    page,
    pageSize,
    totalPages,
    rows: rowsRes?.results || [],
    facets: {
      versions: (verRes?.results || []).map((r) => r.version),
      models: (modelRes?.results || []).map((r) => r.model),
      androids: (andRes?.results || []).map((r) => r.android),
    },
    summary,
  });
}
