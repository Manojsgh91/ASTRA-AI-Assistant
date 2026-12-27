CREATE TABLE IF NOT EXISTS api_keys (
  id TEXT PRIMARY KEY,
  app TEXT NOT NULL CHECK (app IN ('ASTRA_ANDROID', 'YOUTUBE_AI_CREATOR')),
  label TEXT NOT NULL,
  key_hash TEXT NOT NULL UNIQUE,
  key_prefix TEXT NOT NULL,
  created_at TEXT NOT NULL,
  revoked_at TEXT,
  request_limit INTEGER,
  request_count INTEGER NOT NULL DEFAULT 0,
  last_used_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_api_keys_active ON api_keys(revoked_at, created_at);
CREATE TABLE IF NOT EXISTS api_usage (
  id TEXT PRIMARY KEY,
  key_id TEXT NOT NULL,
  app TEXT NOT NULL,
  provider TEXT NOT NULL,
  status INTEGER NOT NULL,
  created_at TEXT NOT NULL,
  FOREIGN KEY(key_id) REFERENCES api_keys(id)
);
CREATE INDEX IF NOT EXISTS idx_api_usage_key_time ON api_usage(key_id, created_at);
