-- The website's counts: how often, on a day, something was done by people who came from a place. Nothing about anyone.
-- npx wrangler d1 execute streamlah-site --remote --file counts.sql
CREATE TABLE IF NOT EXISTS counts (day TEXT NOT NULL, what TEXT NOT NULL, came TEXT NOT NULL, n INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (day, what, came)) WITHOUT ROWID;
