CREATE TABLE IF NOT EXISTS receipts (
    id TEXT PRIMARY KEY NOT NULL,
    channel TEXT NOT NULL,
    size_bytes INTEGER NOT NULL,
    duration_ms INTEGER NOT NULL,
    received_at INTEGER NOT NULL,
    synced_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS pilot_usage (
    receipt_id TEXT PRIMARY KEY NOT NULL,
    scope TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS pilot_usage_scope ON pilot_usage (scope);
