-- One shared frame table per physical recording. Never loaded with ordinary tracks.
CREATE TABLE cue_assets (
    id TEXT PRIMARY KEY,
    scope TEXT NOT NULL,
    path TEXT NOT NULL,
    fingerprint TEXT NOT NULL,
    description BLOB NOT NULL,
    frames BLOB,
    UNIQUE(scope,path)
);
CREATE INDEX cue_content ON cue_assets(scope,fingerprint);
