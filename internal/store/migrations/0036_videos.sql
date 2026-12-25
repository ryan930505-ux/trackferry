-- 扫描时见到的视频。path 是曲库路径；「MV 文件夹」里的写完整路径，root 就是那个文件夹，都以 / 开头。
-- head：0 还没读文件头，1 读过，2 读不出来，3 在网盘上所以不读。
CREATE TABLE videos (
    id          INTEGER PRIMARY KEY AUTOINCREMENT, -- 编号不重复使用，旧编号不会变成别的视频
    path        TEXT NOT NULL UNIQUE,
    root        TEXT NOT NULL,
    size        INTEGER NOT NULL,
    mtime_ms    INTEGER NOT NULL,
    container   TEXT NOT NULL,
    head        INTEGER NOT NULL DEFAULT 0,
    video       TEXT NOT NULL DEFAULT '',
    audio       TEXT NOT NULL DEFAULT '',
    width       INTEGER NOT NULL DEFAULT 0,
    height      INTEGER NOT NULL DEFAULT 0,
    duration_ms INTEGER NOT NULL DEFAULT 0
);

-- 管理员的选择，按歌曲和视频的身份记，重扫、换编号都不丢。video 为空：这首不要 MV。
CREATE TABLE mv_choices (
    song  TEXT PRIMARY KEY,
    video TEXT NOT NULL
);
