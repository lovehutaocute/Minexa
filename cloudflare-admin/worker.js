/**
 * Minexa Unified Admin & Backend Worker
 *
 * Hostname-aware router consolidating:
 * - https://admin.xn--fjqu03a.top : Unified Admin Portal (single password login + jump buttons + 3 management tabs)
 * - https://mcc.xn--fjqu03a.top   : Usage heartbeat POST /pulse (browser views -> 302 admin portal)
 * - https://crash.xn--fjqu03a.top : Crash reporter POST /report (browser views -> 302 admin portal)
 * - https://donate.xn--fjqu03a.top: Public donate config GET /config, /donate-config.json (browser views -> 302 admin portal)
 */

import { authenticateRequest, handleLogin, handleLogout, hasAuthSecrets, verifyCsrf } from './lib/auth.js';
import { handleCrashList, handleCrashReport, loadCrashSummary } from './lib/crash.js';
import {
  handleDonateRetry,
  handleDonateRollback,
  handleDonateStateGet,
  handleDonateSyncFromGithub,
  handleDonateUpdate,
  handleDonateValidate,
  loadDonateState,
  handlePublicDonateConfig,
} from './lib/donate.js';
import {
  adminHtml,
  adminJson,
  publicCorsHeaders,
  publicJson,
  randomHex,
  redirect302,
  sameOriginOk,
} from './lib/security.js';
import { handlePulse, handleUsageGet, handleUsageReset, loadUsageStats } from './lib/usage.js';
import { renderDashboardHtml, renderLoginHtml } from './lib/ui.js';

const HOST_ROLE = {
  USAGE: 'mcc.xn--fjqu03a.top',
  CRASH: 'crash.xn--fjqu03a.top',
  DONATE: 'donate.xn--fjqu03a.top',
  ADMIN: 'admin.xn--fjqu03a.top',
};

function portalOrigin(env) {
  return env?.PORTAL_ORIGIN || 'https://admin.xn--fjqu03a.top';
}

function isLocalOrWorkersDev(hostname) {
  return (
    hostname === 'localhost' ||
    hostname === '127.0.0.1' ||
    hostname.endsWith('.workers.dev')
  );
}

function wantsHtml(request) {
  const accept = request.headers.get('Accept') || '';
  return accept.includes('text/html');
}

export default {
  async fetch(request, env) {
    try {
      const url = new URL(request.url);
      const host = url.hostname.toLowerCase();
      const path = url.pathname;
      const method = request.method.toUpperCase();

      // Universal health endpoint across all hostnames
      if (method === 'GET' && path === '/health') {
        return publicJson({
          ok: true,
          service: 'minexa-admin',
          host,
          time: Date.now(),
        });
      }

      // --- 1. Usage backend domain (mcc.xn--fjqu03a.top) ---
      if (host === HOST_ROLE.USAGE) {
        if (method === 'OPTIONS' && path === '/pulse') {
          return new Response(null, { status: 204, headers: publicCorsHeaders() });
        }
        if (method === 'POST' && path === '/pulse') {
          return handlePulse(request, env);
        }
        if (path === '/stats' && !wantsHtml(request)) {
          return publicJson({ ok: false, error: '需登录统一管理后台查看统计数据' }, 401);
        }
        if (wantsHtml(request) || path === '/') {
          return redirect302(`${portalOrigin(env)}/#usage`);
        }
        return publicJson({ ok: false, error: '需登录统一管理后台查看统计数据' }, 401);
      }

      // --- 2. Crash report domain (crash.xn--fjqu03a.top) ---
      if (host === HOST_ROLE.CRASH) {
        if (method === 'POST' && path === '/report') {
          return handleCrashReport(request, env);
        }
        if (path.startsWith('/api/') || (!wantsHtml(request) && path !== '/' && path !== '/list' && path !== '/login')) {
          return publicJson({ ok: false, error: '需登录统一管理后台查看崩溃日志' }, 401);
        }
        return redirect302(`${portalOrigin(env)}/#crash`);
      }

      // --- 3. Donate config domain (donate.xn--fjqu03a.top) ---
      if (host === HOST_ROLE.DONATE) {
        if (method === 'OPTIONS' && (path === '/config' || path === '/donate-config.json')) {
          return new Response(null, { status: 204, headers: publicCorsHeaders() });
        }
        if (method === 'GET' && (path === '/config' || path === '/donate-config.json')) {
          return handlePublicDonateConfig(env);
        }
        if (path.startsWith('/api/') || (!wantsHtml(request) && path !== '/' && path !== '/admin')) {
          return publicJson({ ok: false, error: '请前往统一管理后台管理收款配置' }, 401);
        }
        return redirect302(`${portalOrigin(env)}/#donate`);
      }

      // Allow local/unit-test calls to App API endpoints on localhost/127.0.0.1/workers.dev
      if (isLocalOrWorkersDev(host)) {
        if (method === 'OPTIONS' && (path === '/pulse' || path === '/config' || path === '/donate-config.json')) {
          return new Response(null, { status: 204, headers: publicCorsHeaders() });
        }
        if (method === 'POST' && path === '/pulse') return handlePulse(request, env);
        if (method === 'POST' && path === '/report') return handleCrashReport(request, env);
        if (method === 'GET' && (path === '/config' || path === '/donate-config.json')) {
          return handlePublicDonateConfig(env);
        }
        if (method === 'GET' && path === '/stats') {
          return publicJson({ ok: false, error: '需登录统一管理后台查看统计数据' }, 401);
        }
      }

      // --- 4. Unified Admin Portal (admin.xn--fjqu03a.top) ---
      if (method === 'GET' && (path === '/' || path === '/admin' || path === '/login' || path === '/list')) {
        const nonce = randomHex(16);
        const auth = await authenticateRequest(request, env);
        if (!auth.ok) {
          return adminHtml(renderLoginHtml(nonce, hasAuthSecrets(env)), nonce, 200);
        }
        return adminHtml(renderDashboardHtml(nonce, auth.session.csrf), nonce, 200);
      }

      if (method === 'POST' && path === '/api/login') {
        return handleLogin(request, url, env);
      }

      // All remaining portal APIs require authenticated session
      const auth = await authenticateRequest(request, env);
      if (!auth.ok) {
        return adminJson({ ok: false, error: '未登录或会话已过期' }, 401);
      }

      if (method === 'POST') {
        if (!sameOriginOk(request, url)) {
          return adminJson({ ok: false, error: '非法跨站请求来源' }, 403);
        }
        if (!verifyCsrf(request, auth.session)) {
          return adminJson({ ok: false, error: 'CSRF 校验失败' }, 403);
        }
      }

      if (method === 'POST' && path === '/api/logout') {
        return handleLogout(request, url, auth.session);
      }
      if (method === 'GET' && path === '/api/overview') {
        const [usage, crash, donate] = await Promise.all([
          loadUsageStats(env),
          loadCrashSummary(env),
          loadDonateState(env),
        ]);
        return adminJson({ ok: true, usage, crash, donate });
      }
      if (method === 'GET' && path === '/api/usage') {
        return handleUsageGet(env);
      }
      if (method === 'POST' && path === '/api/usage/reset') {
        return handleUsageReset(request, env);
      }
      if (method === 'GET' && path === '/api/crash/list') {
        return handleCrashList(url, env);
      }
      if (method === 'GET' && path === '/api/donate/state') {
        return handleDonateStateGet(env);
      }
      if (method === 'POST' && path === '/api/donate/validate') {
        return handleDonateValidate(request);
      }
      if (method === 'POST' && path === '/api/donate/update') {
        return handleDonateUpdate(request, env);
      }
      if (method === 'POST' && path === '/api/donate/retry') {
        return handleDonateRetry(request, env);
      }
      if (method === 'POST' && path === '/api/donate/sync-from-github') {
        return handleDonateSyncFromGithub(env);
      }
      if (method === 'POST' && path === '/api/donate/rollback') {
        return handleDonateRollback(request, env);
      }

      return adminJson({ ok: false, error: '未找到接口路径' }, 404);
    } catch (err) {
      console.error(JSON.stringify({
        message: 'unhandled worker error',
        error: err instanceof Error ? err.message : String(err),
      }));
      return publicJson({ ok: false, error: 'internal server error' }, 500);
    }
  },
};
