-- 播放会话：每台设备自己的播放列表，只有创建它的登录能看到。
-- 位置单独一小行，换歌只写它；整份清单在另一张表，只在变化时写。
-- device 是「web:网页会话令牌的哈希」或「app:原生端设备号」。
CREATE TABLE play_sessions (
    id          TEXT PRIMARY KEY,
    user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device      TEXT NOT NULL,
    slot        INTEGER NOT NULL,
    round       INTEGER NOT NULL,
    position_ms INTEGER NOT NULL,
    seq         INTEGER NOT NULL,
    used_ms     INTEGER NOT NULL
);
CREATE INDEX idx_play_sessions_owner ON play_sessions(user_id, device);
CREATE INDEX idx_play_sessions_used ON play_sessions(used_ms);

-- list 是 internal/playlist 的存取格式；origin 是列表从哪来（JSON）；done 是做过的操作，每个 8 字节：
-- 键的哈希，最低两位是该怎么出声。重发时不再做一遍，答复和第一次一样。
CREATE TABLE play_session_lists (
    id   TEXT PRIMARY KEY REFERENCES play_sessions(id) ON DELETE CASCADE,
    list BLOB NOT NULL,
    origin TEXT NOT NULL,
    done BLOB NOT NULL
);

-- 建过哪些会话。会话被挤掉或删掉以后还留着，晚到的重发才不会又建一份。
CREATE TABLE play_session_creates (
    user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device     TEXT NOT NULL,
    create_key TEXT NOT NULL,
    id         TEXT NOT NULL,
    made_ms    INTEGER NOT NULL,
    PRIMARY KEY (user_id, device, create_key)
) WITHOUT ROWID;

-- 从曲库删掉的歌原来在哪。同一个文件再出现时编号是新的，会话靠它找回。
CREATE TABLE lost_tracks (
    id      INTEGER PRIMARY KEY,
    path    TEXT NOT NULL,
    title   TEXT NOT NULL,
    lost_ms INTEGER NOT NULL
);
CREATE TRIGGER tracks_lost AFTER DELETE ON tracks BEGIN
    INSERT OR REPLACE INTO lost_tracks(id, path, title, lost_ms) VALUES (OLD.id, OLD.path, OLD.title, CAST(strftime('%s', 'now') AS INTEGER) * 1000);
END;

-- 登录没了，列表立即跟着删。退出、踢下线、改密码、停用、过期清理都会走到这里，不用每处记得。
CREATE TRIGGER play_sessions_web_out AFTER DELETE ON sessions BEGIN
    DELETE FROM play_sessions WHERE user_id = OLD.user_id AND device = 'web:' || hex(OLD.token_hash);
    DELETE FROM play_session_creates WHERE user_id = OLD.user_id AND device = 'web:' || hex(OLD.token_hash);
END;
CREATE TRIGGER play_sessions_app_out AFTER DELETE ON client_devices BEGIN
    DELETE FROM play_sessions WHERE user_id = OLD.user_id AND device = 'app:' || OLD.id;
    DELETE FROM play_session_creates WHERE user_id = OLD.user_id AND device = 'app:' || OLD.id;
END;
CREATE TRIGGER play_sessions_app_revoked AFTER UPDATE OF revoked_at ON client_devices WHEN NEW.revoked_at <> '' BEGIN
    DELETE FROM play_sessions WHERE user_id = OLD.user_id AND device = 'app:' || OLD.id;
    DELETE FROM play_session_creates WHERE user_id = OLD.user_id AND device = 'app:' || OLD.id;
END;
