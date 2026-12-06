import assert from 'node:assert/strict';
import worker, { validateDonatePayload } from './worker.js';

const ADMIN_PASSWORD = 'test-admin-password-strong';
const SESSION_SECRET = 'test-session-secret-0123456789abcdef';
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

function makeEnv(kv) {
  return {
    DONATE_KV: kv,
    ADMIN_PASSWORD,
    SESSION_SECRET,
    GITHUB_TOKEN,
    GITHUB_OWNER: 'lovehutaocute',
    GITHUB_REPO: 'Minexa',
    GITHUB_BRANCH: 'master',
    GITHUB_PATH: 'docs/donate-config.json',
  };
}

async function req(env, path, opts = {}) {
  const url = `https://donate.xn--fjqu03a.top${path}`;
  const headers = new Headers(opts.headers || {});
  if (opts.origin !== undefined) {
    if (opts.origin !== null) headers.set('Origin', opts.origin);
  } else if (opts.method === 'POST') {
    headers.set('Origin', 'https://donate.xn--fjqu03a.top');
  }
  if (!headers.has('CF-Connecting-IP')) {
    headers.set('CF-Connecting-IP', opts.ip || '1.2.3.4');
  }
  const request = new Request(url, {
    method: opts.method || 'GET',
    headers,
    body: opts.body ? JSON.stringify(opts.body) : undefined,
  });
  return worker.fetch(request, env);
}

function extractCookie(res) {
  const setCookie = res.headers.get('Set-Cookie') || '';
  const m = setCookie.match(/minexa_donate_session=([^;]+)/);
  return m ? m[1] : null;
}

function extractCsrfFromHtml(html) {
  const m = html.match(/const CSRF = "([^"]+)";/);
  return m ? m[1] : null;
}

async function runTests() {
  const kv = makeFakeKV();
  const env = makeEnv(kv);

  let ghState = {
    failNextPut: false,
    sha: 'initialsha111',
    contentB64: null,
  };

  const origFetch = globalThis.fetch;
  globalThis.fetch = async (url, init = {}) => {
    const u = String(url);
    assert.ok(u.startsWith('https://api.github.com/repos/lovehutaocute/Minexa/contents/docs/donate-config.json'));
    const auth = init.headers?.Authorization || init.headers?.authorization;
    assert.equal(auth, `Bearer ${GITHUB_TOKEN}`);

    if (!init.method || init.method === 'GET') {
      if (!ghState.contentB64) {
        return new Response(JSON.stringify({ message: 'Not Found' }), { status: 404 });
      }
      return new Response(JSON.stringify({
        sha: ghState.sha,
        content: ghState.contentB64,
        html_url: 'https://github.com/lovehutaocute/Minexa/blob/master/docs/donate-config.json',
      }), { status: 200 });
    }

    if (init.method === 'PUT') {
      if (ghState.failNextPut) {
        ghState.failNextPut = false;
        return new Response(JSON.stringify({ message: 'Simulated GitHub 502' }), { status: 502 });
      }
      const body = JSON.parse(init.body);
      ghState.contentB64 = body.content;
      ghState.sha = 'sha-' + Math.random().toString(16).slice(2, 10);
      return new Response(JSON.stringify({
        commit: { sha: ghState.sha },
        content: { sha: ghState.sha, html_url: 'https://github.com/lovehutaocute/Minexa/blob/master/docs/donate-config.json' },
      }), { status: 200 });
    }
    throw new Error('Unexpected fetch method ' + init.method);
  };

  try {
    // 1. Health & uninitialized config
    const hRes = await req(env, '/health');
    assert.equal(hRes.status, 200);
    const c404 = await req(env, '/config');
    assert.equal(c404.status, 404);

    // 2. Unauthenticated API blocked
    const unauth = await req(env, '/api/admin/state');
    assert.equal(unauth.status, 401);

    // 3. Login rate limiting on separate IP
    for (let i = 0; i < 8; i++) {
      const bad = await req(env, '/admin/login', { method: 'POST', body: { password: 'wrong' }, ip: '9.9.9.9' });
      assert.equal(bad.status, 401);
    }
    const blocked = await req(env, '/admin/login', { method: 'POST', body: { password: ADMIN_PASSWORD }, ip: '9.9.9.9' });
    assert.equal(blocked.status, 429);

    // 4. Successful login sets Secure HttpOnly SameSite=Strict cookie
    const loginRes = await req(env, '/admin/login', { method: 'POST', body: { password: ADMIN_PASSWORD } });
    assert.equal(loginRes.status, 200);
    const setCookieHeader = loginRes.headers.get('Set-Cookie');
    assert.ok(setCookieHeader.includes('HttpOnly'));
    assert.ok(setCookieHeader.includes('Secure'));
    assert.ok(setCookieHeader.includes('SameSite=Strict'));
    const sessionCookie = extractCookie(loginRes);
    assert.ok(sessionCookie);

    // 5. Load /admin HTML -> check no secrets leaked and extract CSRF
    const adminHtmlRes = await req(env, '/admin', {
      headers: { Cookie: `minexa_donate_session=${sessionCookie}` },
    });
    assert.equal(adminHtmlRes.status, 200);
    const adminHtml = await adminHtmlRes.text();
    assert.ok(!adminHtml.includes(ADMIN_PASSWORD));
    assert.ok(!adminHtml.includes(SESSION_SECRET));
    assert.ok(!adminHtml.includes(GITHUB_TOKEN));
    const csrf = extractCsrfFromHtml(adminHtml);
    assert.ok(csrf);

    // 6. CSRF and cross-origin protections
    const noCsrf = await req(env, '/api/admin/update', {
      method: 'POST',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}` },
      body: { config: {} },
    });
    assert.equal(noCsrf.status, 403);

    const crossOrigin = await req(env, '/api/admin/update', {
      method: 'POST',
      origin: 'https://evil.example',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
      body: { config: {} },
    });
    assert.equal(crossOrigin.status, 403);

    // 7. Reject invalid config payloads (malicious URLs, XSS, empty channels)
    const badPayloads = [
      { schemaVersion: 2, enabled: true, authorMessage: 'hi', wechat: { enabled: true, url: 'wxp://f2f01234567890' }, alipay: { enabled: false, url: '' } },
      { schemaVersion: 1, enabled: true, authorMessage: '<script>alert(1)</script>', wechat: { enabled: true, url: 'wxp://f2f01234567890' }, alipay: { enabled: false, url: '' } },
      { schemaVersion: 1, enabled: true, authorMessage: '支持作者', wechat: { enabled: true, url: 'https://evil.com/pay' }, alipay: { enabled: false, url: '' } },
      { schemaVersion: 1, enabled: true, authorMessage: '支持作者', wechat: { enabled: false, url: '' }, alipay: { enabled: true, url: 'https://evil.com/fkx123' } },
      { schemaVersion: 1, enabled: true, authorMessage: '支持作者', wechat: { enabled: false, url: '' }, alipay: { enabled: false, url: '' } },
    ];
    for (const p of badPayloads) {
      const r = await req(env, '/api/admin/update', {
        method: 'POST',
        headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
        body: { config: p },
      });
      assert.equal(r.status, 400);
    }

    // 8. Valid v1 update -> Cloudflare & GitHub both synced, Chinese UTF-8 intact
    const v1Input = {
      schemaVersion: 1,
      enabled: true,
      authorMessage: '感谢使用 Minexa！欢迎自愿赞赏支持作者。',
      wechat: { enabled: true, url: 'wxp://f2f04KccKUDzUKecjJ9Sq2INvfq8lRiXeZsMOo' },
      alipay: { enabled: true, url: 'https://qr.alipay.com/fkx19816n1hgibs4ckzg3bb' },
    };
    const u1 = await req(env, '/api/admin/update', {
      method: 'POST',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
      body: { config: v1Input, note: '初始化配置' },
    });
    assert.equal(u1.status, 200);
    const u1Data = await u1.json();
    assert.equal(u1Data.state.current.version, 1);
    assert.equal(u1Data.state.sync.cloudflare.status, 'synced');
    assert.equal(u1Data.state.sync.github.status, 'synced');

    // Check public /config & ETag 304
    const pub1 = await req(env, '/config');
    assert.equal(pub1.status, 200);
    const pub1Json = await pub1.json();
    assert.equal(pub1Json.version, 1);
    assert.equal(pub1Json.authorMessage, v1Input.authorMessage);
    const etag1 = pub1.headers.get('ETag');
    const pub304 = await req(env, '/config', { headers: { 'If-None-Match': etag1 } });
    assert.equal(pub304.status, 304);

    // Check GitHub received proper UTF-8 Base64 JSON
    const ghDecoded = JSON.parse(Buffer.from(ghState.contentB64, 'base64').toString('utf8'));
    assert.equal(ghDecoded.version, 1);
    assert.equal(ghDecoded.authorMessage, v1Input.authorMessage);

    // 9. Bad update after valid config MUST preserve v1
    const badAfterValid = await req(env, '/api/admin/update', {
      method: 'POST',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
      body: { config: { ...v1Input, alipay: { enabled: true, url: 'http://qr.alipay.com/insecure' } } },
    });
    assert.equal(badAfterValid.status, 400);
    const pubStill1 = await (await req(env, '/config')).json();
    assert.equal(pubStill1.version, 1);

    // 10. Partial failure (GitHub fails on v2) + standalone retry
    ghState.failNextPut = true;
    const u2 = await req(env, '/api/admin/update', {
      method: 'POST',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
      body: { config: { ...v1Input, authorMessage: '第二版寄语' }, note: '更新文案' },
    });
    assert.equal(u2.status, 200);
    const u2Data = await u2.json();
    assert.equal(u2Data.state.current.version, 2);
    assert.equal(u2Data.state.sync.cloudflare.status, 'synced');
    assert.equal(u2Data.state.sync.github.status, 'failed');

    const retryGh = await req(env, '/api/admin/retry', {
      method: 'POST',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
      body: { target: 'github' },
    });
    assert.equal(retryGh.status, 200);
    const retryData = await retryGh.json();
    assert.equal(retryData.state.sync.github.status, 'synced');
    assert.equal(retryData.state.sync.github.version, 2);

    // 11. Rollback to v1 -> produces monotonic v3 with v1's content
    const rb = await req(env, '/api/admin/rollback', {
      method: 'POST',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
      body: { targetVersion: 1 },
    });
    assert.equal(rb.status, 200);
    const rbData = await rb.json();
    assert.equal(rbData.state.current.version, 3);
    assert.equal(rbData.state.current.authorMessage, v1Input.authorMessage);
    assert.equal(rbData.state.sync.github.status, 'synced');

    // 12. Recover from GitHub when Cloudflare KV is wiped
    await kv.delete('cfg:current');
    const rec = await req(env, '/api/admin/sync-from-github', {
      method: 'POST',
      headers: { Cookie: `minexa_donate_session=${sessionCookie}`, 'X-CSRF-Token': csrf },
    });
    assert.equal(rec.status, 200);
    const pubAfterRec = await (await req(env, '/config')).json();
    assert.equal(pubAfterRec.version, 3);

    // 13. Ensure no secrets ever appeared in KV or state API
    const stText = await (await req(env, '/api/admin/state', {
      headers: { Cookie: `minexa_donate_session=${sessionCookie}` },
    })).text();
    assert.ok(!stText.includes(ADMIN_PASSWORD));
    assert.ok(!stText.includes(SESSION_SECRET));
    assert.ok(!stText.includes(GITHUB_TOKEN));
    for (const v of kv.store.values()) {
      assert.ok(!v.includes(ADMIN_PASSWORD));
      assert.ok(!v.includes(SESSION_SECRET));
      assert.ok(!v.includes(GITHUB_TOKEN));
    }

    // 14. Pure validator check
    assert.equal(validateDonatePayload(null).ok, false);

    console.log('ALL_WORKER_TESTS_PASSED (14 scenarios verified)');
  } finally {
    globalThis.fetch = origFetch;
  }
}

runTests().catch((err) => {
  console.error(err);
  process.exit(1);
});
