package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekParserTest {

    private fun parse(text: String) = CommandParser.parse(text)

    @Test fun goToAppAndTellMe() =
        assertEquals(
            Command.Seek("airtel", "how much data is left"),
            parse("go to the airtel app and tell me how much data is left"),
        )

    @Test fun howMuchInApp() =
        assertEquals(
            Command.Seek("airtel", "how much data is left"),
            parse("how much data is left in airtel"),
        )

    @Test fun tellMeBalanceInApp() =
        assertEquals(
            Command.Seek("airtel", "tell me my data balance"),
            parse("tell me my data balance in the airtel app"),
        )

    @Test fun checkValidityInApp() =
        assertEquals(
            Command.Seek("whatsapp", "check my last seen"),
            parse("check my last seen in whatsapp"),
        )

    // Guards: knowledge questions and existing commands keep their meaning.
    @Test fun meaningOfLifeStaysUnknown() =
        assertTrue(parse("what is the meaning of life") is Command.Unknown)

    @Test fun weatherStaysUnknown() =
        assertTrue(parse("what is the weather today") is Command.Unknown)

    @Test fun showPhotosStaysOpenApp() =
        assertEquals(Command.OpenApp("photos"), parse("show photos"))

    @Test fun openChatInRedditStaysCompound() =
        assertTrue(parse("open chat in reddit") is Command.OpenInApp)

    @Test fun readMyMessagesStaysRead() =
        assertEquals(Command.ReadMessages(null, false, null), parse("read my messages"))

    @Test fun goHomeStaysGlobal() =
        assertEquals(Command.Global(GlobalNav.Home), parse("go home"))

    @Test fun bareHowMuchSeeksHere() =
        assertEquals(
            Command.Seek(null, "tell me how much data is left"),
            parse("tell me how much data is left"),
        )

    @Test fun bareCheckBalanceSeeksHere() =
        assertEquals(
            Command.Seek(null, "check my data balance"),
            parse("check my data balance"),
        )

    @Test fun jokeStaysUnknown() =
        assertTrue(parse("tell me a joke") is Command.Unknown)

    @Test fun findPhoneStaysUnknown() =
        assertTrue(parse("find my phone") is Command.Unknown)

    @Test fun weatherInCityStaysUnknown() =
        assertTrue(parse("what is the weather in pune") is Command.Unknown)

    @Test fun explicitWeatherAppStillSeeks() =
        assertEquals(Command.Seek("weather", "check weather"), parse("check weather in the weather app"))
}
