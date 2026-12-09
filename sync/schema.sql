CREATE TABLE IF NOT EXISTS spaces (
  space TEXT PRIMARY KEY,
  seq INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS entries (
  space TEXT NOT NULL,
  kind TEXT NOT NULL,
  k TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  deleted INTEGER NOT NULL DEFAULT 0,
  data TEXT,
  seq INTEGER NOT NULL,
  PRIMARY KEY (space, kind, k)
);
CREATE INDEX IF NOT EXISTS entries_seq ON entries (space, seq);
CREATE TABLE IF NOT EXISTS pairings (
  pin TEXT PRIMARY KEY,
  code TEXT,
  expires_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS devices (
  space TEXT NOT NULL,
  id TEXT NOT NULL,
  name TEXT NOT NULL,
  last_seen INTEGER NOT NULL,
  via TEXT, -- by which address it last came: "new" (streamlah-sync) or "old" (skystream-sync); added later: ALTER TABLE devices ADD COLUMN via TEXT
  PRIMARY KEY (space, id)
);
