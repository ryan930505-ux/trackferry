-- Subsonic 音源的歌现在会读服务端歌词接口没给出的原文件内嵌歌词。之前记下的「没找到」和从别家补来的
-- 歌词清掉，下次查看时先问服务端一次；自己服务端给出的歌词留着。
DELETE FROM online_lyrics
WHERE key LIKE 'subsonic-%'
  AND lyrics_from <> substr(key, 1, instr(key, ':') - 1);
