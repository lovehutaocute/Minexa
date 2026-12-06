/**
 * Minexa 捐赠配置服务 + 统一管理后台（Cloudflare Worker + KV + GitHub 双源同步）
 *
 * 公开只读接口（供 Minexa Android 客户端调用）：
 *   GET /health              -> 服务健康检查
 *   GET /config              -> 当前生效的捐赠配置 JSON（主源）
 *   GET /donate-config.json  -> 同 /config
 *
 * 受保护的管理后台（HTTPS + 密码登录 + HMAC-SHA256 会话 Cookie + CSRF + IP 限流）：
 *   GET  /admin                     -> 登录页 / 统一管理后台页面
 *   POST /admin/login               -> 验证 ADMIN_PASSWORD 并签发 HttpOnly Cookie
 *   POST /admin/logout              -> 清除会话 Cookie
 *   GET  /api/admin/state           -> 获取当前配置、双平台同步状态、历史版本（不含任何密钥）
 *   POST /api/admin/validate        -> 预校验 JSON 配置格式与链接白名单（不落盘）
 *   POST /api/admin/update          -> 校验通过后写入 Cloudflare KV 并自动同步 GitHub
 *   POST /api/admin/retry           -> 单独重试 cloudflare 或 github 同步
 *   POST /api/admin/sync-from-github-> 故障恢复：从 GitHub 拉取并校验后恢复 Cloudflare KV
 *   POST /api/admin/rollback        -> 回滚至指定历史版本（生成新的递增版本号并同步双平台）
 *
 * 运行时 Secrets（严禁写入代码、前端或公开仓库）：
 *   ADMIN_PASSWORD   管理后台密码
 *   SESSION_SECRET   会话 Cookie HMAC-SHA256 签名密钥
 *   GITHUB_TOKEN     最小权限 GitHub PAT（仅授权目标仓库 Contents: Read & Write）
 */

const SESSION_COOKIE = 'minexa_donate_session';
const SESSION_TTL_SECONDS = 7 * 24 * 3600; // 7 天
const MAX_LOGIN_FAIL_PER_WINDOW = 8;
const LOGIN_WINDOW_SECONDS = 10 * 60; // 10 分钟
const MAX_HISTORY_ITEMS = 30;
const MAX_BODY_BYTES = 32 * 1024;

const KV_KEYS = {
  CURRENT: 'cfg:current',
  HISTORY: 'cfg:history',
  SYNC: 'sync:state',
};

const DEFAULT_GITHUB = {
  owner: 'lovehutaocute',
  repo: 'Minexa',
  branch: 'master',
  path: 'docs/donate-config.json',
};

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;

    try {
      if (request.method === 'OPTIONS') {
        return handleOptions(path);
      }

      // 公开只读接口
      if (path === '/health' && request.method === 'GET') {
        return publicJson({
          ok: true,
          service: 'minexa-donate',
          time: Date.now(),
        });
      }

      if ((path === '/config' || path === '/donate-config.json') && request.method === 'GET') {
        return await handlePublicConfig(request, env);
      }

      // 后台页面与登录接口
      if (path === '/' || path === '/admin') {
        if (request.method !== 'GET') return adminJson({ ok: false, error: 'method not allowed' }, 405);
        return await handleAdminPage(request, url, env);
      }

      if (path === '/admin/login') {
        if (request.method !== 'POST') return adminJson({ ok: false, error: 'method not allowed' }, 405);
        return await handleLogin(request, url, env);
      }

      if (path === '/admin/logout') {
        if (request.method !== 'POST') return adminJson({ ok: false, error: 'method not allowed' }, 405);
        return await handleLogout(request, url, env);
      }

      // 受保护的管理 API
      if (path.startsWith('/api/admin/')) {
        return await handleAdminApi(request, url, env, path);
      }

      return new Response('Not Found', {
        status: 404,
        headers: {
          'Content-Type': 'text/plain; charset=utf-8',
          'X-Content-Type-Options': 'nosniff',
        },
      });
    } catch (err) {
      console.error('worker unhandled error:', err && err.message ? err.message : 'unknown');
      return adminJson({ ok: false, error: 'internal error' }, 500);
    }
  },
};

// ---------------------------------------------------------------------------
// 公开只读接口
// ---------------------------------------------------------------------------

function handleOptions(path) {
  if (path === '/config' || path === '/donate-config.json' || path === '/health') {
    return new Response(null, {
      status: 204,
      headers: {
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Methods': 'GET, OPTIONS',
        'Access-Control-Allow-Headers': 'Content-Type, If-None-Match',
        'Access-Control-Max-Age': '86400',
      },
    });
  }
  return new Response(null, { status: 204 });
}

async function handlePublicConfig(request, env) {
  if (!env.DONATE_KV) {
    return publicJson({ ok: false, error: 'storage not bound' }, 503);
  }
  const raw = await env.DONATE_KV.get(KV_KEYS.CURRENT);
  if (!raw) {
    return publicJson({ ok: false, error: 'config not initialized' }, 404, 'no-store');
  }

  let parsed;
  try {
    parsed = JSON.parse(raw);
  } catch {
    return publicJson({ ok: false, error: 'corrupted config' }, 500, 'no-store');
  }

  const check = validateDonatePayload(parsed, { requireVersion: true });
  if (!check.ok) {
    return publicJson({ ok: false, error: 'stored config invalid' }, 500, 'no-store');
  }

  const etag = `"donate-v${check.config.version}"`;
  const inm = request.headers.get('If-None-Match');
  if (inm && inm === etag) {
    return new Response(null, {
      status: 304,
      headers: {
        'ETag': etag,
        'Cache-Control': 'public, max-age=60',
        'Access-Control-Allow-Origin': '*',
        'X-Content-Type-Options': 'nosniff',
      },
    });
  }

  return new Response(JSON.stringify(check.config, null, 2) + '\n', {
    status: 200,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'ETag': etag,
      'Cache-Control': 'public, max-age=60',
      'Access-Control-Allow-Origin': '*',
      'X-Content-Type-Options': 'nosniff',
    },
  });
}

// ---------------------------------------------------------------------------
// 认证与会话（HMAC-SHA256 Cookie + CSRF + IP 限流）
// ---------------------------------------------------------------------------

async function handleLogin(request, url, env) {
  if (!env.ADMIN_PASSWORD || !env.SESSION_SECRET) {
    return adminJson({ ok: false, error: '管理员密钥未配置（请设置 ADMIN_PASSWORD 与 SESSION_SECRET）' }, 503);
  }
  if (!sameOriginOk(request, url)) {
    return adminJson({ ok: false, error: 'forbidden origin' }, 403);
  }

  const ip = clientIp(request);
  const rlKey = `rl:login:${ip}`;
  if (env.DONATE_KV) {
    const rl = await getRateLimit(env.DONATE_KV, rlKey);
    if (rl.blocked) {
      return adminJson({ ok: false, error: '登录失败次数过多，请 10 分钟后再试' }, 429);
    }
  }

  const body = await readJsonBody(request);
  if (!body.ok) {
    return adminJson({ ok: false, error: body.error }, body.status);
  }
  const password = typeof body.data.password === 'string' ? body.data.password : '';
  if (!password || !timingSafeEqual(password, env.ADMIN_PASSWORD)) {
    if (env.DONATE_KV) {
      await recordLoginFailure(env.DONATE_KV, rlKey);
    }
    return adminJson({ ok: false, error: '管理密码错误' }, 401);
  }

  if (env.DONATE_KV) {
    await env.DONATE_KV.delete(rlKey);
  }

  const csrf = randomHex(16);
  const exp = Math.floor(Date.now() / 1000) + SESSION_TTL_SECONDS;
  const cookieVal = await signSession({ exp, csrf }, env.SESSION_SECRET);
  const secureFlag = url.protocol === 'https:' ? '; Secure' : '';

  return new Response(JSON.stringify({ ok: true }), {
    status: 200,
    headers: {
      ...adminSecurityHeaders(),
      'Content-Type': 'application/json; charset=utf-8',
      'Set-Cookie': `${SESSION_COOKIE}=${cookieVal}; HttpOnly${secureFlag}; SameSite=Strict; Path=/; Max-Age=${SESSION_TTL_SECONDS}`,
    },
  });
}

async function handleLogout(request, url, env) {
  const session = await verifySessionFromRequest(request, env);
  if (session) {
    if (!sameOriginOk(request, url)) {
      return adminJson({ ok: false, error: 'forbidden origin' }, 403);
    }
    const csrfHeader = request.headers.get('X-CSRF-Token') || '';
    if (!timingSafeEqual(csrfHeader, session.csrf)) {
      return adminJson({ ok: false, error: 'invalid csrf token' }, 403);
    }
  }
  const secureFlag = url.protocol === 'https:' ? '; Secure' : '';
  return new Response(JSON.stringify({ ok: true }), {
    status: 200,
    headers: {
      ...adminSecurityHeaders(),
      'Content-Type': 'application/json; charset=utf-8',
      'Set-Cookie': `${SESSION_COOKIE}=; HttpOnly${secureFlag}; SameSite=Strict; Path=/; Max-Age=0`,
    },
  });
}

async function verifySessionFromRequest(request, env) {
  if (!env.SESSION_SECRET) return null;
  const cookies = parseCookies(request.headers.get('Cookie') || '');
  const token = cookies[SESSION_COOKIE];
  if (!token) return null;
  const parts = token.split('.');
  if (parts.length !== 2) return null;
  const [payloadB64, sigB64] = parts;
  const expectedSig = await hmacSha256B64Url(payloadB64, env.SESSION_SECRET);
  if (!timingSafeEqual(sigB64, expectedSig)) return null;
  try {
    const jsonStr = base64UrlToUtf8(payloadB64);
    const payload = JSON.parse(jsonStr);
    if (!payload || typeof payload.exp !== 'number' || typeof payload.csrf !== 'string') return null;
    if (payload.exp < Math.floor(Date.now() / 1000)) return null;
    return payload;
  } catch {
    return null;
  }
}

async function signSession(payload, secret) {
  const payloadB64 = utf8ToBase64Url(JSON.stringify(payload));
  const sigB64 = await hmacSha256B64Url(payloadB64, secret);
  return `${payloadB64}.${sigB64}`;
}

// ---------------------------------------------------------------------------
// 管理后台页面
// ---------------------------------------------------------------------------

async function handleAdminPage(request, url, env) {
  const nonce = randomHex(16);
  const session = await verifySessionFromRequest(request, env);
  const html = session ? renderDashboardHtml(nonce, session.csrf) : renderLoginHtml(nonce);
  return new Response(html, {
    status: 200,
    headers: {
      ...adminSecurityHeaders(nonce),
      'Content-Type': 'text/html; charset=utf-8',
    },
  });
}

// ---------------------------------------------------------------------------
// 受保护的管理 API
// ---------------------------------------------------------------------------

async function handleAdminApi(request, url, env, path) {
  if (!env.DONATE_KV) {
    return adminJson({ ok: false, error: 'DONATE_KV 未绑定' }, 503);
  }
  const session = await verifySessionFromRequest(request, env);
  if (!session) {
    return adminJson({ ok: false, error: '未登录或会话已过期' }, 401);
  }

  if (request.method === 'POST') {
    if (!sameOriginOk(request, url)) {
      return adminJson({ ok: false, error: 'forbidden origin' }, 403);
    }
    const csrf = request.headers.get('X-CSRF-Token') || '';
    if (!timingSafeEqual(csrf, session.csrf)) {
      return adminJson({ ok: false, error: 'CSRF 校验失败，请刷新页面后重试' }, 403);
    }
  }

  if (path === '/api/admin/state' && request.method === 'GET') {
    const state = await loadAdminState(env);
    return adminJson({ ok: true, state });
  }

  if (path === '/api/admin/validate' && request.method === 'POST') {
    const body = await readJsonBody(request);
    if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);
    const check = validateDonatePayload(body.data.config, { requireVersion: false });
    if (!check.ok) {
      return adminJson({ ok: false, error: check.error }, 400);
    }
    return adminJson({ ok: true, normalized: check.config });
  }

  if (path === '/api/admin/update' && request.method === 'POST') {
    const body = await readJsonBody(request);
    if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);

    const check = validateDonatePayload(body.data.config, { requireVersion: false });
    if (!check.ok) {
      // 校验失败：直接返回 400，严禁覆盖现有 KV 与 GitHub 配置
      return adminJson({ ok: false, error: check.error }, 400);
    }

    const note = sanitizeNote(body.data.note);
    const state = await publishNewConfig(env, check.config, note || '后台更新配置');
    return adminJson({ ok: true, state });
  }

  if (path === '/api/admin/retry' && request.method === 'POST') {
    const body = await readJsonBody(request);
    if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);
    const target = body.data.target;
    if (target !== 'cloudflare' && target !== 'github') {
      return adminJson({ ok: false, error: 'target 必须为 cloudflare 或 github' }, 400);
    }
    const result = await retrySyncTarget(env, target);
    if (!result.ok) {
      return adminJson({ ok: false, error: result.error, state: result.state }, result.status || 400);
    }
    return adminJson({ ok: true, state: result.state });
  }

  if (path === '/api/admin/sync-from-github' && request.method === 'POST') {
    const result = await recoverFromGithub(env);
    if (!result.ok) {
      return adminJson({ ok: false, error: result.error, state: result.state }, result.status || 400);
    }
    return adminJson({ ok: true, state: result.state });
  }

  if (path === '/api/admin/rollback' && request.method === 'POST') {
    const body = await readJsonBody(request);
    if (!body.ok) return adminJson({ ok: false, error: body.error }, body.status);
    const targetVersion = Number(body.data.targetVersion);
    if (!Number.isInteger(targetVersion) || targetVersion <= 0) {
      return adminJson({ ok: false, error: '无效的目标版本号' }, 400);
    }
    const result = await rollbackToVersion(env, targetVersion);
    if (!result.ok) {
      return adminJson({ ok: false, error: result.error }, result.status || 400);
    }
    return adminJson({ ok: true, state: result.state });
  }

  return adminJson({ ok: false, error: 'not found' }, 404);
}

// ---------------------------------------------------------------------------
// 双平台同步与版本管理核心逻辑
// ---------------------------------------------------------------------------

async function loadAdminState(env) {
  const [curRaw, histRaw, syncRaw] = await Promise.all([
    env.DONATE_KV.get(KV_KEYS.CURRENT),
    env.DONATE_KV.get(KV_KEYS.HISTORY),
    env.DONATE_KV.get(KV_KEYS.SYNC),
  ]);

  const current = safeJsonParse(curRaw, null);
  const history = safeJsonParse(histRaw, []);
  const sync = safeJsonParse(syncRaw, defaultSyncState());

  return {
    current,
    history: Array.isArray(history) ? history : [],
    sync,
    githubTarget: githubMeta(env),
    tokenConfigured: {
      adminPassword: Boolean(env.ADMIN_PASSWORD),
      sessionSecret: Boolean(env.SESSION_SECRET),
      githubToken: Boolean(env.GITHUB_TOKEN),
    },
  };
}

async function publishNewConfig(env, validatedInput, note) {
  const state = await loadAdminState(env);
  const prevVersion = state.current && typeof state.current.version === 'number' ? state.current.version : 0;
  const maxHistVersion = state.history.reduce((m, item) => Math.max(m, Number(item.version) || 0), 0);
  const nextVersion = Math.max(prevVersion, maxHistVersion) + 1;
  const nowIso = new Date().toISOString();

  const nextConfig = {
    schemaVersion: 1,
    version: nextVersion,
    updatedAt: nowIso,
    enabled: validatedInput.enabled,
    authorMessage: validatedInput.authorMessage,
    wechat: validatedInput.wechat,
    alipay: validatedInput.alipay,
  };

  // 1. 先落主源 Cloudflare KV（主源失败则直接抛错，不污染历史）
  const configStr = JSON.stringify(nextConfig, null, 2) + '\n';
  await env.DONATE_KV.put(KV_KEYS.CURRENT, configStr);

  const sync = state.sync || defaultSyncState();
  sync.cloudflare = {
    status: 'synced',
    version: nextVersion,
    updatedAt: nowIso,
    error: null,
  };

  // 2. 自动同步到 GitHub 备用源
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

  // 3. 记录历史版本快照（用于回滚与单独重试）
  const historyEntry = {
    version: nextVersion,
    updatedAt: nowIso,
    note: note || '',
    config: nextConfig,
    githubSha: ghResult.ok ? ghResult.sha : null,
  };
  const nextHistory = [historyEntry, ...state.history.filter((x) => x.version !== nextVersion)].slice(0, MAX_HISTORY_ITEMS);

  await Promise.all([
    env.DONATE_KV.put(KV_KEYS.HISTORY, JSON.stringify(nextHistory)),
    env.DONATE_KV.put(KV_KEYS.SYNC, JSON.stringify(sync)),
  ]);

  return {
    current: nextConfig,
    history: nextHistory,
    sync,
    githubTarget: githubMeta(env),
    tokenConfigured: {
      adminPassword: Boolean(env.ADMIN_PASSWORD),
      sessionSecret: Boolean(env.SESSION_SECRET),
      githubToken: Boolean(env.GITHUB_TOKEN),
    },
  };
}

async function retrySyncTarget(env, target) {
  const state = await loadAdminState(env);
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

  // target === 'github'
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

async function recoverFromGithub(env) {
  const state = await loadAdminState(env);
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
  const nextHistory = [historyEntry, ...state.history.filter((x) => x.version !== check.config.version)].slice(0, MAX_HISTORY_ITEMS);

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

async function rollbackToVersion(env, targetVersion) {
  const state = await loadAdminState(env);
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

// ---------------------------------------------------------------------------
// GitHub Contents API 客户端（只用 env.GITHUB_TOKEN，绝不泄露到响应/日志）
// ---------------------------------------------------------------------------

function githubMeta(env) {
  return {
    owner: env.GITHUB_OWNER || DEFAULT_GITHUB.owner,
    repo: env.GITHUB_REPO || DEFAULT_GITHUB.repo,
    branch: env.GITHUB_BRANCH || DEFAULT_GITHUB.branch,
    path: env.GITHUB_PATH || DEFAULT_GITHUB.path,
  };
}

function githubHeaders(token) {
  return {
    'Authorization': `Bearer ${token}`,
    'Accept': 'application/vnd.github+json',
    'User-Agent': 'Minexa-Donate-Worker/1.0',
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
    // 1. 先查询当前文件 SHA（存在则更新，404 则新建）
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

    // 2. 提交新文件（Base64 UTF-8）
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

// ---------------------------------------------------------------------------
// 严格配置 Schema + URL 白名单校验（防止恶意跳转/注入）
// ---------------------------------------------------------------------------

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

function sanitizeNote(note) {
  if (typeof note !== 'string') return '';
  return note.replace(/[\x00-\x1F\x7F]/g, '').trim().slice(0, 80);
}

// ---------------------------------------------------------------------------
// 工具函数（密码安全比较 / HMAC / Base64 / 限流 / 响应头）
// ---------------------------------------------------------------------------

function defaultSyncState() {
  return {
    cloudflare: { status: 'uninitialized', version: null, updatedAt: null, error: null },
    github: { status: 'uninitialized', version: null, updatedAt: null, sha: null, htmlUrl: null, error: null },
  };
}

async function readJsonBody(request) {
  const len = Number(request.headers.get('Content-Length') || 0);
  if (len > MAX_BODY_BYTES) {
    return { ok: false, status: 413, error: '请求体过大' };
  }
  try {
    const text = await request.text();
    if (text.length > MAX_BODY_BYTES) {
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

function sameOriginOk(request, url) {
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

function clientIp(request) {
  return request.headers.get('CF-Connecting-IP') || 'unknown';
}

async function getRateLimit(kv, key) {
  const raw = await kv.get(key);
  if (!raw) return { blocked: false, count: 0 };
  const data = safeJsonParse(raw, null);
  if (!data || typeof data.count !== 'number') return { blocked: false, count: 0 };
  return { blocked: data.count >= MAX_LOGIN_FAIL_PER_WINDOW, count: data.count };
}

async function recordLoginFailure(kv, key) {
  const cur = await getRateLimit(kv, key);
  const next = { count: cur.count + 1, updatedAt: Date.now() };
  await kv.put(key, JSON.stringify(next), { expirationTtl: LOGIN_WINDOW_SECONDS });
}

function timingSafeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  const maxLen = Math.max(ab.length, bb.length);
  let diff = ab.length ^ bb.length;
  for (let i = 0; i < maxLen; i++) {
    diff |= (ab[i] || 0) ^ (bb[i] || 0);
  }
  return diff === 0;
}

async function hmacSha256B64Url(message, secret) {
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

function randomHex(byteLen) {
  const arr = new Uint8Array(byteLen);
  crypto.getRandomValues(arr);
  return Array.from(arr, (b) => b.toString(16).padStart(2, '0')).join('');
}

function parseCookies(header) {
  const out = {};
  for (const part of header.split(';')) {
    const idx = part.indexOf('=');
    if (idx <= 0) continue;
    const k = part.slice(0, idx).trim();
    const v = part.slice(idx + 1).trim();
    if (k) out[k] = v;
  }
  return out;
}

function utf8ToBase64(str) {
  const bytes = new TextEncoder().encode(str);
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin);
}

function base64ToUtf8(b64) {
  const bin = atob(b64);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return new TextDecoder().decode(bytes);
}

function bytesToBase64Url(bytes) {
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function utf8ToBase64Url(str) {
  return bytesToBase64Url(new TextEncoder().encode(str));
}

function base64UrlToUtf8(b64url) {
  let b64 = b64url.replace(/-/g, '+').replace(/_/g, '/');
  while (b64.length % 4) b64 += '=';
  return base64ToUtf8(b64);
}

function safeJsonParse(raw, fallback) {
  if (!raw || typeof raw !== 'string') return fallback;
  try {
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}

function sanitizeErrorMessage(err) {
  const msg = String(err && err.message ? err.message : err || 'unknown error');
  return msg.replace(/(ghp_|github_pat_|cfat_|Bearer\s+)[A-Za-z0-9_\-.]+/gi, '[REDACTED]').slice(0, 180);
}

function publicJson(obj, status = 200, cacheControl = 'no-store') {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': cacheControl,
      'Access-Control-Allow-Origin': '*',
      'X-Content-Type-Options': 'nosniff',
    },
  });
}

function adminSecurityHeaders(nonce) {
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

function adminJson(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      ...adminSecurityHeaders(),
      'Content-Type': 'application/json; charset=utf-8',
    },
  });
}

function escapeHtml(s) {
  return String(s)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

// ---------------------------------------------------------------------------
// 管理后台 HTML（零秘密泄露；所有写入走 CSRF + HttpOnly Cookie）
// ---------------------------------------------------------------------------

function renderLoginHtml(nonce) {
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>Minexa · 捐赠配置管理登录</title>
<style nonce="${nonce}">
  * { box-sizing: border-box; }
  body {
    margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center;
    background: radial-gradient(900px 500px at 15% 15%, #312e81 0%, transparent 55%), #0f172a;
    color: #e2e8f0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif;
    padding: 20px;
  }
  .card {
    width: 400px; max-width: 100%; background: rgba(255,255,255,.06);
    border: 1px solid rgba(255,255,255,.12); border-radius: 20px; padding: 32px;
    box-shadow: 0 24px 60px rgba(0,0,0,.45);
  }
  .tag { display: inline-block; background: #4f46e5; color: #fff; font-size: 11px; font-weight: 700;
    padding: 4px 10px; border-radius: 999px; letter-spacing: 1px; }
  h1 { margin: 14px 0 6px; font-size: 21px; }
  p { margin: 0 0 20px; color: #94a3b8; font-size: 13px; line-height: 1.5; }
  input {
    width: 100%; padding: 12px 14px; border-radius: 12px; border: 1px solid rgba(255,255,255,.16);
    background: rgba(15,23,42,.75); color: #fff; font-size: 14px; outline: none;
  }
  input:focus { border-color: #818cf8; }
  button {
    margin-top: 14px; width: 100%; padding: 12px; border: 0; border-radius: 12px;
    background: #4f46e5; color: #fff; font-size: 14px; font-weight: 600; cursor: pointer;
  }
  button:disabled { opacity: .6; cursor: wait; }
  .err { margin-top: 12px; font-size: 12.5px; color: #f87171; min-height: 18px; }
</style>
</head>
<body>
  <div class="card">
    <span class="tag">MINEXA DONATE ADMIN</span>
    <h1>统一配置管理后台</h1>
    <p>请输入管理员密码。登录后可统一更新并同步 Cloudflare 主源与 GitHub 备用源。</p>
    <form id="loginForm">
      <input id="pwd" type="password" autocomplete="current-password" placeholder="管理员密码" required>
      <button id="btn" type="submit">登录后台</button>
    </form>
    <div id="err" class="err"></div>
  </div>
  <script nonce="${nonce}">
    const form = document.getElementById('loginForm');
    const pwd = document.getElementById('pwd');
    const btn = document.getElementById('btn');
    const err = document.getElementById('err');
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      err.textContent = '';
      btn.disabled = true;
      try {
        const res = await fetch('/admin/login', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ password: pwd.value })
        });
        const data = await res.json();
        if (res.ok && data.ok) {
          location.reload();
        } else {
          err.textContent = data.error || '登录失败';
        }
      } catch {
        err.textContent = '网络错误，请稍后重试';
      } finally {
        btn.disabled = false;
      }
    });
  </script>
</body>
</html>`;
}

function renderDashboardHtml(nonce, csrfToken) {
  const safeCsrf = escapeHtml(csrfToken);
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>Minexa · 捐赠配置双源管理</title>
<style nonce="${nonce}">
  * { box-sizing: border-box; }
  body {
    margin: 0; background: #0f172a; color: #e2e8f0;
    font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif;
    padding: 24px 16px 48px;
  }
  .wrap { max-width: 960px; margin: 0 auto; display: grid; gap: 16px; }
  .top { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; }
  .title h1 { margin: 4px 0 0; font-size: 22px; }
  .badge { display: inline-block; background: #4f46e5; color: #fff; font-size: 11px; font-weight: 700;
    padding: 3px 10px; border-radius: 999px; letter-spacing: .8px; }
  .card {
    background: rgba(255,255,255,.04); border: 1px solid rgba(255,255,255,.1);
    border-radius: 16px; padding: 20px;
  }
  .card h2 { margin: 0 0 12px; font-size: 16px; color: #fff; }
  .grid2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); gap: 12px; }
  .subcard {
    background: rgba(15,23,42,.65); border: 1px solid rgba(255,255,255,.08);
    border-radius: 12px; padding: 14px;
  }
  .row { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
  .pill { font-size: 11px; font-weight: 700; padding: 3px 9px; border-radius: 999px; }
  .ok { background: rgba(34,197,94,.18); color: #4ade80; }
  .fail { background: rgba(248,113,113,.18); color: #f87171; }
  .warn { background: rgba(250,204,21,.18); color: #fde047; }
  .muted { color: #94a3b8; font-size: 12.5px; line-height: 1.5; }
  label { display: block; font-size: 12.5px; color: #cbd5e1; margin: 12px 0 6px; font-weight: 600; }
  input[type=text], textarea {
    width: 100%; padding: 10px 12px; border-radius: 10px; border: 1px solid rgba(255,255,255,.14);
    background: rgba(15,23,42,.85); color: #f8fafc; font-size: 13.5px; font-family: inherit;
  }
  textarea { min-height: 82px; resize: vertical; }
  .mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; }
  .chk { display: flex; align-items: center; gap: 8px; margin-top: 10px; font-size: 13px; cursor: pointer; }
  .btns { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 14px; }
  button {
    border: 0; border-radius: 10px; padding: 9px 14px; font-size: 13px; font-weight: 600;
    cursor: pointer; background: #4f46e5; color: #fff;
  }
  button.sec { background: rgba(255,255,255,.1); color: #e2e8f0; }
  button.danger { background: rgba(248,113,113,.18); color: #fca5a5; }
  button:disabled { opacity: .55; cursor: wait; }
  .status-banner { padding: 10px 14px; border-radius: 10px; font-size: 13px; display: none; }
  .status-banner.show { display: block; }
  .status-banner.good { background: rgba(34,197,94,.16); color: #86efac; border: 1px solid rgba(34,197,94,.3); }
  .status-banner.bad { background: rgba(248,113,113,.16); color: #fca5a5; border: 1px solid rgba(248,113,113,.3); }
  .hist-item { border-top: 1px solid rgba(255,255,255,.08); padding: 12px 0; }
  .hist-item:first-child { border-top: 0; padding-top: 0; }
  pre { margin: 8px 0 0; padding: 10px; border-radius: 8px; background: rgba(0,0,0,.35); overflow-x: auto; font-size: 11.5px; }
</style>
</head>
<body>
  <div class="wrap">
    <div class="top">
      <div class="title">
        <span class="badge">MINEXA DONATE CONTROL PLANE</span>
        <h1>捐赠配置统一管理后台</h1>
      </div>
      <div class="btns" style="margin-top:0">
        <button class="sec" id="btnRefresh">刷新状态</button>
        <button class="danger" id="btnLogout">退出登录</button>
      </div>
    </div>

    <div id="banner" class="status-banner"></div>

    <div class="card">
      <div class="row" style="margin-bottom:10px">
        <h2 style="margin:0">双平台同步状态</h2>
        <span class="muted" id="curVersionLabel">当前版本：未初始化</span>
      </div>
      <div class="grid2">
        <div class="subcard">
          <div class="row">
            <strong>Cloudflare KV（主源）</strong>
            <span id="cfPill" class="pill warn">加载中</span>
          </div>
          <div class="muted" id="cfMeta" style="margin-top:8px"></div>
          <div class="btns">
            <button class="sec" id="btnRetryCf">单独重试 Cloudflare</button>
            <button class="sec" id="btnRecoverGh">从 GitHub 恢复主源</button>
          </div>
        </div>
        <div class="subcard">
          <div class="row">
            <strong>GitHub 仓库（备用源）</strong>
            <span id="ghPill" class="pill warn">加载中</span>
          </div>
          <div class="muted" id="ghMeta" style="margin-top:8px"></div>
          <div class="btns">
            <button class="sec" id="btnRetryGh">单独重试 GitHub</button>
          </div>
        </div>
      </div>
    </div>

    <div class="card">
      <div class="row">
        <h2 style="margin:0">统一修改配置（单次提交自动双端同步）</h2>
        <button class="sec" id="btnToggleJson">切换 JSON 编辑</button>
      </div>

      <div id="formEditor">
        <label class="chk"><input id="fEnabled" type="checkbox"> 全局开启「捐赠作者」收款功能</label>
        <label for="fMsg">作者寄语（最多 500 字）</label>
        <textarea id="fMsg" placeholder="向用户说明开源初衷与自愿赞赏说明"></textarea>

        <div class="grid2">
          <div class="subcard">
            <label class="chk" style="margin-top:0"><input id="fWxEn" type="checkbox"> 启用微信赞赏码</label>
            <label for="fWxUrl">微信收款链接（wxp://... 或 weixin://wxpay/...）</label>
            <input id="fWxUrl" type="text" class="mono" placeholder="wxp://...">
          </div>
          <div class="subcard">
            <label class="chk" style="margin-top:0"><input id="fAliEn" type="checkbox"> 启用支付宝收款码</label>
            <label for="fAliUrl">支付宝收款链接（https://qr.alipay.com/...）</label>
            <input id="fAliUrl" type="text" class="mono" placeholder="https://qr.alipay.com/...">
          </div>
        </div>

        <label for="fNote">本次变更备注（可选）</label>
        <input id="fNote" type="text" placeholder="例如：更新支付宝收款码">
      </div>

      <div id="jsonEditor" style="display:none">
        <label for="fJson">原始 JSON 配置</label>
        <textarea id="fJson" class="mono" style="min-height:220px"></textarea>
      </div>

      <div class="btns">
        <button class="sec" id="btnValidate">预校验格式</button>
        <button id="btnSave">校验并双平台同步</button>
      </div>
    </div>

    <div class="card">
      <h2>历史版本与回滚（最近 30 条）</h2>
      <div id="historyList" class="muted">加载中...</div>
    </div>
  </div>

  <script nonce="${nonce}">
    const CSRF = "${safeCsrf}";
    let currentState = null;
    let jsonMode = false;

    function showBanner(msg, ok) {
      const el = document.getElementById('banner');
      el.textContent = msg;
      el.className = 'status-banner show ' + (ok ? 'good' : 'bad');
    }

    async function api(path, method = 'GET', body = null) {
      const headers = { 'X-CSRF-Token': CSRF };
      if (body !== null) headers['Content-Type'] = 'application/json';
      const res = await fetch(path, {
        method,
        headers,
        body: body !== null ? JSON.stringify(body) : undefined
      });
      const data = await res.json().catch(() => ({ ok: false, error: '响应解析失败' }));
      if (res.status === 401) {
        location.reload();
        throw new Error('会话已过期');
      }
      return { status: res.status, data };
    }

    function pillFor(el, st) {
      if (st === 'synced') { el.textContent = '已同步'; el.className = 'pill ok'; }
      else if (st === 'failed') { el.textContent = '同步失败'; el.className = 'pill fail'; }
      else { el.textContent = '未初始化'; el.className = 'pill warn'; }
    }

    function readConfigFromEditor() {
      if (jsonMode) {
        return JSON.parse(document.getElementById('fJson').value);
      }
      return {
        schemaVersion: 1,
        enabled: document.getElementById('fEnabled').checked,
        authorMessage: document.getElementById('fMsg').value.trim(),
        wechat: {
          enabled: document.getElementById('fWxEn').checked,
          url: document.getElementById('fWxUrl').value.trim()
        },
        alipay: {
          enabled: document.getElementById('fAliEn').checked,
          url: document.getElementById('fAliUrl').value.trim()
        }
      };
    }

    function fillEditor(cfg) {
      const c = cfg || {
        schemaVersion: 1,
        enabled: true,
        authorMessage: '',
        wechat: { enabled: false, url: '' },
        alipay: { enabled: false, url: '' }
      };
      document.getElementById('fEnabled').checked = Boolean(c.enabled);
      document.getElementById('fMsg').value = c.authorMessage || '';
      document.getElementById('fWxEn').checked = Boolean(c.wechat && c.wechat.enabled);
      document.getElementById('fWxUrl').value = (c.wechat && c.wechat.url) || '';
      document.getElementById('fAliEn').checked = Boolean(c.alipay && c.alipay.enabled);
      document.getElementById('fAliUrl').value = (c.alipay && c.alipay.url) || '';
      document.getElementById('fJson').value = JSON.stringify(c, null, 2);
    }

    function renderState(state, overwriteEditor = false) {
      currentState = state;
      const cur = state.current;
      document.getElementById('curVersionLabel').textContent =
        cur ? ('当前版本：v' + cur.version + ' · 更新于 ' + cur.updatedAt) : '当前版本：未初始化';

      const cf = state.sync.cloudflare || {};
      pillFor(document.getElementById('cfPill'), cf.status);
      document.getElementById('cfMeta').textContent =
        '版本：' + (cf.version ? 'v' + cf.version : '-') + ' ｜ 更新：' + (cf.updatedAt || '-') +
        (cf.error ? (' ｜ 错误：' + cf.error) : '');

      const gh = state.sync.github || {};
      const gt = state.githubTarget || {};
      pillFor(document.getElementById('ghPill'), gh.status);
      document.getElementById('ghMeta').textContent =
        '目标：' + gt.owner + '/' + gt.repo + '@' + gt.branch + ':' + gt.path +
        ' ｜ 版本：' + (gh.version ? 'v' + gh.version : '-') +
        ' ｜ 更新：' + (gh.updatedAt || '-') +
        (gh.sha ? (' ｜ SHA：' + gh.sha.slice(0, 7)) : '') +
        (gh.error ? (' ｜ 错误：' + gh.error) : '');

      if (overwriteEditor) fillEditor(cur);

      const histEl = document.getElementById('historyList');
      histEl.textContent = '';
      if (!state.history || state.history.length === 0) {
        histEl.textContent = '暂无历史版本';
        return;
      }
      state.history.forEach((item) => {
        const div = document.createElement('div');
        div.className = 'hist-item';

        const top = document.createElement('div');
        top.className = 'row';
        const left = document.createElement('div');
        const strong = document.createElement('strong');
        strong.textContent = 'v' + item.version + (item.note ? (' · ' + item.note) : '');
        const sub = document.createElement('div');
        sub.className = 'muted';
        sub.textContent = '时间：' + item.updatedAt + (item.githubSha ? (' ｜ GitHub SHA: ' + item.githubSha.slice(0, 7)) : '');
        left.appendChild(strong);
        left.appendChild(sub);

        const actions = document.createElement('div');
        actions.className = 'btns';
        actions.style.marginTop = '0';

        const btnView = document.createElement('button');
        btnView.className = 'sec';
        btnView.textContent = '查看 JSON';
        const pre = document.createElement('pre');
        pre.className = 'mono';
        pre.style.display = 'none';
        pre.textContent = JSON.stringify(item.config, null, 2);
        btnView.onclick = () => { pre.style.display = pre.style.display === 'none' ? 'block' : 'none'; };

        const btnRb = document.createElement('button');
        btnRb.className = 'sec';
        btnRb.textContent = '回滚到此版本';
        btnRb.onclick = async () => {
          if (!confirm('确认将配置回滚到 v' + item.version + ' 吗？这会生成一个新的递增版本号并同步到 Cloudflare 与 GitHub。')) return;
          btnRb.disabled = true;
          try {
            const { data } = await api('/api/admin/rollback', 'POST', { targetVersion: item.version });
            if (data.ok) {
              renderState(data.state, true);
              showBanner('已回滚并同步双平台：当前版本 v' + data.state.current.version, data.state.sync.github.status === 'synced');
            } else {
              showBanner('回滚失败：' + (data.error || '未知错误'), false);
            }
          } finally {
            btnRb.disabled = false;
          }
        };

        actions.appendChild(btnView);
        actions.appendChild(btnRb);
        top.appendChild(left);
        top.appendChild(actions);
        div.appendChild(top);
        div.appendChild(pre);
        histEl.appendChild(div);
      });
    }

    async function loadState(overwrite = false) {
      const { data } = await api('/api/admin/state');
      if (data.ok) renderState(data.state, overwrite);
      else showBanner(data.error || '读取状态失败', false);
    }

    document.getElementById('btnRefresh').onclick = () => loadState(true);
    document.getElementById('btnLogout').onclick = async () => {
      await api('/admin/logout', 'POST', {});
      location.reload();
    };
    document.getElementById('btnToggleJson').onclick = () => {
      try {
        if (!jsonMode) {
          document.getElementById('fJson').value = JSON.stringify(readConfigFromEditor(), null, 2);
        } else {
          fillEditor(JSON.parse(document.getElementById('fJson').value));
        }
      } catch (e) {
        showBanner('JSON 格式有误：' + e.message, false);
        return;
      }
      jsonMode = !jsonMode;
      document.getElementById('formEditor').style.display = jsonMode ? 'none' : 'block';
      document.getElementById('jsonEditor').style.display = jsonMode ? 'block' : 'none';
    };

    document.getElementById('btnValidate').onclick = async () => {
      let cfg;
      try { cfg = readConfigFromEditor(); } catch (e) { return showBanner('JSON 格式错误：' + e.message, false); }
      const { data } = await api('/api/admin/validate', 'POST', { config: cfg });
      if (data.ok) showBanner('校验通过！配置格式与链接白名单均合法。', true);
      else showBanner('校验未通过：' + data.error, false);
    };

    document.getElementById('btnSave').onclick = async () => {
      let cfg;
      try { cfg = readConfigFromEditor(); } catch (e) { return showBanner('JSON 格式错误：' + e.message, false); }
      const note = document.getElementById('fNote').value.trim();
      const btn = document.getElementById('btnSave');
      btn.disabled = true;
      try {
        const { data } = await api('/api/admin/update', 'POST', { config: cfg, note });
        if (data.ok) {
          renderState(data.state, true);
          document.getElementById('fNote').value = '';
          const ghOk = data.state.sync.github.status === 'synced';
          showBanner(
            ghOk
              ? ('已发布 v' + data.state.current.version + '，Cloudflare 与 GitHub 双源均已同步')
              : ('Cloudflare 主源已更新为 v' + data.state.current.version + '，但 GitHub 同步失败：' + data.state.sync.github.error),
            ghOk
          );
        } else {
          showBanner('更新被拒绝（已保留原配置）：' + (data.error || '校验失败'), false);
        }
      } finally {
        btn.disabled = false;
      }
    };

    async function doRetry(target) {
      const { data } = await api('/api/admin/retry', 'POST', { target });
      if (data.state) renderState(data.state, false);
      if (data.ok) showBanner(target + ' 重试同步成功', true);
      else showBanner(target + ' 重试失败：' + (data.error || '未知错误'), false);
    }
    document.getElementById('btnRetryCf').onclick = () => doRetry('cloudflare');
    document.getElementById('btnRetryGh').onclick = () => doRetry('github');
    document.getElementById('btnRecoverGh').onclick = async () => {
      if (!confirm('确认从 GitHub 备用源拉取配置并覆盖当前 Cloudflare KV 主源？')) return;
      const { data } = await api('/api/admin/sync-from-github', 'POST', {});
      if (data.state) renderState(data.state, true);
      if (data.ok) showBanner('已从 GitHub 成功恢复并校验主源配置', true);
      else showBanner('恢复失败：' + (data.error || '未知错误'), false);
    };

    loadState(true);
  </script>
</body>
</html>`;
}
