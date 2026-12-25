-- 沿用旧版音箱的默认线路。没有可取歌的连接地址时保留原设置，部署地址仍由运行时读取。
WITH network AS (
    SELECT
        (SELECT rtrim(trim(value), '/') FROM settings WHERE key = 'network.home_url') AS home,
        (SELECT rtrim(trim(value), '/') FROM settings WHERE key = 'network.away_url') AS away,
        (SELECT value FROM settings WHERE key = 'network.away_verified') AS verified,
        (SELECT value FROM settings WHERE key = 'network.away_stream_ok') AS stream_ok,
        (SELECT value FROM settings WHERE key = 'network.away_prev_url') AS prev,
        (SELECT value FROM settings WHERE key = 'network.away_prev_ok') AS prev_ok
), preferred AS (
    SELECT CASE
        WHEN home <> '' THEN home
        -- 未验证且有上一条时只看上一条的能力，不能再回落到新地址。
        WHEN verified IS NOT '1' AND prev <> '' THEN
            CASE WHEN instr(prev_ok, 'stream') > 0 THEN rtrim(trim(prev), '/') END
        WHEN stream_ok = '1' THEN away
    END AS url FROM network
)
INSERT INTO settings(key, value)
SELECT 'public_url', url FROM preferred WHERE url <> ''
ON CONFLICT(key) DO UPDATE SET value = excluded.value;
