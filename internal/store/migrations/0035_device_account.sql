-- 音箱属于哪个小米账号，只存账号编号的摘要。重新绑定时，只在同一个账号里认同一台。
-- 升级前的记录为空，下次同步读到时补上；一直读不到的，就不会自动搬设置。
ALTER TABLE devices ADD COLUMN account TEXT NOT NULL DEFAULT '';
