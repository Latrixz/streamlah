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
  removed_at INTEGER, -- when another device removed it (it stops syncing when it next asks), null for one that syncs; added later: ALTER TABLE devices ADD COLUMN removed_at INTEGER
  PRIMARY KEY (space, id)
);
-- Skip times sent on to IntroDB (skips.js), counted an hour by a hash of the address and the hour; gone after a day.
-- Added later: run this one on the live database too (npx wrangler d1 execute skystream-sync --remote --command "...").
CREATE TABLE IF NOT EXISTS skip_sends (
  who TEXT NOT NULL,
  at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS skip_sends_at ON skip_sends (at);
-- Friends (friends.js). Added later: run these on the live database too (npx wrangler d1 execute skystream-sync --remote --file schema.sql).
-- A handle names one profile's key; one given up is held for its key 14 days (released_at), then goes.
CREATE TABLE IF NOT EXISTS friend_handles (
  handle TEXT PRIMARY KEY,
  key TEXT NOT NULL,
  claimed_at INTEGER NOT NULL, -- the key's first handle: "on StreamLah since"
  changed_at INTEGER NOT NULL,
  findable INTEGER NOT NULL DEFAULT 1,
  released_at INTEGER
);
CREATE INDEX IF NOT EXISTS friend_handles_key ON friend_handles (key);
CREATE TABLE IF NOT EXISTS friend_codes (
  code TEXT PRIMARY KEY,
  key TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);
-- Messages sealed on the device for [to_key] alone; gone once read, or after 30 days.
CREATE TABLE IF NOT EXISTS friend_inbox (
  to_key TEXT NOT NULL,
  id TEXT NOT NULL,
  from_key TEXT NOT NULL,
  kind TEXT NOT NULL,
  body TEXT NOT NULL,
  at INTEGER NOT NULL,
  PRIMARY KEY (to_key, id)
);
-- An index on [at] made every message a third row written, for the daily clean-up alone, which reads the few hundred waiting without it.
DROP INDEX IF EXISTS friend_inbox_at;
CREATE TABLE IF NOT EXISTS friend_blocks (
  key TEXT NOT NULL,
  blocked TEXT NOT NULL,
  PRIMARY KEY (key, blocked)
);
-- What a key or an address (a hash of it and the day) did, for the limits: how many times in each slice of a limit's window
-- (b, when the slice began: friends.js allowed); gone after 31 days. One row a slice, counted up, where friend_limits had a row each time.
CREATE TABLE IF NOT EXISTS friend_counts (
  who TEXT NOT NULL,
  what TEXT NOT NULL,
  b INTEGER NOT NULL,
  n INTEGER NOT NULL,
  PRIMARY KEY (who, what, b)
) WITHOUT ROWID;
DROP TABLE IF EXISTS friend_limits;
-- Tips through Buy Me a Coffee (support.js). Added later: run these on the live database too (npx wrangler d1 execute skystream-sync --remote --file schema.sql).
-- One a tip, kept once however often the webhook comes (id: its kind and Buy Me a Coffee's id); the supporter's email only
-- as a peppered hash; credited to a profile's key by its code in the tip's message, or by the email claimed from the app.
CREATE TABLE IF NOT EXISTS support_tips (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL,
  email_hash TEXT,
  at INTEGER NOT NULL,
  key TEXT,
  credited_at INTEGER
);
CREATE INDEX IF NOT EXISTS support_tips_email ON support_tips (email_hash);
CREATE INDEX IF NOT EXISTS support_tips_key ON support_tips (key);
-- A profile's claim code ("SL-7K3Q9"), the same for good.
CREATE TABLE IF NOT EXISTS support_codes (
  key TEXT PRIMARY KEY,
  code TEXT NOT NULL UNIQUE,
  at INTEGER NOT NULL
);

-- The StreamLah team: a profile's friend key that wears Founder (the owner) or Moderator. Set by the owner in the database
-- (INSERT OR REPLACE INTO staff VALUES ('<key>', 'moderator', <ms>)); read by GET /v1/support/team.
CREATE TABLE IF NOT EXISTS staff (
  key TEXT PRIMARY KEY,
  role TEXT NOT NULL CHECK (role IN ('founder', 'moderator')),
  at INTEGER NOT NULL
);

-- Frames the owner gives a profile by hand (a season's frame out of its season, say): a friend key and a frame's id, as the
-- app names it (Frames.kt: "sakura", "christmas"…). Set in the database (INSERT OR IGNORE INTO given_frames VALUES ('<key>',
-- '<frame>', <ms>)); read by GET /v1/support/team, and the app adds it to what the profile got. A frame got stays got: a row
-- taken away gives it to nobody new. Team frames aren't given here (staff).
CREATE TABLE IF NOT EXISTS given_frames (
  key TEXT NOT NULL,
  frame TEXT NOT NULL,
  at INTEGER NOT NULL,
  PRIMARY KEY (key, frame)
);

-- Sources told of as having another film under a title's name (wrong.js): a code of the title and the source's page together,
-- who told (a hash of a code the device made for this alone), 1 wrong or -1 right. Gone after half a year.
CREATE TABLE IF NOT EXISTS wrong (
  code TEXT NOT NULL,
  who TEXT NOT NULL,
  shelf TEXT NOT NULL,
  say INTEGER NOT NULL,
  at INTEGER NOT NULL,
  PRIMARY KEY (code, who)
);
CREATE INDEX IF NOT EXISTS wrong_shelf ON wrong (shelf);
CREATE INDEX IF NOT EXISTS wrong_who ON wrong (who);
-- What an address sent in a day (a hash of it with the day), so that one can't pass for many.
CREATE TABLE IF NOT EXISTS wrong_sends (
  sender TEXT NOT NULL,
  code TEXT NOT NULL,
  who TEXT NOT NULL,
  at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS wrong_sends_sender ON wrong_sends (sender, at);

-- Shared playlists (lists.js). [head] (the name), [body] (a song) and [card] (what someone calls themselves) are sealed on the
-- devices with the list's key, which is here only sealed for each of its people ([sealed]).
CREATE TABLE IF NOT EXISTS shared_lists (
  id TEXT PRIMARY KEY,
  owner TEXT NOT NULL,
  head TEXT NOT NULL,
  arrange INTEGER NOT NULL DEFAULT 1,  -- everyone may put it in order and name it
  v INTEGER NOT NULL,                  -- counts every change
  at INTEGER NOT NULL,
  used INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS shared_lists_owner ON shared_lists (owner);
CREATE INDEX IF NOT EXISTS shared_lists_used ON shared_lists (used);
CREATE TABLE IF NOT EXISTS shared_people (
  list TEXT NOT NULL,
  key TEXT NOT NULL,
  state TEXT NOT NULL,                 -- 'asked' or 'in'
  sealed TEXT NOT NULL,
  by_key TEXT NOT NULL,
  card TEXT NOT NULL,
  at INTEGER NOT NULL,
  PRIMARY KEY (list, key)
);
CREATE INDEX IF NOT EXISTS shared_people_key ON shared_people (key);
CREATE TABLE IF NOT EXISTS shared_songs (
  list TEXT NOT NULL,
  id TEXT NOT NULL,                    -- made from the song with the list's key: the same song twice is one, and this says nothing of it
  body TEXT NOT NULL,
  by_key TEXT NOT NULL,
  at INTEGER NOT NULL,
  pos REAL NOT NULL,
  v INTEGER NOT NULL,                  -- the list's, as this last changed
  gone INTEGER NOT NULL DEFAULT 0,     -- taken out: kept, with nothing in it, so that every device hears of it
  PRIMARY KEY (list, id)
);
CREATE INDEX IF NOT EXISTS shared_songs_v ON shared_songs (list, v);
CREATE TABLE IF NOT EXISTS shared_doors (  -- a list's invite link, while it is on
  list TEXT PRIMARY KEY,
  door TEXT NOT NULL,                  -- SHA-256 of the link's secret
  sealed TEXT NOT NULL,                -- the secret sealed with the list's key, for its maker's other devices
  at INTEGER NOT NULL
);
