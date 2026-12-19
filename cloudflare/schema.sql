-- Minexa 累计使用人数统计 · D1 建表
--
-- 用法（在 cloudflare/ 目录下）：
--   npx wrangler d1 execute mineserve-usage --remote --file=./schema.sql
--
-- 重复执行是安全的（幂等）。

CREATE TABLE IF NOT EXISTS devices (
  hash       TEXT    PRIMARY KEY,
  created_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS counters (
  key   TEXT    PRIMARY KEY,
  value INTEGER NOT NULL DEFAULT 0
);

INSERT OR IGNORE INTO counters (key, value) VALUES ('total', 0);
