-- 起点或时长明确有误的单曲不进 tracks。仅记本次来源和文件规格的摘要。
CREATE TABLE cue_rejections (
    fingerprint TEXT PRIMARY KEY,
    reason TEXT NOT NULL
);
