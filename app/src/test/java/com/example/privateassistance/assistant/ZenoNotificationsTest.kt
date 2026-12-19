package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class ZenoNotificationsTest {

    @Before fun clean() = ZenoNotifications.clear()

    @Test fun keepsRecentOldestFirst() {
        ZenoNotifications.add("WhatsApp", "Mom", "see you at 5")
        ZenoNotifications.add("WhatsApp", "Rahul", "hi")
        val recent = ZenoNotifications.recent(5)
        assertEquals(2, recent.size)
        assertEquals("Mom", recent.first().sender)
        assertEquals("Rahul", recent.last().sender)
    }

    @Test fun dropsExactReposts() {
        ZenoNotifications.add("WhatsApp", "Mom", "hi")
        ZenoNotifications.add("WhatsApp", "Mom", "hi")
        assertEquals(1, ZenoNotifications.recent(5).size)
    }

    @Test fun findsSenderBySpokenName() {
        ZenoNotifications.add("WhatsApp", "Rahul Sharma", "on my way")
        assertEquals(1, ZenoNotifications.forSender("rahul", 5).size)
        assertEquals(0, ZenoNotifications.forSender("mom", 5).size)
    }

    @Test fun unreadWindowFiltersOld() {
        ZenoNotifications.add("WhatsApp", "Mom", "old", at = System.currentTimeMillis() - 2 * ZenoBrain.UNREAD_WINDOW_MS)
        ZenoNotifications.add("WhatsApp", "Mom", "new")
        val unread = ZenoNotifications.unreadSince(System.currentTimeMillis() - ZenoBrain.UNREAD_WINDOW_MS)
        assertEquals(1, unread.size)
        assertEquals("new", unread.single().text)
    }

    @Test fun dropsCrossChatRepostsAndRespectsMarkRead() {
        val t1 = System.currentTimeMillis() - 10_000L
        val t2 = System.currentTimeMillis() - 5_000L
        val t3 = System.currentTimeMillis()
        ZenoNotifications.add("WhatsApp", "Mom", "hi", at = t1, notifKey = "k_mom")
        ZenoNotifications.add("WhatsApp", "Rahul", "yo", at = t2, notifKey = "k_rahul")
        // Cross-chat repost with the same message timestamp is deduplicated.
        ZenoNotifications.add("WhatsApp", "Mom", "hi", at = t1, notifKey = "k_mom")
        // Same text sent later with a new timestamp is kept.
        ZenoNotifications.add("WhatsApp", "Mom", "hi", at = t3, notifKey = "k_mom")
        assertEquals(3, ZenoNotifications.count())
        assertEquals(3, ZenoNotifications.countFlow.value)

        // Dismissing Mom's notification marks Mom's messages read while leaving Rahul unread.
        ZenoNotifications.markRead("k_mom")
        val unread = ZenoNotifications.unreadSince(t1 - 1000)
        assertEquals(1, unread.size)
        assertEquals("Rahul", unread.single().sender)
        assertEquals(3, ZenoNotifications.recent(5).size)
    }
}
