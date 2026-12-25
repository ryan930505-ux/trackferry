CREATE TABLE IF NOT EXISTS folder_playlists (
    path         TEXT PRIMARY KEY,
    root         TEXT NOT NULL DEFAULT '',
    name         TEXT NOT NULL,
    size         INTEGER NOT NULL DEFAULT 0,
    mtime_ms     INTEGER NOT NULL DEFAULT 0,
    entries_json TEXT NOT NULL DEFAULT '[]',
    scan_id      INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_folder_playlists_root ON folder_playlists(root);
