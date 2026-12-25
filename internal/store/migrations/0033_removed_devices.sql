-- 删掉或并入新记录的音箱：留下名字，点歌和接管历史照旧能显示是哪台。
-- moved_to 只在确认是同一台重新绑定时才有，指向它现在的记录。
CREATE TABLE removed_devices (
    device_id  TEXT PRIMARY KEY,
    name       TEXT NOT NULL,
    moved_to   TEXT NOT NULL DEFAULT '',
    removed_at TEXT NOT NULL
);
