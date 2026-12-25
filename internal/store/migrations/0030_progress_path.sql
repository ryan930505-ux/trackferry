-- A local track gets a new numeric ID after leaving and reopening its music root.
ALTER TABLE playlist_progress ADD COLUMN track_path TEXT NOT NULL DEFAULT '';
UPDATE playlist_progress SET track_path = COALESCE(
    (SELECT path FROM tracks WHERE tracks.id = playlist_progress.track_id AND guid = ''), ''
) WHERE track_id > 0;
