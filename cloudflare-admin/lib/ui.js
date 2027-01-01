/**
 * Unified Mineoxa Management Portal UI (CSP nonce protected, zero inline event handlers).
 */

import { escapeHtml } from './security.js';

export function renderLoginHtml(nonce, secretsReady) {
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="robots" content="noindex, nofollow">
<title>Mineoxa · 统一管理后台登录</title>
<style nonce="${nonce}">
  * { box-sizing: border-box; }
  body {
    margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center;
    background: radial-gradient(900px 520px at 18% 12%, #312e81 0%, transparent 58%), #0f172a;
    color: #e2e8f0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif;
    padding: 20px;
  }
  .card {
    width: 420px; max-width: 100%; background: rgba(255,255,255,.06);
    border: 1px solid rgba(255,255,255,.12); border-radius: 20px; padding: 32px;
    box-shadow: 0 24px 60px rgba(0,0,0,.45);
  }
  .tag { display: inline-block; background: #4f46e5; color: #fff; font-size: 11px; font-weight: 700;
    padding: 4px 10px; border-radius: 999px; letter-spacing: .8px; }
  h1 { margin: 14px 0 8px; font-size: 22px; }
  p { margin: 0 0 20px; color: #94a3b8; font-size: 13.5px; line-height: 1.6; }
  input {
    width: 100%; padding: 12px 14px; border-radius: 12px; border: 1px solid rgba(255,255,255,.18);
    background: rgba(15,23,42,.82); color: #fff; font-size: 14px; outline: none;
  }
  input:focus { border-color: #818cf8; }
  button {
    margin-top: 14px; width: 100%; padding: 12px; border: 0; border-radius: 12px;
    background: #4f46e5; color: #fff; font-size: 14.5px; font-weight: 600; cursor: pointer;
  }
  button:hover { background: #6366f1; }
  button:disabled { opacity: .6; cursor: wait; }
  .err { margin-top: 12px; font-size: 13px; color: #f87171; min-height: 18px; }
  .warn { margin-top: 12px; padding: 10px 12px; border-radius: 10px; background: rgba(250,204,21,.15); color: #fde047; font-size: 12.5px; line-height: 1.5; }
</style>
</head>
<body>
  <div class="card">
    <span class="tag">MINEOXA PORTAL</span>
    <h1>Mineoxa 统一管理后台</h1>
    <p>一次登录，即可查看使用人数统计、崩溃日志与收款链接配置，并快速跳转各公开网站。</p>
    ${secretsReady
      ? `<form id="loginForm">
          <input id="pwd" type="password" autocomplete="current-password" placeholder="请输入管理员密码" autofocus required>
          <button id="btn" type="submit">登录进入控制台</button>
        </form>
        <div id="err" class="err"></div>`
      : `<div class="warn">后台尚未完成密码配置（缺少 ADMIN_PASSWORD 或 SESSION_SECRET Secret）。请先在服务器上通过 wrangler secret put 设置后再登录。</div>`
    }
  </div>
  ${secretsReady ? `<script nonce="${nonce}">
    const form = document.getElementById('loginForm');
    const pwd = document.getElementById('pwd');
    const btn = document.getElementById('btn');
    const err = document.getElementById('err');
    form.addEventListener('submit', async (e) => {
      e.preventDefault();
      err.textContent = '';
      btn.disabled = true;
      try {
        const res = await fetch('/api/login', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ password: pwd.value })
        });
        const data = await res.json().catch(() => ({ ok: false, error: '登录响应异常' }));
        if (res.ok && data.ok) {
          location.reload();
        } else {
          err.textContent = data.error || '登录失败，请检查密码';
        }
      } catch {
        err.textContent = '网络连接失败，请稍后重试';
      } finally {
        btn.disabled = false;
      }
    });
  </script>` : ''}
</body>
</html>`;
}

export function renderDashboardHtml(nonce, csrfToken) {
  const safeCsrf = escapeHtml(csrfToken);
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<meta name="robots" content="noindex, nofollow">
<title>Mineoxa · 统一管理后台</title>
<style nonce="${nonce}">
  * { box-sizing: border-box; }
  body {
    margin: 0; background: #0f172a; color: #e2e8f0;
    font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'Microsoft YaHei', sans-serif;
    padding: 20px 16px 56px;
  }
  .wrap { max-width: 1080px; margin: 0 auto; display: grid; gap: 16px; }
  .top { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; }
  .badge { display: inline-block; background: #4f46e5; color: #fff; font-size: 11px; font-weight: 700;
    padding: 3px 10px; border-radius: 999px; letter-spacing: .8px; }
  .title h1 { margin: 6px 0 0; font-size: 23px; color: #fff; }
  .card {
    background: rgba(255,255,255,.04); border: 1px solid rgba(255,255,255,.1);
    border-radius: 16px; padding: 18px 20px;
  }
  .card h2 { margin: 0 0 12px; font-size: 16px; color: #fff; }
  .row { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
  .muted { color: #94a3b8; font-size: 12.5px; line-height: 1.5; }
  .links-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 10px; }
  .site-btn {
    display: flex; flex-direction: column; gap: 4px; padding: 12px 14px; border-radius: 12px;
    background: rgba(15,23,42,.72); border: 1px solid rgba(255,255,255,.1);
    color: #f8fafc; text-decoration: none; transition: border-color .15s, background .15s;
  }
  .site-btn:hover { border-color: #818cf8; background: rgba(49,46,129,.35); }
  .site-btn strong { font-size: 14px; }
  .site-btn span { font-size: 12px; color: #94a3b8; word-break: break-all; }
  .kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 12px; }
  .kpi {
    background: rgba(15,23,42,.65); border: 1px solid rgba(255,255,255,.08);
    border-radius: 12px; padding: 14px 16px;
  }
  .kpi .lbl { font-size: 12px; color: #94a3b8; }
  .kpi .val { font-size: 28px; font-weight: 700; color: #fff; margin: 6px 0 4px; }
  .tabs { display: flex; flex-wrap: wrap; gap: 8px; }
  .tab-btn {
    border: 1px solid rgba(255,255,255,.14); border-radius: 11px; padding: 10px 16px;
    font-size: 13.5px; font-weight: 600; cursor: pointer; background: rgba(255,255,255,.05); color: #cbd5e1;
  }
  .tab-btn.active { background: #4f46e5; border-color: #6366f1; color: #fff; }
  .panel { display: none; }
  .panel.active { display: block; }
  .grid2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(280px, 1fr)); gap: 12px; }
  .subcard {
    background: rgba(15,23,42,.65); border: 1px solid rgba(255,255,255,.08);
    border-radius: 12px; padding: 14px;
  }
  .pill { font-size: 11px; font-weight: 700; padding: 3px 9px; border-radius: 999px; display: inline-block; }
  .ok { background: rgba(34,197,94,.18); color: #4ade80; }
  .fail { background: rgba(248,113,113,.18); color: #f87171; }
  .warn { background: rgba(250,204,21,.18); color: #fde047; }
  label { display: block; font-size: 12.5px; color: #cbd5e1; margin: 12px 0 6px; font-weight: 600; }
  input[type=text], input[type=search], select, textarea {
    width: 100%; padding: 9px 12px; border-radius: 10px; border: 1px solid rgba(255,255,255,.14);
    background: rgba(15,23,42,.88); color: #f8fafc; font-size: 13.5px; font-family: inherit;
  }
  textarea { min-height: 82px; resize: vertical; }
  .mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12px; }
  .chk { display: flex; align-items: center; gap: 8px; margin-top: 10px; font-size: 13px; cursor: pointer; }
  .btns { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
  button {
    border: 0; border-radius: 10px; padding: 9px 14px; font-size: 13px; font-weight: 600;
    cursor: pointer; background: #4f46e5; color: #fff;
  }
  button.sec { background: rgba(255,255,255,.1); color: #e2e8f0; }
  button.danger { background: rgba(248,113,113,.18); color: #fca5a5; }
  button:disabled { opacity: .55; cursor: wait; }
  .banner { padding: 10px 14px; border-radius: 10px; font-size: 13px; display: none; }
  .banner.show { display: block; }
  .banner.good { background: rgba(34,197,94,.16); color: #86efac; border: 1px solid rgba(34,197,94,.3); }
  .banner.bad { background: rgba(248,113,113,.16); color: #fca5a5; border: 1px solid rgba(248,113,113,.3); }
  .filter-bar { display: grid; grid-template-columns: 2fr 1fr 1fr 1fr auto; gap: 8px; margin-bottom: 14px; }
  .crash-item {
    background: rgba(15,23,42,.7); border: 1px solid rgba(255,255,255,.08);
    border-radius: 12px; padding: 14px; margin-bottom: 10px;
  }
  .crash-head { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-bottom: 6px; }
  .ver-pill { background: #4f46e5; color: #fff; font-size: 12px; padding: 2px 9px; border-radius: 999px; font-weight: 600; }
  .cnt-pill { background: #b91c1c; color: #fff; font-size: 12px; padding: 2px 8px; border-radius: 999px; font-weight: 600; }
  pre {
    margin: 8px 0 0; padding: 11px; border-radius: 8px; background: #020617;
    overflow-x: auto; font-size: 11.5px; line-height: 1.55; color: #fca5a5;
    white-space: pre-wrap; word-break: break-all;
  }
  .hist-item { border-top: 1px solid rgba(255,255,255,.08); padding: 12px 0; }
  .hist-item:first-child { border-top: 0; padding-top: 0; }
  .pager { display: flex; align-items: center; justify-content: space-between; margin-top: 12px; flex-wrap: wrap; gap: 8px; }
  .danger-zone { margin-top: 16px; padding-top: 14px; border-top: 1px dashed rgba(248,113,113,.3); }
  .is-hidden { display: none; }
  .mt-0 { margin-top: 0; }
  .mt-8 { margin-top: 8px; }
  .mb-8 { margin-bottom: 8px; }
  .mb-10 { margin-bottom: 10px; }
  .mb-12 { margin-bottom: 12px; }
  .mb-16 { margin-bottom: 16px; }
  .m-0 { margin: 0; }
  .row-start { justify-content: flex-start; }
  .w-220 { max-width: 220px; }
  .stat-list { margin-top: 8px; font-size: 14px; line-height: 1.8; }
  .json-tall { min-height: 220px; }
  .dev-label { color: #cbd5e1; font-size: 12.5px; }
  .chk-compact { margin-top: 0; }
  .hist-json { color: #cbd5e1; }
  @media (max-width: 720px) {
    .filter-bar { grid-template-columns: 1fr; }
  }
</style>
</head>
<body>
  <div class="wrap">
    <div class="top">
      <div class="title">
        <span class="badge">MINEOXA UNIFIED CONTROL CENTER</span>
        <h1>Mineoxa 统一管理后台</h1>
      </div>
      <div class="btns mt-0">
        <button class="sec" id="btnRefreshAll">刷新全部数据</button>
        <button class="danger" id="btnLogout">退出登录</button>
      </div>
    </div>

    <div id="banner" class="banner"></div>

    <!-- 快捷网站入口 -->
    <div class="card">
      <div class="row mb-10">
        <h2 class="m-0">Mineoxa 公开网站快捷入口</h2>
        <span class="muted">点击直接在新标签页打开对应官网或文档</span>
      </div>
      <div class="links-grid">
        <a class="site-btn" href="https://mineoxa.xn--fjqu03a.top" target="_blank" rel="noopener noreferrer">
          <strong>Mineoxa 主官网（新域 · 中文）</strong>
          <span>https://mineoxa.xn--fjqu03a.top</span>
        </a>
        <a class="site-btn" href="https://minexa.xn--fjqu03a.top" target="_blank" rel="noopener noreferrer">
          <strong>Mineoxa 主官网（旧域兼容 · 中文）</strong>
          <span>https://minexa.xn--fjqu03a.top</span>
        </a>
        <a class="site-btn" href="https://mineoxa.xn--fjqu03a.top/en/" target="_blank" rel="noopener noreferrer">
          <strong>Mineoxa 主官网（英文）</strong>
          <span>https://mineoxa.xn--fjqu03a.top/en/</span>
        </a>
        <a class="site-btn" href="https://manual.xn--fjqu03a.top" target="_blank" rel="noopener noreferrer">
          <strong>Mineoxa 官方说明书</strong>
          <span>https://manual.xn--fjqu03a.top</span>
        </a>
        <a class="site-btn" href="https://minexa-blog.pages.dev" target="_blank" rel="noopener noreferrer">
          <strong>Mineoxa 专题百科（Blog）</strong>
          <span>https://minexa-blog.pages.dev</span>
        </a>
      </div>
    </div>

    <!-- 顶部汇总卡片 -->
    <div class="kpi-grid">
      <div class="kpi">
        <div class="lbl">累计使用人数（按设备去重）</div>
        <div class="val" id="kpiUsageTotal">-</div>
        <div class="muted" id="kpiUsageSub">加载中...</div>
      </div>
      <div class="kpi">
        <div class="lbl">已收集崩溃问题 / 累计触发</div>
        <div class="val" id="kpiCrashTotal">-</div>
        <div class="muted" id="kpiCrashSub">加载中...</div>
      </div>
      <div class="kpi">
        <div class="lbl">捐赠收款配置版本</div>
        <div class="val" id="kpiDonateVer">-</div>
        <div class="muted" id="kpiDonateSub">加载中...</div>
      </div>
    </div>

    <!-- 功能分页签 -->
    <div class="tabs">
      <button class="tab-btn active" data-tab="usage">人数统计管理</button>
      <button class="tab-btn" data-tab="crash">崩溃日志查看</button>
      <button class="tab-btn" data-tab="donate">支付链接管理</button>
    </div>

    <!-- Tab 1: 人数统计 -->
    <section id="panel-usage" class="card panel active">
      <div class="row mb-12">
        <h2 class="m-0">使用人数统计（mcc.xn--fjqu03a.top）</h2>
        <button class="sec" id="btnUsageRefresh">刷新人数</button>
      </div>
      <div class="grid2">
        <div class="subcard">
          <div class="muted">当前统计明细</div>
          <div class="stat-list">
            <div>总累计人数：<strong id="uTotal">-</strong></div>
            <div>已记录设备数：<strong id="uDevices">-</strong></div>
            <div>最近 24 小时新增：<strong id="u24h">-</strong></div>
            <div>最近 7 天新增：<strong id="u7d">-</strong></div>
          </div>
        </div>
        <div class="subcard">
          <div class="muted">App 上报说明</div>
          <p class="muted mt-8">
            手机端 App 启动时自动向 <code class="mono">https://mcc.xn--fjqu03a.top/pulse</code> 上报一次匿名设备哈希（每天最多一次），此后台已改为必须登录后才能查看人数。
          </p>
        </div>
      </div>
      <div class="danger-zone">
        <div class="muted mb-8">危险操作：清空所有已统计人数与设备记录（不可撤销）。如确实需要重置，请在下方输入 <code class="mono">RESET</code>。</div>
        <div class="row row-start">
          <input id="resetConfirmInput" class="w-220" type="text" placeholder="输入 RESET 确认清空">
          <button class="danger" id="btnUsageReset">清空人数统计</button>
        </div>
      </div>
    </section>

    <!-- Tab 2: 崩溃日志 -->
    <section id="panel-crash" class="card panel">
      <div class="row mb-12">
        <h2 class="m-0">崩溃日志统计（crash.xn--fjqu03a.top）</h2>
        <span class="muted" id="crashFilterMeta">App 端保留通过 X-Key 向 /report 上报崩溃</span>
      </div>
      <div class="filter-bar">
        <input id="cSearch" type="search" placeholder="搜索报错关键字、机型、线程名...">
        <select id="cVer"><option value="">全部版本</option></select>
        <select id="cModel"><option value="">全部机型</option></select>
        <select id="cAndroid"><option value="">全部系统</option></select>
        <div class="btns mt-0">
          <button id="btnCrashFilter">筛选</button>
          <button class="sec" id="btnCrashResetFilter">重置</button>
        </div>
      </div>
      <div id="crashList" class="muted">切换到此页签或刷新后自动加载...</div>
      <div class="pager">
        <span class="muted" id="crashPageInfo">-</span>
        <div class="btns mt-0">
          <button class="sec" id="btnCrashPrev">上一页</button>
          <button class="sec" id="btnCrashNext">下一页</button>
        </div>
      </div>
    </section>

    <!-- Tab 3: 支付链接管理 -->
    <section id="panel-donate" class="panel">
      <div class="card mb-16">
        <div class="row mb-10">
          <h2 class="m-0">双平台同步状态（donate.xn--fjqu03a.top）</h2>
          <span class="muted" id="curVersionLabel">当前版本：未初始化</span>
        </div>
        <div class="grid2">
          <div class="subcard">
            <div class="row">
              <strong>Cloudflare KV（主源）</strong>
              <span id="cfPill" class="pill warn">加载中</span>
            </div>
            <div class="muted mt-8" id="cfMeta"></div>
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
            <div class="muted mt-8" id="ghMeta"></div>
            <div class="btns">
              <button class="sec" id="btnRetryGh">单独重试 GitHub</button>
            </div>
          </div>
        </div>
      </div>

      <div class="card mb-16">
        <div class="row">
          <h2 class="m-0">修改收款链接与寄语（提交后自动双端同步）</h2>
          <button class="sec" id="btnToggleJson">切换到 JSON 编辑</button>
        </div>

        <div id="formEditor">
          <label class="chk"><input id="fEnabled" type="checkbox"> 全局开启「捐赠作者」收款功能</label>
          <label for="fMsg">作者寄语（最多 500 字）</label>
          <textarea id="fMsg" placeholder="向用户说明开源初衷与自愿赞赏说明"></textarea>

          <div class="grid2">
            <div class="subcard">
              <label class="chk chk-compact"><input id="fWxEn" type="checkbox"> 启用微信赞赏码</label>
              <label for="fWxUrl">微信收款链接（wxp://... 或 weixin://wxpay/...）</label>
              <input id="fWxUrl" type="text" class="mono" placeholder="wxp://...">
            </div>
            <div class="subcard">
              <label class="chk chk-compact"><input id="fAliEn" type="checkbox"> 启用支付宝收款码</label>
              <label for="fAliUrl">支付宝收款链接（https://qr.alipay.com/...）</label>
              <input id="fAliUrl" type="text" class="mono" placeholder="https://qr.alipay.com/...">
            </div>
          </div>

          <label for="fNote">本次变更备注（可选）</label>
          <input id="fNote" type="text" placeholder="例如：更新支付宝收款码">
        </div>

        <div id="jsonEditor" class="is-hidden">
          <label for="fJson">原始 JSON 配置</label>
          <textarea id="fJson" class="mono json-tall"></textarea>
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
    </section>
  </div>

  <script nonce="${nonce}">
    const CSRF = "${safeCsrf}";
    let activeTab = 'usage';
    let crashPage = 1;
    let crashTotalPages = 1;
    let jsonMode = false;

    function showBanner(msg, ok) {
      const el = document.getElementById('banner');
      el.textContent = msg;
      el.className = 'banner show ' + (ok ? 'good' : 'bad');
    }

    function fmtTime(ms) {
      if (!ms) return '未知';
      try {
        return new Date(Number(ms)).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' });
      } catch {
        return String(ms);
      }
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
        throw new Error('登录已过期');
      }
      return { status: res.status, data };
    }

    function switchTab(tab, updateHash = true) {
      activeTab = tab;
      document.querySelectorAll('.tab-btn').forEach((b) => {
        b.classList.toggle('active', b.dataset.tab === tab);
      });
      document.querySelectorAll('.panel').forEach((p) => {
        p.classList.toggle('active', p.id === 'panel-' + tab);
      });
      if (updateHash && location.hash !== '#' + tab) {
        history.replaceState(null, '', '#' + tab);
      }
      if (tab === 'crash') loadCrashList(false);
    }

    document.querySelectorAll('.tab-btn').forEach((btn) => {
      btn.addEventListener('click', () => switchTab(btn.dataset.tab));
    });

    // --- Usage ---
    function renderUsage(stats) {
      if (!stats) return;
      document.getElementById('kpiUsageTotal').textContent = String(stats.total ?? 0);
      document.getElementById('kpiUsageSub').textContent =
        '24小时新增 ' + (stats.last24h ?? 0) + ' ｜ 近7天新增 ' + (stats.last7d ?? 0);
      document.getElementById('uTotal').textContent = String(stats.total ?? 0);
      document.getElementById('uDevices').textContent = String(stats.uniqueDevices ?? 0);
      document.getElementById('u24h').textContent = String(stats.last24h ?? 0);
      document.getElementById('u7d').textContent = String(stats.last7d ?? 0);
    }

    async function loadUsage() {
      const { data } = await api('/api/usage');
      if (data.ok) renderUsage(data.stats);
      else showBanner('读取使用统计失败：' + (data.error || '未知错误'), false);
    }

    document.getElementById('btnUsageRefresh').addEventListener('click', loadUsage);
    document.getElementById('btnUsageReset').addEventListener('click', async () => {
      const confirmWord = document.getElementById('resetConfirmInput').value.trim();
      if (confirmWord !== 'RESET') {
        showBanner('请先在输入框中准确输入 RESET 后再点击清空', false);
        return;
      }
      const btn = document.getElementById('btnUsageReset');
      btn.disabled = true;
      try {
        const { data } = await api('/api/usage/reset', 'POST', { confirm: 'RESET' });
        if (data.ok) {
          document.getElementById('resetConfirmInput').value = '';
          renderUsage(data.stats);
          showBanner('使用人数统计已清空归零', true);
        } else {
          showBanner('清空失败：' + (data.error || '未知错误'), false);
        }
      } finally {
        btn.disabled = false;
      }
    });

    // --- Crash ---
    function fillSelect(id, list, current, defaultLabel) {
      const sel = document.getElementById(id);
      sel.textContent = '';
      const def = document.createElement('option');
      def.value = '';
      def.textContent = defaultLabel;
      sel.appendChild(def);
      (list || []).forEach((item) => {
        const opt = document.createElement('option');
        opt.value = item;
        opt.textContent = item;
        if (item === current) opt.selected = true;
        sel.appendChild(opt);
      });
    }

    function renderCrashSummary(s) {
      if (!s) return;
      document.getElementById('kpiCrashTotal').textContent =
        String(s.rowsCount ?? 0) + ' / ' + String(s.totalOccurrences ?? 0) + '次';
      document.getElementById('kpiCrashSub').textContent =
        '近24小时活跃 ' + (s.recent24h ?? 0) + ' 条 ｜ 最新：' + (s.latestAt ? fmtTime(s.latestAt) : '无');
    }

    function renderCrashList(res) {
      renderCrashSummary(res.summary);
      crashTotalPages = res.totalPages || 1;
      document.getElementById('crashPageInfo').textContent =
        '第 ' + res.page + ' / ' + crashTotalPages + ' 页（共 ' + res.total + ' 条记录）';
      document.getElementById('btnCrashPrev').disabled = res.page <= 1;
      document.getElementById('btnCrashNext').disabled = res.page >= crashTotalPages;

      const curV = document.getElementById('cVer').value;
      const curM = document.getElementById('cModel').value;
      const curA = document.getElementById('cAndroid').value;
      fillSelect('cVer', res.facets?.versions, curV, '全部版本');
      fillSelect('cModel', res.facets?.models, curM, '全部机型');
      fillSelect('cAndroid', res.facets?.androids, curA, '全部系统');

      const box = document.getElementById('crashList');
      box.textContent = '';
      if (!res.rows || res.rows.length === 0) {
        box.textContent = '当前筛选条件下没有崩溃记录。';
        return;
      }

      res.rows.forEach((r) => {
        const art = document.createElement('article');
        art.className = 'crash-item';

        const head = document.createElement('div');
        head.className = 'crash-head';
        const ver = document.createElement('span');
        ver.className = 'ver-pill';
        ver.textContent = 'v' + (r.version || '?') + ' (' + (r.versionCode || 0) + ')';
        head.appendChild(ver);

        if (Number(r.occurrences) > 1) {
          const cnt = document.createElement('span');
          cnt.className = 'cnt-pill';
          cnt.textContent = '×' + r.occurrences;
          head.appendChild(cnt);
        }

        const dev = document.createElement('span');
        dev.className = 'dev-label';
        dev.textContent = (r.model || '未知机型') + ' · Android ' + (r.android || '?') + ' · ' + (r.abi || '?');
        head.appendChild(dev);

        const meta = document.createElement('div');
        meta.className = 'muted';
        meta.textContent =
          '发生时间：' + fmtTime(r.occurred_at) +
          ' ｜ 收到：' + fmtTime(r.created_at) +
          (r.thread ? ' ｜ 线程：' + r.thread : '') +
          (r.last_at && r.occurrences > 1 ? ' ｜ 最近复现：' + fmtTime(r.last_at) : '');

        const lines = String(r.stack || '').split('\\n');
        const shortText = lines.slice(0, 28).join('\\n') + (lines.length > 28 ? '\\n……（共 ' + lines.length + ' 行，可点击展开）' : '');
        let expanded = false;
        const pre = document.createElement('pre');
        pre.className = 'mono';
        pre.textContent = shortText;

        const btns = document.createElement('div');
        btns.className = 'btns';
        const btnCopy = document.createElement('button');
        btnCopy.className = 'sec';
        btnCopy.textContent = '复制完整堆栈';
        btnCopy.addEventListener('click', async () => {
          try {
            await navigator.clipboard.writeText(String(r.stack || ''));
            btnCopy.textContent = '已复制';
            setTimeout(() => { btnCopy.textContent = '复制完整堆栈'; }, 1500);
          } catch {
            showBanner('浏览器不允许自动复制，请手动选中文本复制', false);
          }
        });
        btns.appendChild(btnCopy);

        if (lines.length > 28) {
          const btnExp = document.createElement('button');
          btnExp.className = 'sec';
          btnExp.textContent = '展开全部';
          btnExp.addEventListener('click', () => {
            expanded = !expanded;
            pre.textContent = expanded ? String(r.stack || '') : shortText;
            btnExp.textContent = expanded ? '收起堆栈' : '展开全部';
          });
          btns.appendChild(btnExp);
        }

        art.appendChild(head);
        art.appendChild(meta);
        art.appendChild(pre);
        art.appendChild(btns);
        box.appendChild(art);
      });
    }

    async function loadCrashList(resetPage = false) {
      if (resetPage) crashPage = 1;
      const p = new URLSearchParams();
      const q = document.getElementById('cSearch').value.trim();
      const ver = document.getElementById('cVer').value;
      const model = document.getElementById('cModel').value;
      const android = document.getElementById('cAndroid').value;
      if (q) p.set('q', q);
      if (ver) p.set('version', ver);
      if (model) p.set('model', model);
      if (android) p.set('android', android);
      p.set('page', String(crashPage));

      const { data } = await api('/api/crash/list?' + p.toString());
      if (data.ok) renderCrashList(data);
      else showBanner('读取崩溃日志失败：' + (data.error || '未知错误'), false);
    }

    document.getElementById('btnCrashFilter').addEventListener('click', () => loadCrashList(true));
    document.getElementById('btnCrashResetFilter').addEventListener('click', () => {
      document.getElementById('cSearch').value = '';
      document.getElementById('cVer').value = '';
      document.getElementById('cModel').value = '';
      document.getElementById('cAndroid').value = '';
      loadCrashList(true);
    });
    document.getElementById('cSearch').addEventListener('keydown', (e) => {
      if (e.key === 'Enter') loadCrashList(true);
    });
    document.getElementById('btnCrashPrev').addEventListener('click', () => {
      if (crashPage > 1) { crashPage--; loadCrashList(false); }
    });
    document.getElementById('btnCrashNext').addEventListener('click', () => {
      if (crashPage < crashTotalPages) { crashPage++; loadCrashList(false); }
    });

    // --- Donate ---
    function pillFor(el, st) {
      if (st === 'synced') { el.textContent = '已同步'; el.className = 'pill ok'; }
      else if (st === 'failed') { el.textContent = '同步失败'; el.className = 'pill fail'; }
      else { el.textContent = '未初始化'; el.className = 'pill warn'; }
    }

    function readConfigFromEditor() {
      if (jsonMode) return JSON.parse(document.getElementById('fJson').value);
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

    function renderDonateState(state, overwriteEditor = false) {
      const cur = state.current;
      document.getElementById('kpiDonateVer').textContent = cur ? ('v' + cur.version) : '未设置';
      const cf = state.sync.cloudflare || {};
      const gh = state.sync.github || {};
      document.getElementById('kpiDonateSub').textContent =
        'CF: ' + (cf.status || '-') + ' ｜ GitHub: ' + (gh.status || '-');

      document.getElementById('curVersionLabel').textContent =
        cur ? ('当前版本：v' + cur.version + ' · 更新于 ' + cur.updatedAt) : '当前版本：未初始化';

      pillFor(document.getElementById('cfPill'), cf.status);
      document.getElementById('cfMeta').textContent =
        '版本：' + (cf.version ? 'v' + cf.version : '-') + ' ｜ 更新：' + (cf.updatedAt || '-') +
        (cf.error ? (' ｜ 错误：' + cf.error) : '');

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
        actions.className = 'btns mt-0';

        const btnView = document.createElement('button');
        btnView.className = 'sec';
        btnView.textContent = '查看 JSON';
        const pre = document.createElement('pre');
        pre.className = 'mono hist-json is-hidden';
        pre.textContent = JSON.stringify(item.config, null, 2);
        btnView.addEventListener('click', () => {
          pre.classList.toggle('is-hidden');
        });

        const btnRb = document.createElement('button');
        btnRb.className = 'sec';
        btnRb.textContent = '回滚到此版本';
        btnRb.addEventListener('click', async () => {
          if (!confirm('确认将配置回滚到 v' + item.version + ' 吗？这会生成一个新的递增版本号并同步到 Cloudflare 与 GitHub。')) return;
          btnRb.disabled = true;
          try {
            const { data } = await api('/api/donate/rollback', 'POST', { targetVersion: item.version });
            if (data.ok) {
              renderDonateState(data.state, true);
              showBanner('已回滚并同步双平台：当前版本 v' + data.state.current.version, data.state.sync.github.status === 'synced');
            } else {
              showBanner('回滚失败：' + (data.error || '未知错误'), false);
            }
          } finally {
            btnRb.disabled = false;
          }
        });

        actions.appendChild(btnView);
        actions.appendChild(btnRb);
        top.appendChild(left);
        top.appendChild(actions);
        div.appendChild(top);
        div.appendChild(pre);
        histEl.appendChild(div);
      });
    }

    function syncJsonFromForm() {
      if (jsonMode) return;
      document.getElementById('fJson').value = JSON.stringify(readConfigFromEditor(), null, 2);
    }

    ['fEnabled', 'fMsg', 'fWxEn', 'fWxUrl', 'fAliEn', 'fAliUrl'].forEach((id) => {
      const el = document.getElementById(id);
      el.addEventListener('input', syncJsonFromForm);
      el.addEventListener('change', syncJsonFromForm);
    });

    document.getElementById('btnToggleJson').addEventListener('click', () => {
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
      document.getElementById('formEditor').classList.toggle('is-hidden', jsonMode);
      document.getElementById('jsonEditor').classList.toggle('is-hidden', !jsonMode);
      document.getElementById('btnToggleJson').textContent = jsonMode ? '切换回表单编辑' : '切换到 JSON 编辑';
    });

    document.getElementById('btnValidate').addEventListener('click', async () => {
      let cfg;
      try { cfg = readConfigFromEditor(); } catch (e) { return showBanner('JSON 格式错误：' + e.message, false); }
      const { data } = await api('/api/donate/validate', 'POST', { config: cfg });
      if (data.ok) showBanner('校验通过！配置格式与链接白名单均合法。', true);
      else showBanner('校验未通过：' + data.error, false);
    });

    document.getElementById('btnSave').addEventListener('click', async () => {
      let cfg;
      try { cfg = readConfigFromEditor(); } catch (e) { return showBanner('JSON 格式错误：' + e.message, false); }
      const note = document.getElementById('fNote').value.trim();
      const btn = document.getElementById('btnSave');
      btn.disabled = true;
      try {
        const { data } = await api('/api/donate/update', 'POST', { config: cfg, note });
        if (data.ok) {
          renderDonateState(data.state, true);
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
    });

    async function doRetry(target) {
      const { data } = await api('/api/donate/retry', 'POST', { target });
      if (data.state) renderDonateState(data.state, false);
      if (data.ok) showBanner(target + ' 重试同步成功', true);
      else showBanner(target + ' 重试失败：' + (data.error || '未知错误'), false);
    }

    document.getElementById('btnRetryCf').addEventListener('click', () => doRetry('cloudflare'));
    document.getElementById('btnRetryGh').addEventListener('click', () => doRetry('github'));
    document.getElementById('btnRecoverGh').addEventListener('click', async () => {
      if (!confirm('确认从 GitHub 备用源拉取配置并覆盖当前 Cloudflare KV 主源？')) return;
      const { data } = await api('/api/donate/sync-from-github', 'POST', {});
      if (data.state) renderDonateState(data.state, true);
      if (data.ok) showBanner('已从 GitHub 成功恢复并校验主源配置', true);
      else showBanner('恢复失败：' + (data.error || '未知错误'), false);
    });

    // --- Overview & Lifecycle ---
    async function loadAll(overwriteEditor = false) {
      const { data } = await api('/api/overview');
      if (!data.ok) {
        showBanner('加载后台总览失败：' + (data.error || '未知错误'), false);
        return;
      }
      renderUsage(data.usage);
      renderCrashSummary(data.crash);
      renderDonateState(data.donate, overwriteEditor);
      if (activeTab === 'crash') {
        await loadCrashList(false);
      }
    }

    document.getElementById('btnRefreshAll').addEventListener('click', () => loadAll(true));
    document.getElementById('btnLogout').addEventListener('click', async () => {
      await api('/api/logout', 'POST', {});
      location.reload();
    });

    const initialHash = location.hash.replace('#', '');
    if (initialHash === 'usage' || initialHash === 'crash' || initialHash === 'donate') {
      switchTab(initialHash, false);
    }
    loadAll(true);
  </script>
</body>
</html>`;
}
