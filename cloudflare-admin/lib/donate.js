/**
 * Minexa donate config module (DONATE_KV: cfg:current, cfg:history, sync:state + GitHub backup sync).
 * Public endpoints (donate.xn--fjqu03a.top): GET /config, GET /donate-config.json
 * Protected admin endpoints (admin.xn--fjqu03a.top): state, validate, update, retry, sync-from-github, rollback
 */

import {
  adminJson,
  base64ToUtf8,
  publicJson,
  publicRawJson,
  readJsonBody,
  safeJsonParse,
  sanitizeErrorMessage,
  utf8ToBase64,
} from './security.js';

export const KV_KEYS = {
  CURRENT: 'cfg:current',
  HISTORY: 'cfg:history',
  SYNC: 'sync:state',
};

const DEFAULT_GITHUB = {
  owner: 'lovehutaocute',
  repo: 'Mineoxa',
  branch: 'master',
  path: 'docs/donate-config.json',
};

const MAX_HISTORY_ITEMS = 30;
const PUBLIC_CACHE_SECONDS = 60;

export function githubMeta(env) {
  return {
    owner: env.GITHUB_OWNER || DEFAULT_GITHUB.owner,
    repo: env.GITHUB_REPO || DEFAULT_GITHUB.repo,
    branch: env.GITHUB_BRANCH || DEFAULT_GITHUB.branch,
    path: env.GITHUB_PATH || DEFAULT_GITHUB.path,
  };
}

export function defaultSyncState() {
  return {
    cloudflare: { status: 'uninitialized', version: null, updatedAt: null, error: null },
    github: { status: 'uninitialized', version: null, updatedAt: null, sha: null, htmlUrl: null, error: null },
  };
}

/** Public endpoint for Android DonateConfig.kt. */
export async function handlePublicDonateConfig(env) {
  if (!env.DONATE_KV) {
    return publicJson({ ok: false, error: 'DONATE_KV not configured' }, 503);
  }
  const raw = await env.DONATE_KV.get(KV_KEYS.CURRENT);
  if (!raw) {
    return publicJson(
      { ok: false, error: '捐赠配置尚未初始化，请先在后台保存一次配置' },
      404
    );
  }
  return publicRawJson(raw, 200, `public, max-age=${PUBLIC_CACHE_SECONDS}`);
}

export async function loadDonateState(env) {
  if (!env.DONATE_KV) {
    return {
      current: null,
      history: [],
      sync: defaultSyncState(),
      githubTarget: githubMeta(env),
      tokenConfigured: tokenConfiguredFlags(env),
    };
  }
  const [rawCur, rawHist, rawSync] = await Promise.all([
    env.DONATE_KV.get(KV_KEYS.CURRENT),
    env.DONATE_KV.get(KV_KEYS.HISTORY),
    env.DONATE_KV.get(KV_KEYS.SYNC),
  ]);

  const current = safeJsonParse(rawCur, null);
  const history = safeJsonParse(rawHist, []);
  const sync = safeJsonParse(rawSync, null) || defaultSyncState();

  return {
    current,
    history: Array.isArray(history) ? history : [],
    sync,
    githubTarget: githubMeta(env),
    tokenConfigured: tokenConfiguredFlags(env),
  };
}

function tokenConfiguredFlags(env) {
  return {
    adminPassword: Boolean(env.ADMIN_PASSWORD),
    sessionSecret: Boolean(env.SESSION_SECRET),
    githubToken: Boolean(env.GITHUB_TOKEN),
    reportKey: Boolean(env.REPORT_KEY),
  };
}

export async function publishNewConfig(env, validatedConfig, note) {
  const state = await loadDonateState(env);
  const nextVersion = Math.max(Number(state.current?.version || 0), 0) + 1;

  const nowIso = new Date().toISOString();
  const nextConfig = {
    ...validatedConfig,
    version: nextVersion,
    updatedAt: nowIso,
  };

  const sync = state.sync || defaultSyncState();

  // 1. Write Cloudflare KV primary source
  await env.DONATE_KV.put(KV_KEYS.CURRENT, JSON.stringify(nextConfig, null, 2) + '\n');
  sync.cloudflare = {
    status: 'synced',
    version: nextVersion,
    updatedAt: nowIso,
    error: null,
  };

  // 2. Sync to GitHub backup source
  const ghResult = await pushConfigToGithub(env, nextConfig, note);
  if (ghResult.ok) {
    sync.github = {
      status: 'synced',
      version: nextVersion,
      updatedAt: nowIso,
      sha: ghResult.sha,
      htmlUrl: ghResult.htmlUrl,
      error: null,
    };
  } else {
    sync.github = {
      status: 'failed',
      version: sync.github?.version ?? null,
      updatedAt: sync.github?.updatedAt ?? null,
      sha: sync.github?.sha ?? null,
      htmlUrl: sync.github?.htmlUrl ?? null,
      error: ghResult.error,
    };
  }

  // 3. Record version snapshot (max 30 items)
  const historyEntry = {
    version: nextVersion,
    updatedAt: nowIso,
    note: note || '',
    config: nextConfig,
    githubSha: ghResult.ok ? ghResult.sha : null,
  };
  const nextHistory = [historyEntry, ...state.history.filter((x) => x.version !== nextVersion)]
    .slice(0, MAX_HISTORY_ITEMS);

  await Promise.all([
    env.DONATE_KV.put(KV_KEYS.HISTORY, JSON.stringify(nextHistory)),
    env.DONATE_KV.put(KV_KEYS.SYNC, JSON.stringify(sync)),
  ]);

  return {
    current: nextConfig,
    history: nextHistory,
    sync,
    githubTarget: githubMeta(env),
    tokenConfigured: tokenConfiguredFlags(env),
  };
}

export async function retrySyncTarget(env, target) {
  const state = await loadDonateState(env);
  const current = state.current;
  if (!current) {
    return { ok: false, status: 400, error: '当前没有可同步的配置，请先提交一次配置', state };
  }
  const check = validateDonatePayload(current, { requireVersion: true });
  if (!check.ok) {
    return { ok: false, status: 500, error: `当前主配置校验失败：${check.error}`, state };
  }

  const sync = state.sync || defaultSyncState();
  const nowIso = new Date().toISOString();

  if (target === 'cloudflare') {
    await env.DONATE_KV.put(KV_KEYS.CURRENT, JSON.stringify(check.config, null, 2) + '\n');
    sync.cloudflare = {
      status: 'synced',
      version: check.config.version,
      updatedAt: nowIso,
      error: null,
    };
    await env.DONATE_KV.put(KV_KEYS.SYNC, JSON.stringify(sync));
    return { ok: true, state: { ...state, sync } };
  }

  const ghResult = await pushConfigToGithub(env, check.config, `重试同步 v${check.config.version}`);
  if (ghResult.ok) {
    sync.github = {
      status: 'synced',
      version: check.config.version,
      updatedAt: nowIso,
      sha: ghResult.sha,
      htmlUrl: ghResult.htmlUrl,
      error: null,
    };
    const nextHistory = state.history.map((item) =>
      item.version === check.config.version ? { ...item, githubSha: ghResult.sha } : item
    );
    await Promise.all([
      env.DONATE_KV.put(KV_KEYS.SYNC, JSON.stringify(sync)),
      env.DONATE_KV.put(KV_KEYS.HISTORY, JSON.stringify(nextHistory)),
    ]);
    return { ok: true, state: { ...state, sync, history: nextHistory } };
  }

  sync.github = {
    status: 'failed',
    version: sync.github?.version ?? null,
    updatedAt: sync.github?.updatedAt ?? null,
    sha: sync.github?.sha ?? null,
    htmlUrl: sync.github?.htmlUrl ?? null,
    error: ghResult.error,
  };
  await env.DONATE_KV.put(KV_KEYS.SYNC, JSON.stringify(sync));
  return { ok: false, status: 502, error: ghResult.error, state: { ...state, sync } };
}

export async function recoverFromGithub(env) {
  const state = await loadDonateState(env);
  const fetched = await fetchConfigFromGithub(env);
  if (!fetched.ok) {
    return { ok: false, status: 502, error: fetched.error, state };
  }

  const check = validateDonatePayload(fetched.config, { requireVersion: true });
  if (!check.ok) {
    return { ok: false, status: 422, error: `GitHub 配置文件校验失败，已拒绝恢复：${check.error}`, state };
  }

  const nowIso = new Date().toISOString();
  await env.DONATE_KV.put(KV_KEYS.CURRENT, JSON.stringify(check.config, null, 2) + '\n');

  const sync = state.sync || defaultSyncState();
  sync.cloudflare = {
    status: 'synced',
    version: check.config.version,
    updatedAt: nowIso,
    error: null,
  };
  sync.github = {
    status: 'synced',
    version: check.config.version,
    updatedAt: check.config.updatedAt || nowIso,
    sha: fetched.sha,
    htmlUrl: fetched.htmlUrl,
    error: null,
  };

  const historyEntry = {
    version: check.config.version,
    updatedAt: check.config.updatedAt || nowIso,
    note: '从 GitHub 恢复同步',
    config: check.config,
    githubSha: fetched.sha,
  };
  const nextHistory = [historyEntry, ...state.history.filter((x) => x.version !== check.config.version)]
    .slice(0, MAX_HISTORY_ITEMS);

  await Promise.all([
    env.DONATE_KV.put(KV_KEYS.SYNC, JSON.stringify(sync)),
    env.DONATE_KV.put(KV_KEYS.HISTORY, JSON.stringify(nextHistory)),
  ]);

  return {
    ok: true,
    state: {
      ...state,
      current: check.config,
      history: nextHistory,
      sync,
    },
  };
}

export async function rollbackToVersion(env, targetVersion) {
  const state = await loadDonateState(env);
  const found = state.history.find((item) => Number(item.version) === targetVersion);
  if (!found || !found.config) {
    return { ok: false, status: 404, error: `历史快照中未找到 v${targetVersion}` };
  }
  const check = validateDonatePayload(found.config, { requireVersion: true });
  if (!check.ok) {
    return { ok: false, status: 422, error: `目标版本快照不合法，禁止回滚：${check.error}` };
  }
  const nextState = await publishNewConfig(env, check.config, `回滚自 v${targetVersion}`);
  return { ok: true, state: nextState };
}

function githubHeaders(token) {
  return {
    'Authorization': `Bearer ${token}`,
    'Accept': 'application/vnd.github+json',
    'User-Agent': 'Mineoxa-Admin-Worker/1.0',
    'X-GitHub-Api-Version': '2022-11-28',
    'Content-Type': 'application/json',
  };
}

async function pushConfigToGithub(env, configObj, note) {
  if (!env.GITHUB_TOKEN) {
    return { ok: false, error: 'Worker 未配置 GITHUB_TOKEN Secret' };
  }
  const meta = githubMeta(env);
  const encodedPath = meta.path.split('/').map(encodeURIComponent).join('/');
  const apiUrl = `https://api.github.com/repos/${encodeURIComponent(meta.owner)}/${encodeURIComponent(meta.repo)}/contents/${encodedPath}`;

  try {
    let currentSha = null;
    const getResp = await fetch(`${apiUrl}?ref=${encodeURIComponent(meta.branch)}`, {
      method: 'GET',
      headers: githubHeaders(env.GITHUB_TOKEN),
    });
    if (getResp.status === 200) {
      const existing = await getResp.json();
      if (existing && typeof existing.sha === 'string') {
        currentSha = existing.sha;
      }
    } else if (getResp.status !== 404) {
      return { ok: false, error: `GitHub 读取文件状态失败 (HTTP ${getResp.status})` };
    }

    const fileText = JSON.stringify(configObj, null, 2) + '\n';
    const commitMsg = note
      ? `chore(donate): sync v${configObj.version} (${note})`
      : `chore(donate): sync donate config v${configObj.version}`;
    const payload = {
      message: commitMsg.slice(0, 120),
      content: utf8ToBase64(fileText),
      branch: meta.branch,
    };
    if (currentSha) payload.sha = currentSha;

    const putResp = await fetch(apiUrl, {
      method: 'PUT',
      headers: githubHeaders(env.GITHUB_TOKEN),
      body: JSON.stringify(payload),
    });
    if (!putResp.ok) {
      return { ok: false, error: `GitHub 提交失败 (HTTP ${putResp.status})` };
    }
    const putData = await putResp.json();
    const sha = putData?.commit?.sha || putData?.content?.sha || null;
    const htmlUrl = putData?.content?.html_url || `https://github.com/${meta.owner}/${meta.repo}/blob/${meta.branch}/${meta.path}`;
    return { ok: true, sha, htmlUrl };
  } catch (err) {
    return { ok: false, error: `GitHub 网络异常：${sanitizeErrorMessage(err)}` };
  }
}

async function fetchConfigFromGithub(env) {
  if (!env.GITHUB_TOKEN) {
    return { ok: false, error: 'Worker 未配置 GITHUB_TOKEN Secret' };
  }
  const meta = githubMeta(env);
  const encodedPath = meta.path.split('/').map(encodeURIComponent).join('/');
  const apiUrl = `https://api.github.com/repos/${encodeURIComponent(meta.owner)}/${encodeURIComponent(meta.repo)}/contents/${encodedPath}?ref=${encodeURIComponent(meta.branch)}`;

  try {
    const resp = await fetch(apiUrl, {
      method: 'GET',
      headers: githubHeaders(env.GITHUB_TOKEN),
    });
    if (!resp.ok) {
      return { ok: false, error: `GitHub 拉取失败 (HTTP ${resp.status})` };
    }
    const data = await resp.json();
    if (!data || typeof data.content !== 'string') {
      return { ok: false, error: 'GitHub 返回格式缺少 content 字段' };
    }
    const text = base64ToUtf8(data.content.replace(/[\r\n]/g, ''));
    const parsed = JSON.parse(text);
    return {
      ok: true,
      config: parsed,
      sha: data.sha || null,
      htmlUrl: data.html_url || null,
    };
  } catch (err) {
    return { ok: false, error: `从 GitHub 恢复失败：${sanitizeErrorMessage(err)}` };
  }
}

export function validateDonatePayload(raw, { requireVersion = false } = {}) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    return { ok: false, error: '配置根节点必须是 JSON 对象' };
  }

  const schemaVersion = raw.schemaVersion === undefined ? 1 : raw.schemaVersion;
  if (schemaVersion !== 1) {
    return { ok: false, error: 'schemaVersion 必须为 1' };
  }

  let version = 1;
  if (requireVersion) {
    if (!Number.isInteger(raw.version) || raw.version < 1) {
      return { ok: false, error: 'version 必须是大于 0 的整数' };
    }
    version = raw.version;
  } else if (raw.version !== undefined) {
    if (!Number.isInteger(raw.version) || raw.version < 1) {
      return { ok: false, error: 'version 必须是大于 0 的整数' };
    }
    version = raw.version;
  }

  if (typeof raw.enabled !== 'boolean') {
    return { ok: false, error: 'enabled 必须是布尔值 (true/false)' };
  }

  if (typeof raw.authorMessage !== 'string') {
    return { ok: false, error: 'authorMessage 必须是字符串' };
  }
  const authorMessage = raw.authorMessage.trim();
  if (hasDisallowedControlChars(authorMessage, true)) {
    return { ok: false, error: 'authorMessage 包含非法控制字符' };
  }
  if (/<\/?script/i.test(authorMessage)) {
    return { ok: false, error: 'authorMessage 不允许包含脚本标签' };
  }
  if (authorMessage.length > 500) {
    return { ok: false, error: 'authorMessage 长度不能超过 500 字' };
  }
  if (raw.enabled && authorMessage.length === 0) {
    return { ok: false, error: '启用捐赠功能时，authorMessage 不能为空' };
  }

  const wechat = validateChannel(raw.wechat, 'wechat', validateWechatUrl);
  if (!wechat.ok) return wechat;

  const alipay = validateChannel(raw.alipay, 'alipay', validateAlipayUrl);
  if (!alipay.ok) return alipay;

  if (raw.enabled && !wechat.channel.enabled && !alipay.channel.enabled) {
    return { ok: false, error: '全局启用状态下，微信与支付宝至少需启用一个收款渠道' };
  }

  const updatedAt = typeof raw.updatedAt === 'string' && raw.updatedAt.trim()
    ? raw.updatedAt.trim()
    : new Date().toISOString();

  return {
    ok: true,
    config: {
      schemaVersion: 1,
      version,
      updatedAt,
      enabled: raw.enabled,
      authorMessage,
      wechat: wechat.channel,
      alipay: alipay.channel,
    },
  };
}

function validateChannel(raw, name, urlValidator) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    return { ok: false, error: `${name} 必须是对象 { enabled, url }` };
  }
  if (typeof raw.enabled !== 'boolean') {
    return { ok: false, error: `${name}.enabled 必须是布尔值` };
  }
  if (typeof raw.url !== 'string') {
    return { ok: false, error: `${name}.url 必须是字符串` };
  }
  const url = raw.url.trim();
  if (url.length > 256) {
    return { ok: false, error: `${name}.url 长度不能超过 256 字符` };
  }
  if (hasDisallowedControlChars(url, false) || /\s/.test(url)) {
    return { ok: false, error: `${name}.url 不能包含空白或控制字符` };
  }
  if (raw.enabled && !url) {
    return { ok: false, error: `启用 ${name} 时，${name}.url 不能为空` };
  }
  if (url) {
    const err = urlValidator(url);
    if (err) return { ok: false, error: err };
  }
  return { ok: true, channel: { enabled: raw.enabled, url } };
}

function validateWechatUrl(url) {
  if (!/^wxp:\/\/[A-Za-z0-9._~:/?#[\]@!$&'()*+,;=%-]+$/.test(url) &&
      !/^weixin:\/\/wxpay\/[A-Za-z0-9._~:/?#[\]@!$&'()*+,;=%-]+$/.test(url)) {
    return '微信收款码链接必须以 wxp:// 或 weixin://wxpay/ 开头，且仅含合法 URL 字符';
  }
  if (url.length < 12) {
    return '微信收款码链接过短，请检查是否完整';
  }
  return null;
}

function validateAlipayUrl(url) {
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    return '支付宝收款链接不是合法 URL';
  }
  if (parsed.protocol !== 'https:' || parsed.hostname.toLowerCase() !== 'qr.alipay.com') {
    return '支付宝收款链接仅允许 https://qr.alipay.com/... 域名';
  }
  if (parsed.username || parsed.password) {
    return '支付宝收款链接不允许包含凭据字段';
  }
  if (!parsed.pathname || parsed.pathname === '/') {
    return '支付宝收款链接缺少收款码路径参数';
  }
  return null;
}

function hasDisallowedControlChars(str, allowNewlines) {
  for (let i = 0; i < str.length; i++) {
    const code = str.charCodeAt(i);
    if (code === 127) return true;
    if (code < 32) {
      if (allowNewlines && (code === 10 || code === 13)) continue;
      return true;
    }
  }
  return false;
}

export function sanitizeNote(note) {
  if (typeof note !== 'string') return '';
  return note.replace(/[\x00-\x1F\x7F]/g, '').trim().slice(0, 80);
}

// Route handlers for authenticated portal endpoints
export async function handleDonateStateGet(env) {
  const state = await loadDonateState(env);
  return adminJson({ ok: true, state });
}

export async function handleDonateValidate(request) {
  const body = await readJsonBody(request, 32 * 1024);
  if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);
  const check = validateDonatePayload(body.data.config);
  if (!check.ok) return adminJson({ ok: false, error: check.error }, 422);
  return adminJson({ ok: true, config: check.config });
}

export async function handleDonateUpdate(request, env) {
  const body = await readJsonBody(request, 32 * 1024);
  if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);
  const check = validateDonatePayload(body.data.config);
  if (!check.ok) return adminJson({ ok: false, error: check.error }, 422);
  const note = sanitizeNote(body.data.note);
  const state = await publishNewConfig(env, check.config, note);
  return adminJson({ ok: true, state });
}

export async function handleDonateRetry(request, env) {
  const body = await readJsonBody(request, 4096);
  if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);
  const target = body.data.target;
  if (target !== 'cloudflare' && target !== 'github') {
    return adminJson({ ok: false, error: '无效的重试目标' }, 400);
  }
  const result = await retrySyncTarget(env, target);
  return adminJson({ ok: result.ok, error: result.error, state: result.state }, result.ok ? 200 : (result.status || 502));
}

export async function handleDonateSyncFromGithub(env) {
  const result = await recoverFromGithub(env);
  return adminJson({ ok: result.ok, error: result.error, state: result.state }, result.ok ? 200 : (result.status || 502));
}

export async function handleDonateRollback(request, env) {
  const body = await readJsonBody(request, 4096);
  if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);
  const targetVersion = Number(body.data.targetVersion);
  if (!Number.isInteger(targetVersion) || targetVersion < 1) {
    return adminJson({ ok: false, error: 'targetVersion 无效' }, 400);
  }
  const result = await rollbackToVersion(env, targetVersion);
  return adminJson({ ok: result.ok, error: result.error, state: result.state }, result.ok ? 200 : (result.status || 400));
}
