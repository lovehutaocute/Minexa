import assert from 'node:assert/strict';
import vm from 'node:vm';
import worker from './worker.js';
import { validateDonatePayload } from './lib/donate.js';

const ADMIN_PASSWORD = 'test-unified-password-strong';
const SESSION_SECRET = 'test-session-secret-0123456789abcdef';
const REPORT_KEY = '9e031481aa4f3e073b6eccd25b9de29d';
const GITHUB_TOKEN = 'ghp_test_secret_token_never_leak_123456';

function makeFakeKV() {
  const store = new Map();
  return {
    store,
    async get(key) {
      return store.has(key) ? store.get(key) : null;
    },
    async put(key, val) {
      store.set(key, String(val));
    },
    async delete(key) {
      store.delete(key);
    },
  };
}

function makeFakeUsageDB() {
  const devices = new Map();
  let total = 2361;
  return {
    devices,
    getTotal: () => total,
    prepare(sql) {
      let args = [];
      const stmt = {
        bind(...b) { args = b; return stmt; },
        async first() {
          if (sql.includes('SELECT hash FROM devices')) {
            return devices.has(args[0]) ? { hash: args[0] } : null;
          }
          if (sql.includes("SELECT value FROM counters WHERE key = 'total'")) {
            return { value: total };
          }
          if (sql.includes('SELECT COUNT(*) AS c FROM devices WHERE created_at >=')) {
            const cutoff = args[0];
            let c = 0;
            for (const ts of devices.values()) if (ts >= cutoff) c++;
            return { c };
          }
          if (sql.includes('SELECT COUNT(*) AS c FROM devices')) {
            return { c: devices.size };
          }
          return null;
        },
        async run() {
          if (sql.includes('INSERT OR IGNORE INTO devices')) {
            const [hash, ts] = args;
            if (devices.has(hash)) return { meta: { changes: 0 } };
            devices.set(hash, ts);
            return { meta: { changes: 1 } };
          }
          if (sql.includes('UPDATE SET value = value + 1')) {
            total += 1;
            return { meta: { changes: 1 } };
          }
          if (sql.includes('DELETE FROM devices')) {
            devices.clear();
            return { meta: { changes: 1 } };
          }
          if (sql.includes("INSERT OR REPLACE INTO counters (key, value) VALUES ('total', 0)")) {
            total = 0;
            return { meta: { changes: 1 } };
          }
          return { meta: { changes: 0 } };
        },
      };
      return stmt;
    },
  };
}

function makeFakeCrashDB() {
  const rows = [];
  let seq = 1;
  function matchWhere(r, sql, args) {
    let idx = 0;
    if (sql.includes('stack LIKE ?')) {
      const q = args[idx].replace(/%/g, '').toLowerCase();
      idx += 4;
      const hay = `${r.stack}\n${r.model}\n${r.version}\n${r.thread}`.toLowerCase();
      if (!hay.includes(q)) return false;
    }
    if (sql.includes('version = ?')) {
      if (r.version !== args[idx++]) return false;
    }
    if (sql.includes('model = ?')) {
      if (r.model !== args[idx++]) return false;
    }
    if (sql.includes('android = ?')) {
      if (r.android !== args[idx++]) return false;
    }
    return true;
  }

  return {
    rows,
    prepare(sql) {
      let args = [];
      const stmt = {
        bind(...b) { args = b; return stmt; },
        async first() {
          if (sql.includes('SELECT id FROM crashes WHERE fingerprint = ?')) {
            const [fp, cutoff] = args;
            const hit = rows.find((r) => r.fingerprint === fp && r.created_at >= cutoff);
            return hit ? { id: hit.id } : null;
          }
          if (sql.includes('SELECT COUNT(*) AS rowsCount')) {
            const sum = rows.reduce((s, r) => s + r.occurrences, 0);
            const latest = rows.reduce((m, r) => Math.max(m, r.created_at), 0) || null;
            return { rowsCount: rows.length, totalOccurrences: sum, latestAt: latest };
          }
          if (sql.includes('SELECT COUNT(*) AS recent24h')) {
            const [t1, t2] = args;
            const cnt = rows.filter((r) => r.created_at >= t1 || r.last_at >= t2).length;
            return { recent24h: cnt };
          }
          if (sql.includes('SELECT COUNT(*) AS cnt FROM crashes')) {
            return { cnt: rows.filter((r) => matchWhere(r, sql, args)).length };
          }
          return null;
        },
        async all() {
          if (sql.includes('SELECT DISTINCT version')) {
            return { results: [...new Set(rows.map((r) => r.version).filter(Boolean))].map((v) => ({ version: v })) };
          }
          if (sql.includes('SELECT DISTINCT model')) {
            return { results: [...new Set(rows.map((r) => r.model).filter(Boolean))].map((v) => ({ model: v })) };
          }
          if (sql.includes('SELECT DISTINCT android')) {
            return { results: [...new Set(rows.map((r) => r.android).filter(Boolean))].map((v) => ({ android: v })) };
          }
          if (sql.includes('FROM crashes')) {
            const filtered = rows.filter((r) => matchWhere(r, sql, args));
            const pageSize = args[args.length - 2];
            const offset = args[args.length - 1];
            return { results: filtered.slice(offset, offset + pageSize) };
          }
          return { results: [] };
        },
        async run() {
          if (sql.includes('UPDATE crashes SET occurrences = occurrences + 1')) {
            const [lastAt, id] = args;
            const hit = rows.find((r) => r.id === id);
            if (hit) { hit.occurrences += 1; hit.last_at = lastAt; }
            return { meta: { changes: hit ? 1 : 0 } };
          }
          if (sql.includes('INSERT INTO crashes')) {
            const [fingerprint, version, versionCode, model, android, abi, thread, stack, occurred_at, created_at, last_at] = args;
            const id = seq++;
            rows.unshift({
              id, fingerprint, version, versionCode, model, android, abi, thread, stack,
              occurred_at, created_at, occurrences: 1, last_at,
            });
            return { meta: { changes: 1, last_row_id: id } };
          }
          return { meta: { changes: 0 } };
        },
      };
      return stmt;
    },
  };
}

function makeEnv(kv, usageDb, crashDb) {
  return {
    DONATE_KV: kv,
    USAGE_DB: usageDb,
    CRASH_DB: crashDb,
    ADMIN_PASSWORD,
    SESSION_SECRET,
    REPORT_KEY,
    GITHUB_TOKEN,
    PORTAL_ORIGIN: 'https://admin.xn--fjqu03a.top',
    GITHUB_OWNER: 'lovehutaocute',
    GITHUB_REPO: 'Mineoxa',
    GITHUB_BRANCH: 'master',
    GITHUB_PATH: 'docs/donate-config.json',
  };
}

async function req(env, host, path, opts = {}) {
  const url = `https://${host}${path}`;
  const headers = new Headers(opts.headers || {});
  if (opts.origin !== undefined) {
    if (opts.origin !== null) headers.set('Origin', opts.origin);
  } else if (opts.method === 'POST' && host === 'admin.xn--fjqu03a.top') {
    headers.set('Origin', 'https://admin.xn--fjqu03a.top');
  }
  if (!headers.has('CF-Connecting-IP')) {
    headers.set('CF-Connecting-IP', opts.ip || '1.2.3.4');
  }
  const request = new Request(url, {
    method: opts.method || 'GET',
    headers,
    body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined,
  });
  return worker.fetch(request, env);
}

function extractCookie(res) {
  const setCookie = res.headers.get('Set-Cookie') || '';
  const m = setCookie.match(/minexa_admin_session=([^;]+)/);
  return m ? m[1] : null;
}

function extractCsrfFromHtml(html) {
  const m = html.match(/const CSRF = "([^"]+)";/);
  return m ? m[1] : null;
}

async function runTests() {
  const kv = makeFakeKV();
  const usageDb = makeFakeUsageDB();
  const crashDb = makeFakeCrashDB();
  const env = makeEnv(kv, usageDb, crashDb);

  const ghState = { sha: 'sha111', contentB64: null, failPut: false };
  const origFetch = globalThis.fetch;
  globalThis.fetch = async (url, init = {}) => {
    const u = String(url);
    assert.ok(u.startsWith('https://api.github.com/repos/lovehutaocute/Mineoxa/contents/docs/donate-config.json'));
    const auth = init.headers?.Authorization || init.headers?.authorization;
    assert.equal(auth, `Bearer ${GITHUB_TOKEN}`);
    if (!init.method || init.method === 'GET') {
      if (!ghState.contentB64) {
        return new Response(JSON.stringify({ message: 'Not Found' }), { status: 404 });
      }
      return new Response(JSON.stringify({
        sha: ghState.sha,
        content: ghState.contentB64,
        html_url: 'https://github.com/lovehutaocute/Mineoxa/blob/master/docs/donate-config.json',
      }), { status: 200 });
    }
    if (init.method === 'PUT') {
      if (ghState.failPut) {
        ghState.failPut = false;
        return new Response(JSON.stringify({ message: 'gh 502' }), { status: 502 });
      }
      const b = JSON.parse(init.body);
      ghState.contentB64 = b.content;
      ghState.sha = `sha-${Math.random().toString(16).slice(2, 8)}`;
      return new Response(JSON.stringify({
        commit: { sha: ghState.sha },
        content: { sha: ghState.sha, html_url: 'https://github.com/lovehutaocute/Mineoxa/blob/master/docs/donate-config.json' },
      }), { status: 200 });
    }
    throw new Error('Unexpected fetch ' + init.method);
  };

  try {
    // 1. Health checks across all hosts
    for (const h of ['admin.xn--fjqu03a.top', 'mcc.xn--fjqu03a.top', 'crash.xn--fjqu03a.top', 'donate.xn--fjqu03a.top']) {
      const r = await req(env, h, '/health');
      assert.equal(r.status, 200);
      const j = await r.json();
      assert.equal(j.ok, true);
      assert.equal(j.host, h);
    }

    // 2. Old admin browser pages redirect to unified portal; /stats requires auth (401 JSON without Accept: text/html)
    const rStatsNoAuth = await req(env, 'mcc.xn--fjqu03a.top', '/stats');
    assert.equal(rStatsNoAuth.status, 401);

    const rStatsBrowser = await req(env, 'mcc.xn--fjqu03a.top', '/stats', { headers: { Accept: 'text/html' } });
    assert.equal(rStatsBrowser.status, 302);
    assert.equal(rStatsBrowser.headers.get('Location'), 'https://admin.xn--fjqu03a.top/#usage');

    const rCrashBrowser = await req(env, 'crash.xn--fjqu03a.top', '/list', { headers: { Accept: 'text/html' } });
    assert.equal(rCrashBrowser.status, 302);
    assert.equal(rCrashBrowser.headers.get('Location'), 'https://admin.xn--fjqu03a.top/#crash');

    const rDonateBrowser = await req(env, 'donate.xn--fjqu03a.top', '/admin', { headers: { Accept: 'text/html' } });
    assert.equal(rDonateBrowser.status, 302);
    assert.equal(rDonateBrowser.headers.get('Location'), 'https://admin.xn--fjqu03a.top/#donate');

    // 3. Usage POST /pulse works & deduplicates same deviceId
    const devHash = 'a'.repeat(64);
    const p1 = await req(env, 'mcc.xn--fjqu03a.top', '/pulse', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: { deviceId: devHash },
    });
    assert.equal(p1.status, 200);
    const jp1 = await p1.json();
    assert.equal(jp1.ok, true);
    assert.equal(jp1.newUser, true);
    assert.equal(jp1.total, 2362);

    const p2 = await req(env, 'mcc.xn--fjqu03a.top', '/pulse', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: { deviceId: devHash },
    });
    const jp2 = await p2.json();
    assert.equal(jp2.newUser, false);
    assert.equal(jp2.total, 2362);

    // 4. Crash POST /report requires X-Key and deduplicates identical stack within 24h
    const cBadKey = await req(env, 'crash.xn--fjqu03a.top', '/report', {
      method: 'POST',
      headers: { 'X-Key': 'wrong', 'Content-Type': 'application/json' },
      body: { stack: 'NullPointerException at Main.kt:12' },
    });
    assert.equal(cBadKey.status, 403);

    const stackText = 'java.lang.NullPointerException: boom\n  at com.mineserve.Foo.bar(Foo.kt:42)';
    const cOk1 = await req(env, 'crash.xn--fjqu03a.top', '/report', {
      method: 'POST',
      headers: { 'X-Key': REPORT_KEY, 'Content-Type': 'application/json' },
      body: { version: '1.3.2', versionCode: 132, model: 'Pixel 8', android: '14', abi: 'arm64-v8a', thread: 'main', stack: stackText },
    });
    assert.equal(cOk1.status, 200);
    assert.equal((await cOk1.json()).deduped, false);

    const cOk2 = await req(env, 'crash.xn--fjqu03a.top', '/report', {
      method: 'POST',
      headers: { 'X-Key': REPORT_KEY, 'Content-Type': 'application/json' },
      body: { version: '1.3.2', versionCode: 132, model: 'Pixel 8', android: '14', abi: 'arm64-v8a', thread: 'main', stack: stackText },
    });
    assert.equal(cOk2.status, 200);
    assert.equal((await cOk2.json()).deduped, true);
    assert.equal(crashDb.rows[0].occurrences, 2);

    // 5. Donate public /config before init returns 404; unauthenticated portal API returns 401
    assert.equal((await req(env, 'donate.xn--fjqu03a.top', '/config')).status, 404);
    assert.equal((await req(env, 'admin.xn--fjqu03a.top', '/api/overview')).status, 401);

    // 6. Login security: fail-closed when secret missing, rate-limit, wrong password, then login ok
    const noSecretEnv = { ...env, ADMIN_PASSWORD: '' };
    const rNoSec = await req(noSecretEnv, 'admin.xn--fjqu03a.top', '/api/login', {
      method: 'POST',
      body: { password: 'any' },
    });
    assert.equal(rNoSec.status, 503);

    for (let i = 0; i < 10; i++) {
      const rBad = await req(env, 'admin.xn--fjqu03a.top', '/api/login', {
        method: 'POST',
        ip: '9.9.9.9',
        body: { password: 'wrong' },
      });
      assert.equal(rBad.status, 401);
    }
    const rBlocked = await req(env, 'admin.xn--fjqu03a.top', '/api/login', {
      method: 'POST',
      ip: '9.9.9.9',
      body: { password: ADMIN_PASSWORD },
    });
    assert.equal(rBlocked.status, 429);

    const rLogin = await req(env, 'admin.xn--fjqu03a.top', '/api/login', {
      method: 'POST',
      ip: '5.5.5.5',
      body: { password: ADMIN_PASSWORD },
    });
    assert.equal(rLogin.status, 200);
    const cookie = extractCookie(rLogin);
    assert.ok(cookie);

    // 7. Authenticated portal loads dashboard with CSRF & website links & no inline handlers
    const rDash = await req(env, 'admin.xn--fjqu03a.top', '/', {
      headers: { Cookie: `minexa_admin_session=${cookie}` },
    });
    assert.equal(rDash.status, 200);
    const html = await rDash.text();
    assert.ok(html.includes('https://minexa.xn--fjqu03a.top'));
    assert.ok(html.includes('https://manual.xn--fjqu03a.top'));
    assert.ok(html.includes('https://minexa-blog.pages.dev'));
    assert.equal(/onclick=/i.test(html), false);
    assert.equal(/\sstyle="/i.test(html), false);
    assert.equal(/\.style\./.test(html), false);
    const csrf = extractCsrfFromHtml(html);
    assert.ok(csrf && csrf.length >= 32);

    // 7b. Verify every <script> block in login & dashboard HTML parses cleanly as valid JS
    const loginHtml = await (await req(env, 'admin.xn--fjqu03a.top', '/')).text();
    for (const [label, doc] of [['login', loginHtml], ['dashboard', html]]) {
      const m = doc.match(/<script[^>]*>([\s\S]*?)<\/script>/);
      assert.ok(m, `expected <script> in ${label} HTML`);
      new vm.Script(m[1], { filename: `${label}-inline.js` });
    }

    // 8. Overview + crash list + donate update + public config check
    const rOver = await req(env, 'admin.xn--fjqu03a.top', '/api/overview', {
      headers: { Cookie: `minexa_admin_session=${cookie}` },
    });
    const jOver = await rOver.json();
    assert.equal(jOver.ok, true);
    assert.equal(jOver.usage.total, 2362);
    assert.equal(jOver.crash.totalOccurrences, 2);

    const rCrashApi = await req(env, 'admin.xn--fjqu03a.top', '/api/crash/list?q=NullPointer', {
      headers: { Cookie: `minexa_admin_session=${cookie}` },
    });
    const jCrash = await rCrashApi.json();
    assert.equal(jCrash.total, 1);
    assert.equal(jCrash.rows[0].occurrences, 2);

    // CSRF required for POST actions
    const rNoCsrf = await req(env, 'admin.xn--fjqu03a.top', '/api/donate/update', {
      method: 'POST',
      headers: { Cookie: `minexa_admin_session=${cookie}` },
      body: { config: {} },
    });
    assert.equal(rNoCsrf.status, 403);

    const validDonate = {
      schemaVersion: 1,
      enabled: true,
      authorMessage: '感谢支持 Mineoxa！',
      wechat: { enabled: true, url: 'wxp://f2f0123456789abcdef' },
      alipay: { enabled: true, url: 'https://qr.alipay.com/fkx19816test' },
    };
    const rUpd = await req(env, 'admin.xn--fjqu03a.top', '/api/donate/update', {
      method: 'POST',
      headers: { Cookie: `minexa_admin_session=${cookie}`, 'X-CSRF-Token': csrf },
      body: { config: validDonate, note: 'unified test' },
    });
    assert.equal(rUpd.status, 200);
    const jUpd = await rUpd.json();
    assert.equal(jUpd.state.current.version, 1);
    assert.equal(jUpd.state.sync.cloudflare.status, 'synced');
    assert.equal(jUpd.state.sync.github.status, 'synced');

    // Public donate config on donate.xn--fjqu03a.top now returns v1
    const rPub = await req(env, 'donate.xn--fjqu03a.top', '/donate-config.json');
    assert.equal(rPub.status, 200);
    const jPub = await rPub.json();
    assert.equal(jPub.version, 1);
    assert.equal(jPub.authorMessage, '感谢支持 Mineoxa！');

    // Schema validator rejects javascript: / evil URLs
    const badCheck = validateDonatePayload({
      schemaVersion: 1,
      enabled: true,
      authorMessage: 'hi',
      wechat: { enabled: true, url: 'javascript:alert(1)' },
      alipay: { enabled: false, url: '' },
    });
    assert.equal(badCheck.ok, false);

    // 9. Usage reset requires RESET confirm word
    const rResetBad = await req(env, 'admin.xn--fjqu03a.top', '/api/usage/reset', {
      method: 'POST',
      headers: { Cookie: `minexa_admin_session=${cookie}`, 'X-CSRF-Token': csrf },
      body: { confirm: 'NOPE' },
    });
    assert.equal(rResetBad.status, 400);

    const rResetOk = await req(env, 'admin.xn--fjqu03a.top', '/api/usage/reset', {
      method: 'POST',
      headers: { Cookie: `minexa_admin_session=${cookie}`, 'X-CSRF-Token': csrf },
      body: { confirm: 'RESET' },
    });
    assert.equal(rResetOk.status, 200);
    assert.equal((await rResetOk.json()).stats.total, 0);

    console.log('ALL MINEXA UNIFIED WORKER TESTS PASSED (9/9)');
  } finally {
    globalThis.fetch = origFetch;
  }
}

runTests().catch((err) => {
  console.error(err);
  process.exit(1);
});
