-- 按在线歌找它在哪张歌单里：同步来的歌单的歌没被搜过，取歌时靠这里认出它。
CREATE INDEX list_items_by_ref ON list_items(ref);
