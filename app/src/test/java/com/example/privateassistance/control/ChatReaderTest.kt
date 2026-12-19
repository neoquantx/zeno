package com.example.privateassistance.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReaderTest {

    private fun text(index: Int, top: Int, label: String) = ScreenElement(
        index = index,
        parent = -1,
        depth = 2,
        className = "TextView",
        bounds = Box(40, top, 1040, top + 100),
        text = label,
        clickable = false,
    )

    private fun chatSnapshot() = ScreenSnapshot(
        id = 1,
        packageName = "com.whatsapp",
        appLabel = "WhatsApp",
        windowTitle = "Mom",
        screenWidth = 1080,
        screenHeight = 2400,
        elements = listOf(
            text(0, 60, "Back"),
            text(1, 90, "Mom"),
            text(2, 400, "see you at 5"),
            text(3, 600, "call me when free"),
            ScreenElement(
                index = 4,
                parent = -1,
                depth = 2,
                className = "EditText",
                bounds = Box(40, 2200, 900, 2320),
                hint = "Message",
                clickable = false,
                editable = true,
            ),
            text(5, 2200, "Send"),
        ),
    )

    @Test fun extractsOnlyMessageTexts() {
        assertEquals(listOf("see you at 5", "call me when free"), ChatReader.extractMessages(chatSnapshot()))
    }

    @Test fun summaryNamesWhoAndQuotesMessages() {
        val summary = ChatReader.summarize("Mom", listOf("see you at 5", "call me when free"))
        assertTrue(summary.reply.contains("Mom"))
        assertTrue(summary.reply.contains("see you at 5"))
        assertTrue(summary.speech.contains("Mom"))
    }

    @Test fun filtersTimestampsDividersAndBanners() {
        val snap = chatSnapshot().copy(
            elements = listOf(
                text(0, 60, "Back"),
                text(1, 300, "Yesterday"),
                text(2, 360, "Messages and calls are end-to-end encrypted. Only people in this chat can read them."),
                text(3, 440, "2 unread messages"),
                text(4, 520, "see you at 5"),
                text(5, 580, "5:02 pm"),
            ),
        )
        assertEquals(listOf("see you at 5"), ChatReader.extractMessages(snap))
    }
}
