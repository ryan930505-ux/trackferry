package com.trackferry.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** 整页热评跟着歌走：换歌从第一条开始，同一首歌重新取热评不跳回顶部。 */
class CommentsTest {
    @Test
    fun aNewSongStartsFromTheTopAgain() {
        val feed = CommentList()
        val first = feed.follow("晴天", "周杰伦", null)
        assertEquals(0, first.firstVisibleItemIndex)
        val next = feed.follow("七里香", "周杰伦", null)
        assertNotSame(first, next)
        assertEquals(0, next.firstVisibleItemIndex)
    }

    @Test
    fun refetchingTheSameSongKeepsItsPlace() {
        val feed = CommentList()
        val first = feed.follow("晴天", "周杰伦", "online-key")
        assertSame(first, feed.follow("晴天", "周杰伦", "online-key"))
        assertNotSame("歌手变了就是另一首", first, feed.follow("晴天", "别人", "online-key"))
        assertNotSame("在线源变了就重新开始", first, feed.follow("晴天", "周杰伦", "other-key"))
    }
}
