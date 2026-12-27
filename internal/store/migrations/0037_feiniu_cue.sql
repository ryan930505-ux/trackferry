-- 仅飞牛分轨记录来源规格、校验版本和缺尾。原有列保存实际交付的单曲规格。
ALTER TABLE tracks ADD COLUMN cue TEXT NOT NULL DEFAULT '';
