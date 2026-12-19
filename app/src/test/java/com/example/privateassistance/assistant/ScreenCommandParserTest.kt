package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenCommandParserTest {

    private fun parse(text: String) = CommandParser.parse(text)

    @Test fun tap() = assertEquals(Command.Tap("network and internet"), parse("Tap Network and internet"))

    @Test fun misheardTabIsTap() = assertEquals(Command.Tap("battery"), parse("Tab battery"))

    @Test fun misheardTabOnIsTap() = assertEquals(Command.Tap("settings"), parse("tab on settings"))

    @Test fun tapKeepsHyphenatedWords() = assertEquals(Command.Tap("wi fi"), parse("tap Wi-Fi"))

    @Test fun clickOn() = assertEquals(Command.Tap("history"), parse("click on history"))

    @Test fun selectPolite() = assertEquals(Command.Tap("battery"), parse("can you please select battery"))

    @Test fun tapOrdinal() = assertEquals(Command.Tap("reply", 1), parse("tap the second reply"))

    @Test fun firstResult() = assertEquals(Command.Tap("result", 0), parse("tap on the first result"))

    @Test fun lastItem() = assertEquals(Command.Tap("video", -1), parse("tap the last video"))

    @Test fun numberedItem() = assertEquals(Command.Tap("result", 2), parse("tap result number 3"))

    @Test fun tapStripsButtonWord() = assertEquals(Command.Tap("send"), parse("press the send button"))

    @Test fun pressSearchIsATap() = assertEquals(Command.Tap("search"), parse("press search"))

    @Test fun clickAPhotoStillTakesAPhoto() = assertEquals(Command.TakePhoto, parse("click a photo"))

    @Test fun pressVolumeUpStillChangesVolume() = assertEquals(Command.Volume(VolumeAction.Up), parse("press volume up"))

    @Test fun typeKeepsCase() = assertEquals(Command.TypeText("Hello World"), parse("type Hello World"))

    @Test fun writeKeepsApostrophes() = assertEquals(Command.TypeText("I'll be late"), parse("Zeno, write I'll be late"))

    @Test fun typeIn() = assertEquals(Command.TypeText("pune"), parse("type in pune"))

    @Test fun typeIntoNamedField() =
        assertEquals(Command.TypeText("pizza", field = "search"), parse("type pizza in the search box"))

    @Test fun typeDropsPolitenessAtTheEnd() = assertEquals(Command.TypeText("good night"), parse("type good night please"))

    @Test fun replaceText() =
        assertEquals(Command.TypeText("see you at 5", replace = true), parse("change the text to see you at 5"))

    @Test fun writeAMessageStaysAMessage() =
        assertEquals(Command.Message("mom", "hi"), parse("write a message to mom saying hi"))

    @Test fun clearText() = assertEquals(Command.ClearText, parse("clear the text"))

    @Test fun clearSearch() = assertEquals(Command.ClearText, parse("clear the search box"))

    @Test fun pressEnter() = assertEquals(Command.PressKey(EditorKey.Enter), parse("press enter"))

    @Test fun searchKey() = assertEquals(Command.PressKey(EditorKey.Search), parse("hit the search key"))

    @Test fun sendOnKeyboard() = assertEquals(Command.PressKey(EditorKey.Send), parse("press send on the keyboard"))

    @Test fun scrollDown() = assertEquals(Command.Scroll(ScrollDirection.Down), parse("scroll down"))

    @Test fun scrollUpABit() = assertEquals(Command.Scroll(ScrollDirection.Up), parse("scroll up a bit"))

    @Test fun swipeLeftShowsWhatIsOnTheRight() = assertEquals(Command.Scroll(ScrollDirection.Right), parse("swipe left"))

    @Test fun swipeUpScrollsDown() = assertEquals(Command.Scroll(ScrollDirection.Down), parse("swipe up"))

    @Test fun goBack() = assertEquals(Command.Global(GlobalNav.Back), parse("go back"))

    @Test fun back() = assertEquals(Command.Global(GlobalNav.Back), parse("back"))

    @Test fun goHome() = assertEquals(Command.Global(GlobalNav.Home), parse("go home"))

    @Test fun goBackHome() = assertEquals(Command.Global(GlobalNav.Home), parse("go back home"))

    @Test fun homeScreen() = assertEquals(Command.Global(GlobalNav.Home), parse("go to the home screen"))

    @Test fun recents() = assertEquals(Command.Global(GlobalNav.Recents), parse("show recent apps"))

    @Test fun notifications() = assertEquals(Command.Global(GlobalNav.Notifications), parse("open notifications"))

    @Test fun quickSettings() = assertEquals(Command.Global(GlobalNav.QuickSettings), parse("open quick settings"))

    @Test fun controlCentre() = assertEquals(Command.Global(GlobalNav.QuickSettings), parse("open control center"))

    @Test fun lock() = assertEquals(Command.Global(GlobalNav.LockScreen), parse("lock the screen"))

    @Test fun readScreen() = assertEquals(Command.ReadScreen, parse("read the screen"))

    @Test fun whatsOnScreen() = assertEquals(Command.ReadScreen, parse("What's on the screen?"))

    @Test fun stop() = assertEquals(Command.Stop, parse("stop"))

    @Test fun thatsAll() = assertEquals(Command.Stop, parse("that's all, thanks"))

    @Test fun isStop() = assertTrue(CommandParser.isStop("I'm done"))

    @Test fun cancelOnlyCancelsTheQuestion() = assertFalse(CommandParser.isStop("cancel"))

    // Existing commands must keep their meaning.

    @Test fun openAppStaysOpenApp() = assertEquals(Command.OpenApp("whatsapp"), parse("open WhatsApp"))

    @Test fun showAppStaysOpenApp() = assertEquals(Command.OpenApp("photos"), parse("show photos"))

    @Test fun wifiStaysSettings() = assertEquals(Command.OpenSettings(SettingsPanel.WiFi), parse("turn on wifi"))

    @Test fun settingsStaysSettings() = assertEquals(Command.OpenSettings(SettingsPanel.Settings), parse("open settings"))

    @Test fun takeMeHomeStaysDirections() = assertEquals(Command.Navigate("home"), parse("take me home"))

    @Test fun setAlarmIsNotReplaceText() = assertEquals(Command.SetAlarm(7, 0, Meridiem.AM), parse("set an alarm for 7 am"))

    @Test fun textMomStaysMessage() = assertEquals(Command.Message("mom", "hello"), parse("text mom saying hello"))

    @Test fun meaningOfLifeStaysUnknown() = assertTrue(parse("what is the meaning of life") is Command.Unknown)
}
