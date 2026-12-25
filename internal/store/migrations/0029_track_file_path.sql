-- 保存远程曲库服务器上报的原始文件路径，供文件夹视图构建目录树（本地音乐文件夹直接复用 path）。
ALTER TABLE tracks ADD COLUMN file_path TEXT NOT NULL DEFAULT '';
