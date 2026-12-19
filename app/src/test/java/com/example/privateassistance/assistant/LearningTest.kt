package com.example.privateassistance.assistant

import com.example.privateassistance.data.LearnedActionsRepository
import com.example.privateassistance.data.TaughtPhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LearningTest {

    @Test fun meridiemAm() = assertEquals(Meridiem.AM, CommandParser.parseMeridiem("a.m."))

    @Test fun meridiemMorning() = assertEquals(Meridiem.AM, CommandParser.parseMeridiem("in the morning"))

    @Test fun meridiemPm() = assertEquals(Meridiem.PM, CommandParser.parseMeridiem("PM please"))

    @Test fun meridiemEvening() = assertEquals(Meridiem.PM, CommandParser.parseMeridiem("evening"))

    @Test fun meridiemMissing() = assertNull(CommandParser.parseMeridiem("yes"))

    @Test fun samePhrasingsShareMeaning() = assertEquals(
        Action.Flash(Toggle.On).trustKey,
        Action.Flash((CommandParser.parse("switch on the torch") as Command.Flashlight).state).trustKey,
    )

    @Test fun onAndOffAreDifferentMeanings() =
        assertNotEquals(Action.Flash(Toggle.On).trustKey, Action.Flash(Toggle.Off).trustKey)

    @Test fun appMeaningIsThePackage() = assertEquals(
        "app:com.instagram.android",
        Action.LaunchApp(AppEntry("Instagram", "com.instagram.android", "x")).trustKey,
    )

    @Test fun alarmsArePerTime() = assertNotEquals(
        Action.Alarm(7, 0, "7:00 AM").trustKey, Action.Alarm(19, 30, "7:30 PM").trustKey)

    @Test fun alarmsSameTimeShareKey() = assertEquals(
        Action.Alarm(7, 0, "7:00 AM").trustKey, Action.Alarm(7, 0, "7:00").trustKey)

    @Test fun timersArePerDuration() = assertNotEquals(
        Action.Timer(300).trustKey, Action.Timer(600).trustKey)

    @Test fun navigateIsPerDestination() = assertNotEquals(
        Action.Navigate("Pune").trustKey, Action.Navigate("Mumbai").trustKey)

    @Test fun searchIsPerQuery() = assertNotEquals(
        Action.Search("pune weather").trustKey, Action.Search("mumbai weather").trustKey)

    @Test fun playIsPerQuery() = assertNotEquals(
        Action.Play("arijit").trustKey, Action.Play("atif").trustKey)

    @Test fun callsAreTrustedPerNumber() = assertNotEquals(
        Action.CallNumber("Mom", "+919876543210").trustKey,
        Action.CallNumber("Dad", "+919812345678").trustKey,
    )

    @Test fun callsDifferByCountryCode() = assertNotEquals(
        Action.CallNumber("Mom", "+919876543210").trustKey,
        Action.CallNumber("Mom", "+155512345678").trustKey,
    )

    @Test fun callTrustIgnoresFormatting() = assertEquals(
        Action.CallNumber("Mom", "+91 98765 43210").trustKey,
        Action.CallNumber("Mom", "+9198765_43210".replace("_","")).trustKey,
    )

    @Test fun nonLearnableThrowsOnSerialize() {
        val tap = Action.Tap("OK", com.example.privateassistance.control.ElementRef("OK", null, "Button", com.example.privateassistance.control.Box(0, 0, 10, 10)), false, null)
        try { Action.toJson(tap); org.junit.Assert.fail("should throw") } catch (e: IllegalArgumentException) { }
        val readChat = Action.ReadChatScreen("Mom")
        org.junit.Assert.assertFalse(readChat.learnable)
        try { Action.toJson(readChat); org.junit.Assert.fail("should throw") } catch (e: IllegalArgumentException) { }
    }

    @Test fun genericMemoryLabels() {
        assertEquals("Set alarms", Action.Alarm(7, 0, "7:00 AM").trustLabel)
        assertEquals("Turn the flashlight on", Action.Flash(Toggle.On).trustLabel)
        assertEquals("Set the volume to a level", Action.Volume(VolumeAction.Set, 40).trustLabel)
    }

    @Test fun describeAsksNaturally() =
        assertEquals("Open Instagram", Action.LaunchApp(AppEntry("Instagram", "com.instagram.android", "x")).describe())

    @Test fun taughtPhraseMatchesWithFillerWords() {
        val action = Action.Flash(Toggle.On)
        val stored = NameMatcher.normalize(CommandParser.normalize("Hey Zeno, beam me up please"))
        val phrases = listOf(TaughtPhrase(stored, action, 1L))
        assertEquals(action, LearnedActionsRepository.matchPhrase(phrases, "beam me up"))
        assertEquals(action, LearnedActionsRepository.matchPhrase(phrases, "Hey Zeno beam me up please"))
        assertNull(LearnedActionsRepository.matchPhrase(phrases, "Hey Zeno"))
    }
}
