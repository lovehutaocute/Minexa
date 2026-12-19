// worker.js 离线自测：用模拟 D1 + 原生 Rate Limiting 跑通所有接口。
// 运行：node test-worker.mjs

import worker from './worker.js';

function makeFakeDB() {
  const devices = new Map();
  const counters = new Map([['total', 0]]);

  return {
    devices,
    counters,
    prepare(sql) {
      let params = [];
      const stmt = {
        bind(...p) {
          params = p;
          return stmt;
        },
        async first() {
          if (/SELECT value FROM counters WHERE key = 'total'/.test(sql)) {
            return { value: counters.get('total') ?? 0 };
          }
          if (/SELECT 1 AS hit FROM devices WHERE hash = \?/.test(sql)) {
            return devices.has(params[0]) ? { hit: 1 } : null;
          }
          if (/INSERT INTO counters .* ON CONFLICT\(key\) DO UPDATE SET value = value \+ 1 RETURNING value/.test(sql)) {
            const next = (counters.get('total') ?? 0) + 1;
            counters.set('total', next);
            return { value: next };
          }
          return null;
        },
        async run() {
          if (/INSERT OR IGNORE INTO devices/.test(sql)) {
            const [hash, createdAt] = params;
            if (devices.has(hash)) {
              return { success: true, meta: { changes: 0 } };
            }
            devices.set(hash, createdAt);
            return { success: true, meta: { changes: 1 } };
          }
          if (/DELETE FROM devices/.test(sql)) {
            const n = devices.size;
            devices.clear();
            return { success: true, meta: { changes: n } };
          }
          if (/ON CONFLICT\(key\) DO UPDATE SET value = 0/.test(sql)) {
            counters.set('total', 0);
            return { success: true, meta: { changes: 1 } };
          }
          return { success: true, meta: { changes: 0 } };
        },
      };
      return stmt;
    },
    async batch(stmts) {
      const out = [];
      for (const s of stmts) {
        out.push(await s.run());
      }
      return out;
    },
  };
}

function makeFakeLimiter(limit) {
  const counts = new Map();
  return {
    async limit({ key }) {
      const cur = (counts.get(key) || 0) + 1;
      counts.set(key, cur);
      return { success: cur <= limit };
    },
  };
}

function makeEnv({ withDB = true, withRL = true, resetCode = 'secret123', pulseToken } = {}) {
  return {
    DB: withDB ? makeFakeDB() : undefined,
    RL_PULSE: withRL ? makeFakeLimiter(20) : undefined,
    RL_NEW: withRL ? makeFakeLimiter(5) : undefined,
    RL_RESET: withRL ? makeFakeLimiter(5) : undefined,
    RESET_CODE: resetCode,
    PULSE_TOKEN: pulseToken,
  };
}

async function call(env, path, opts = {}) {
  const res = await worker.fetch(
    new Request('https://mcc.example.com' + path, {
      method: opts.method || 'GET',
      headers: opts.headers || {},
      body: opts.body,
    }),
    env,
    {}
  );
  const text = await res.text();
  let body;
  try {
    body = JSON.parse(text);
  } catch (e) {
    body = text;
  }
  return { status: res.status, body, headers: res.headers };
}

let pass = 0;
let fail = 0;

function check(name, cond, detail) {
  if (cond) {
    pass++;
    console.log('  PASS ' + name);
  } else {
    fail++;
    console.log('  FAIL ' + name + (detail !== undefined ? ' -> ' + JSON.stringify(detail) : ''));
  }
}

console.log('\n[1] /stats 与 /');
{
  const env = makeEnv();
  const s = await call(env, '/stats');
  check('初始 /stats 为 0', s.status === 200 && s.body.total === 0, s);
  const h = await call(env, '/');
  check('GET / 返回 HTML', h.status === 200 && String(h.body).includes('累计使用人数'), h.status);
}

console.log('\n[2] /pulse 新增与幂等去重');
{
  const env = makeEnv();
  const r1 = await call(env, '/pulse', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ deviceId: 'dev-a' }),
  });
  check('首次设备上报 newUser=true, total=1', r1.status === 200 && r1.body.newUser === true && r1.body.total === 1, r1);

  const r2 = await call(env, '/pulse', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ deviceId: 'dev-a' }),
  });
  check('重复设备上报 newUser=false, total=1', r2.status === 200 && r2.body.newUser === false && r2.body.total === 1, r2);

  const bad = await call(env, '/pulse', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({}),
  });
  check('缺少 deviceId -> 400', bad.status === 400, bad);

  const nonString = await call(env, '/pulse', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ deviceId: { bad: 1 } }),
  });
  check('非字符串 deviceId -> 400', nonString.status === 400, nonString);
}

console.log('\n[3] /pulse 原生限流（RL_NEW 与 RL_PULSE）');
{
  const env = makeEnv();
  let blockedNew = false;
  for (let i = 0; i < 8; i++) {
    const r = await call(env, '/pulse', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'CF-Connecting-IP': '1.2.3.4' },
      body: JSON.stringify({ deviceId: 'new-dev-' + i }),
    });
    if (r.status === 429) {
      blockedNew = true;
      break;
    }
  }
  check('同 IP 新设备超 5 次/分 -> 429', blockedNew, '未触发 RL_NEW');

  let okCount = 0;
  let status21 = 0;
  for (let i = 1; i <= 21; i++) {
    const r = await call(env, '/pulse', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'CF-Connecting-IP': '5.6.7.8' },
      body: JSON.stringify({ deviceId: 'same-dev' }),
    });
    if (i <= 20 && r.status === 200) okCount++;
    if (i === 21) status21 = r.status;
  }
  check('同 IP 前 20 次放行、第 21 次 -> 429', okCount === 20 && status21 === 429, { okCount, status21 });
}

console.log('\n[4] /reset 鉴权与清空');
{
  const env = makeEnv();
  await call(env, '/pulse', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ deviceId: 'dev-x' }),
  });

  const disabled = await call(makeEnv({ resetCode: '' }), '/reset', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ code: 'secret123' }),
  });
  check('未配 RESET_CODE -> 503', disabled.status === 503, disabled.status);

  const wrong = await call(env, '/reset', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ code: 'wrong' }),
  });
  check('错误确认码 -> 403', wrong.status === 403, wrong.status);

  const ok = await call(env, '/reset', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ code: 'secret123' }),
  });
  check('正确确认码清空 -> ok:true, cleared:1, total:0', ok.status === 200 && ok.body.ok === true && ok.body.cleared === 1 && ok.body.total === 0, ok);
}

console.log('\n[5] 缺少 DB 绑定时安全返回 503');
{
  const env = makeEnv({ withDB: false });
  const r = await call(env, '/stats');
  check('无 DB 绑定 -> 503', r.status === 503, r.status);
}

console.log(`\n通过 ${pass} 项，失败 ${fail} 项`);
if (fail > 0) process.exit(1);
