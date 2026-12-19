package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {

    private fun parse(text: String) = CommandParser.parse(text)

    @Test fun alarmWithMeridiemFromRecognizer() =
        assertEquals(Command.SetAlarm(7, 0, Meridiem.AM), parse("Set an alarm for 7:00 a.m."))

    @Test fun alarmWithDayPart() =
        assertEquals(Command.SetAlarm(7, 0, Meridiem.AM), parse("set an alarm for 7:00 in the morning"))

    @Test fun alarmSpokenWords() =
        assertEquals(Command.SetAlarm(6, 30, Meridiem.PM), parse("wake me up at six thirty pm"))

    @Test fun alarmWithoutMeridiem() =
        assertEquals(Command.SetAlarm(5, 45, null), parse("hey zeno set alarm 5:45"))

    @Test fun alarmTwentyFourHour() =
        assertEquals(Command.SetAlarm(18, 15, null), parse("alarm at 18:15"))

    @Test fun alarmWithoutTime() =
        assertEquals(Command.SetAlarm(null, 0, null), parse("set an alarm"))

    @Test fun alarmTonight() =
        assertEquals(Command.SetAlarm(10, 0, Meridiem.PM), parse("set an alarm for 10 tonight"))

    @Test fun timerMinutes() = assertEquals(Command.SetTimer(300), parse("set a timer for 5 minutes"))

    @Test fun timerCompound() = assertEquals(Command.SetTimer(5400), parse("timer for 1 hour 30 minutes"))

    @Test fun timerWords() = assertEquals(Command.SetTimer(90), parse("start a timer for one minute and thirty seconds"))

    @Test fun timerHalfHour() = assertEquals(Command.SetTimer(1800), parse("set a timer for half an hour"))

    @Test fun timerAnHour() = assertEquals(Command.SetTimer(3600), parse("set a timer for an hour"))

    @Test fun timerNoDuration() = assertEquals(Command.SetTimer(null), parse("set a timer"))

    @Test fun callName() = assertEquals(Command.Call("mom"), parse("Call Mom"))

    @Test fun callNamePolite() = assertEquals(Command.Call("rahul sharma"), parse("can you please call Rahul Sharma"))

    @Test fun callNumber() = assertEquals(Command.Call("9876543210"), parse("call 98765 43210"))

    @Test fun callStripsDevice() = assertEquals(Command.Call("mom"), parse("call mom on her mobile"))

    @Test fun callWhatsappIsNotAPhoneCall() = assertTrue(parse("call mom on whatsapp") !is Command.Call)

    @Test fun messageWithBody() =
        assertEquals(Command.Message("mom", "i'll be late"), parse("text mom saying I'll be late"))

    @Test fun messageToWithBody() =
        assertEquals(Command.Message("rahul", "i am on my way"), parse("send a message to Rahul that I am on my way"))

    @Test fun messageNoBody() = assertEquals(Command.Message("dad", null), parse("message dad"))

    @Test fun flashlightOn() = assertEquals(Command.Flashlight(Toggle.On), parse("turn on the flashlight"))

    @Test fun torchOff() = assertEquals(Command.Flashlight(Toggle.Off), parse("switch off torch"))

    @Test fun flashlightToggle() = assertEquals(Command.Flashlight(Toggle.Flip), parse("flashlight"))

    @Test fun volumeUp() = assertEquals(Command.Volume(VolumeAction.Up), parse("turn the volume up"))

    @Test fun volumePercent() = assertEquals(Command.Volume(VolumeAction.Set, 40), parse("set volume to 40%"))

    @Test fun volumePercentWord() = assertEquals(Command.Volume(VolumeAction.Set, 70), parse("volume 70 percent"))

    @Test fun mute() = assertEquals(Command.Volume(VolumeAction.Mute), parse("mute"))

    @Test fun louder() = assertEquals(Command.Volume(VolumeAction.Up), parse("louder"))

    @Test fun openCamera() = assertEquals(Command.OpenApp("camera"), parse("open camera"))

    @Test fun openWhatsapp() = assertEquals(Command.OpenApp("whatsapp"), parse("Open WhatsApp"))

    @Test fun launchApp() = assertEquals(Command.OpenApp("google maps"), parse("launch the google maps app"))

    @Test fun takeSelfie() = assertEquals(Command.TakePhoto, parse("take a selfie"))

    @Test fun recordVideo() = assertEquals(Command.RecordVideo, parse("record a video"))

    @Test fun wifi() = assertEquals(Command.OpenSettings(SettingsPanel.WiFi), parse("turn on wifi"))

    @Test fun wifiHyphen() = assertEquals(Command.OpenSettings(SettingsPanel.WiFi), parse("open Wi-Fi settings"))

    @Test fun bluetooth() = assertEquals(Command.OpenSettings(SettingsPanel.Bluetooth), parse("switch off bluetooth"))

    @Test fun settings() = assertEquals(Command.OpenSettings(SettingsPanel.Settings), parse("open settings"))

    @Test fun batterySaverIsSettings() = assertEquals(Command.OpenSettings(SettingsPanel.Battery), parse("turn on battery saver"))

    @Test fun time() = assertEquals(Command.TellTime, parse("What time is it?"))

    @Test fun timeAlt() = assertEquals(Command.TellTime, parse("what's the time"))

    @Test fun date() = assertEquals(Command.TellDate, parse("what's the date today"))

    @Test fun day() = assertEquals(Command.TellDate, parse("what day is it"))

    @Test fun battery() = assertEquals(Command.TellBattery, parse("how much battery do I have"))

    @Test fun navigate() = assertEquals(Command.Navigate("pune railway station"), parse("navigate to Pune railway station"))

    @Test fun search() = assertEquals(Command.WebSearch("best biryani near me"), parse("search for best biryani near me"))

    @Test fun play() = assertEquals(Command.PlayMedia("arijit singh songs"), parse("play arijit singh songs"))

    @Test fun help() = assertEquals(Command.Help, parse("what can you do"))

    @Test fun unknownStaysUnknown() = assertTrue(parse("what is the meaning of life") is Command.Unknown)

    @Test fun weatherIsUnknownNotGuessed() = assertTrue(parse("what is the weather today") is Command.Unknown)

    @Test fun answerYes() = assertEquals(Answer.Yes, CommandParser.parseAnswer("Yes, call her"))

    @Test fun answerNo() = assertEquals(Answer.No, CommandParser.parseAnswer("no that's wrong"))

    @Test fun answerOrdinal() = assertEquals(Answer.Pick(1), CommandParser.parseAnswer("the second one"))

    @Test fun answerBareCardinal() = assertEquals(Answer.Pick(0), CommandParser.parseAnswer("one"))

    @Test fun answerNumberPrefix() = assertEquals(Answer.Pick(2), CommandParser.parseAnswer("number 3"))

    @Test fun answerThisOneIsNotAPick() = assertTrue(CommandParser.parseAnswer("this one") !is Answer.Pick)

    @Test fun answerOther() = assertTrue(CommandParser.parseAnswer("rahul from office") is Answer.Other)

    @Test fun chatForIsMessage() = assertEquals(Command.Message("rahul", null), CommandParser.parse("open chat for rahul"))

    @Test fun chatInAppIsCompound() = assertTrue(CommandParser.parse("open chat in reddit") is Command.OpenInApp)

    @Test fun chatSectionInRedditIsCompound() = assertTrue(CommandParser.parse("open chat section which is in reddit") is Command.OpenInApp)

    @Test fun sleepModeIsSleep() = assertTrue(CommandParser.parse("sleep mode") is Command.Sleep)

    @Test fun goToSleepIsSleep() = assertTrue(CommandParser.parse("go to sleep") is Command.Sleep)

    @Test fun typeGoToSleepIsNotSleep() =
        assertEquals(Command.TypeText("go to sleep"), parse("type go to sleep"))

    @Test fun tapSleepModeIsNotSleep() =
        assertEquals(Command.Tap("sleep mode"), parse("tap sleep mode"))

    @Test fun timerOneAndAHalfHours() =
        assertEquals(Command.SetTimer(5400), parse("set a timer for one and a half hours"))

    @Test fun timerSeventySecondsAndEightyMinutes() {
        assertEquals(Command.SetTimer(70), parse("set a timer for seventy seconds"))
        assertEquals(Command.SetTimer(4800), parse("set a timer for eighty minutes"))
    }

    @Test fun bareCallDoesNotConfirmGeneralActions() =
        assertTrue(CommandParser.parseAnswer("call") is Answer.Other)

    @Test fun alarmSpokenOhMinutes() {
        assertEquals(Command.SetAlarm(6, 5, Meridiem.AM), parse("set an alarm for six oh five am"))
        assertEquals(Command.SetAlarm(12, 8, Meridiem.PM), parse("alarm at 12 oh 8 pm"))
    }
}
