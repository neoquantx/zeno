package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppKnowledgeTest {

    @Test fun redditChatRoute() =
        assertEquals(listOf("inbox", "chats"), AppKnowledge.stepsFor("Reddit", "chat"))

    @Test fun redditNotificationsRoute() =
        assertEquals(listOf("inbox", "notifications"), AppKnowledge.stepsFor("reddit", "notifications"))

    @Test fun whatsappChatRoute() =
        assertEquals(listOf("chats"), AppKnowledge.stepsFor("WhatsApp", "chat"))

    @Test fun telegramChatIsAlreadyHome() =
        assertEquals(emptyList<String>(), AppKnowledge.stepsFor("Telegram", "chats"))

    @Test fun telegramSettingsRoute() =
        assertEquals(listOf("menu", "settings"), AppKnowledge.stepsFor("Telegram", "settings"))

    @Test fun xMessagesRoute() =
        assertEquals(listOf("messages"), AppKnowledge.stepsFor("X", "messages"))

    @Test fun unknownGoalFallsBack() =
        assertNull(AppKnowledge.stepsFor("Reddit", "wifi"))

    @Test fun unknownAppFallsBack() =
        assertNull(AppKnowledge.stepsFor("Some Random App", "chat"))

    @Test fun xRouteDoesNotMatchAppsContainingLetterX() {
        assertNull(AppKnowledge.stepsFor("Firefox", "messages"))
        assertNull(AppKnowledge.stepsFor("Netflix", "messages"))
        assertNull(AppKnowledge.stepsFor("Excel", "messages"))
        assertEquals(listOf("messages"), AppKnowledge.stepsFor("X (formerly Twitter)", "messages"))
    }
}
