package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reported bug: "open chat of X" was eaten by app search ("no app found"). Chats are never apps. */
class WhatsAppParserTest {

    private fun parse(text: String) = CommandParser.parse(text)

    @Test fun chatOfIsChatNotApp() =
        assertEquals(Command.Message("rahul", null), parse("open chat of rahul"))

    @Test fun chatForIsChat() =
        assertEquals(Command.Message("rahul", null), parse("open chat for rahul"))

    @Test fun chatWithIsChat() =
        assertEquals(Command.Message("rahul", null), parse("chat with rahul"))

    @Test fun openNameChatIsChat() =
        assertEquals(Command.Message("rahul", null), parse("open rahul chat"))

    @Test fun possessiveChatIsChat() =
        assertEquals(Command.Message("mom", null), parse("mom's chat"))

    @Test fun conversationWordIsChat() =
        assertEquals(Command.Message("mom", null), parse("open conversation with mom"))

    @Test fun whatsappHintRoutesToWhatsApp() =
        assertEquals(Command.Message("rahul", null, MessageVia.WhatsApp), parse("open chat for rahul on whatsapp"))

    @Test fun whatsappPrefixChat() =
        assertEquals(Command.Message("mom", null, MessageVia.WhatsApp), parse("open whatsapp chat with mom"))

    @Test fun splitNameStillWhatsApp() =
        assertEquals(Command.Message("mom", null, MessageVia.WhatsApp), parse("open chat with mom on what's app"))

    @Test fun bareWhatsappNameIsChat() =
        assertEquals(Command.Message("mom", null, MessageVia.WhatsApp), parse("whatsapp mom"))

    @Test fun messageOnWhatsapp() =
        assertEquals(Command.Message("mom", "hi", MessageVia.WhatsApp), parse("message mom on whatsapp saying hi"))

    @Test fun whatsappCallOpensChatNotPhoneCall() {
        val command = parse("call mom on whatsapp")
        assertTrue(command is Command.Message && command.via == MessageVia.WhatsApp)
    }

    @Test fun bareOpenChatAsksWhoInsteadOfAppSearch() =
        assertEquals(Command.Message("", null), parse("open chat"))

    @Test fun readUnreadMessages() =
        assertEquals(Command.ReadMessages(null, true, null), parse("read my unread messages"))

    @Test fun readLatestWhatsAppMessages() =
        assertEquals(Command.ReadMessages(null, true, MessageVia.WhatsApp), parse("read my latest whatsapp messages"))

    @Test fun readMessagesFromName() =
        assertEquals(Command.ReadMessages("mom", false, null), parse("read messages from mom"))

    @Test fun readPossessiveMessages() =
        assertEquals(Command.ReadMessages("mom", false, null), parse("read mom's messages"))

    @Test fun whatDidNameSay() =
        assertEquals(Command.ReadMessages("mom", false, null), parse("what did mom say"))

    @Test fun anyNewMessages() =
        assertEquals(Command.ReadMessages(null, true, null), parse("any new messages"))

    @Test fun readScreenStillReadsScreen() =
        assertEquals(Command.ReadScreen, parse("read the screen"))

    // In-app navigation still belongs to apps, not chats.
    @Test fun chatInAppStaysCompound() =
        assertTrue(parse("open chat in reddit") is Command.OpenInApp)

    @Test fun plainOpenAppUnaffected() =
        assertEquals(Command.OpenApp("whatsapp"), parse("open whatsapp"))

    @Test fun smsMessageUnaffected() =
        assertEquals(Command.Message("mom", "hi"), parse("text mom saying hi"))

    @Test fun openRedditOrTelegramChatIsNotContactMessage() {
        assertEquals(Command.OpenApp("reddit chat"), parse("open reddit chat"))
        assertEquals(Command.OpenApp("telegram chat"), parse("open telegram chat"))
    }

    @Test fun readBareWhatsappForms() {
        assertEquals(Command.ReadMessages(null, false, MessageVia.WhatsApp), parse("read my whatsapp"))
        assertEquals(Command.ReadMessages(null, true, MessageVia.WhatsApp), parse("read latest whatsapp"))
        assertEquals(Command.ReadMessages("mom", false, MessageVia.WhatsApp), parse("read mom's whatsapp"))
        assertEquals(Command.ReadMessages("mom", false, MessageVia.WhatsApp), parse("read whatsapp from mom"))
        assertEquals(Command.OpenApp("whatsapp"), parse("show whatsapp"))
    }
}
