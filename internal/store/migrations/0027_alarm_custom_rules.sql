-- 闹钟定制规则（编译期定制层）：法定工作日/节假日、每月多选日与月末、
-- 间隔步长、每月第 N 个周几、农历日期等。
--
-- 编号接在上游 v1.26 最新迁移 0026 之后，保持迁移连续。同步上游时若上游
-- 新增了 0027（或更多）迁移：把本文件顺延到新的末尾号，并更新
-- internal/store/custom_migrate.go 里的 customAlarmMigrationVersion/Name，
-- 必要时仿照 legacyCustomAlarmMigrations 增加一次性认领。
--
-- 从旧定制包（曾占用 0021~0024）或上游版本升级的存量数据库，由
-- internal/store/custom_migrate.go 在迁移循环之前幂等补列并直接登记本版本；
-- 本文件只在全新数据库上随迁移顺序执行一次，因此这里使用普通 ALTER TABLE。
ALTER TABLE alarms ADD COLUMN skip_holiday INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN skip_weekend INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN month_day INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN max_runs INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN runs INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN nth INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN nth_weekday INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN lunar_month INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN lunar_day INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN lunar_leap INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN month_days TEXT NOT NULL DEFAULT '';
ALTER TABLE alarms ADD COLUMN month_last INTEGER NOT NULL DEFAULT 0;
ALTER TABLE alarms ADD COLUMN "interval" INTEGER NOT NULL DEFAULT 1;
