package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class AppRoutesTest {

    @Test fun redditChatNeedsInboxFirst() =
        assertEquals(listOf("inbox", "chats"), AppRoutes.stepsFor("Reddit", "chat"))

    @Test fun redditMessagesNeedsInboxFirst() =
        assertEquals(listOf("inbox", "chats"), AppRoutes.stepsFor("reddit", "messages"))

    @Test fun unknownAppTapsLabelDirectly() =
        assertEquals(listOf("wifi"), AppRoutes.stepsFor("Settings", "wifi"))

    @Test fun nonChatInsideRedditTapsDirectly() =
        assertEquals(listOf("settings"), AppRoutes.stepsFor("Reddit", "settings"))

    @Test fun goalStripsThe() = assertEquals("chat", AppRoutes.goalFor("the chat"))
}
