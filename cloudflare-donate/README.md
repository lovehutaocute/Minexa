# Minexa 捐赠配置服务（Cloudflare Worker + GitHub 双源同步）

本目录为 Minexa「捐赠作者」功能的后端与统一管理后台，独立部署于 Cloudflare Worker，与 `cloudflare/`（使用统计）和 `cloudflare-crash/`（崩溃上报）完全隔离。

## 架构概览

- **主源（Cloudflare Worker + KV）**：`https://donate.xn--fjqu03a.top/config`
- **备用源（GitHub 公开仓库文件）**：`lovehutaocute/Minexa` `master` 分支 `docs/donate-config.json`
  - Android 客户端优先请求 Cloudflare 主源（带短暂重试），不可达时自动故障切换到 GitHub 备用源（jsDelivr -> GitHub Raw -> GitHub 镜像），全部不可用时回退本地原子缓存。
- **统一管理后台**：`https://donate.xn--fjqu03a.top/admin`
  - 管理员密码登录 + HMAC-SHA256 签名会话 Cookie（`HttpOnly; Secure; SameSite=Strict`）+ CSRF Token + 同源校验 + IP 登录失败限流。
  - 每次更新先执行严格 JSON Schema 与收款 URL 白名单校验（微信仅允许 `wxp://` / `weixin://wxpay/`，支付宝仅允许 `https://qr.alipay.com/...`），校验不通过直接拒绝并保留原配置。
  - 校验通过后生成递增版本号，先写入 Cloudflare KV，再通过 GitHub Contents API 自动提交 `docs/donate-config.json`；支持单独重试任一平台、从 GitHub 恢复主源以及历史版本一键回滚。

## 文件说明

| 文件 | 用途 |
| --- | --- |
| `worker.js` | Worker 主逻辑（公开只读配置接口 + 统一管理后台 + 双源同步 + 安全校验） |
| `wrangler.toml` | Cloudflare Worker 与 KV 绑定配置（不含任何密钥） |
| `test-worker.mjs` | 离线单元测试（`node test-worker.mjs`，覆盖鉴权、限流、校验、同步、重试、恢复、回滚） |
| `README.md` | 部署、密钥轮换与运维说明 |

## 密钥说明（严禁写入仓库、前端或 APK）

通过 `npx wrangler secret put <NAME>` 配置在 Cloudflare Worker 服务端：

| Secret 名称 | 用途 | 最小权限建议 |
| --- | --- | --- |
| `ADMIN_PASSWORD` | 后台登录密码 | 强随机密码 |
| `SESSION_SECRET` | 会话 Cookie HMAC-SHA256 签名密钥 | 32 字节以上随机字符串 |
| `GITHUB_TOKEN` | Worker 向 GitHub 推送 `docs/donate-config.json` | Fine-grained PAT，仅授权 `lovehutaocute/Minexa` 的 `Contents: Read and write` |

## 常用运维命令

### 离线测试

```powershell
node test-worker.mjs
```

### 更新代码后重新部署

```powershell
$env:CLOUDFLARE_API_TOKEN = "<你的 Cloudflare API Token>"
npx wrangler deploy
```

### 轮换管理员密码或 GitHub Token

```powershell
$env:CLOUDFLARE_API_TOKEN = "<你的 Cloudflare API Token>"
npx wrangler secret put ADMIN_PASSWORD
npx wrangler secret put GITHUB_TOKEN
```
