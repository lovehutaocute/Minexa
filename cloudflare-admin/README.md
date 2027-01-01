# Mineoxa 统一管理后台（Cloudflare Worker）

将原先分散的 3 个后端与后台整合为单个 Cloudflare Worker（`minexa-admin`）：

- **统一管理入口（需要统一密码登录）**：`https://admin.xn--fjqu03a.top`
  - 集中管理：使用人数统计、崩溃日志查看、捐赠收款链接双端同步（Cloudflare KV + GitHub）
  - 快捷跳转：Mineoxa 主官网（双域名 `mineoxa` / `minexa`）、官网英文页、官方说明书、专题百科
- **保留现有 App 后端域名与接口（零破坏兼容已发布 APK）**：
  - `https://mcc.xn--fjqu03a.top/pulse`：App 匿名使用人数心跳上报（浏览器直接访问跳转至统一后台）
  - `https://crash.xn--fjqu03a.top/report`：App 崩溃上报（`X-Key` 鉴权，浏览器直接访问跳转至统一后台）
  - `https://donate.xn--fjqu03a.top/config`：App 读取捐赠配置（浏览器直接访问跳转至统一后台）

## 测试与部署

```powershell
# 运行本地单元测试
node test-worker.mjs

# 设置服务端密钥（按提示输入或通过管道传入）
npx wrangler secret put ADMIN_PASSWORD
npx wrangler secret put SESSION_SECRET
npx wrangler secret put REPORT_KEY
npx wrangler secret put GITHUB_TOKEN

# 部署
npx wrangler deploy
```
