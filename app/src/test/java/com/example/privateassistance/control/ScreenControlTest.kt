package com.example.privateassistance.control

import com.example.privateassistance.assistant.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenControlTest {

    /** Builds elements in depth-first order, like the service does. */
    private class Screen(val app: String = "Settings") {
        val elements = mutableListOf<ScreenElement>()

        fun add(
            parent: Int = -1,
            top: Int,
            height: Int = 120,
            left: Int = 0,
            right: Int = 1080,
            text: String? = null,
            description: String? = null,
            hint: String? = null,
            viewId: String? = null,
            className: String = "TextView",
            clickable: Boolean = false,
            editable: Boolean = false,
            scrollable: Boolean = false,
            checkable: Boolean = false,
            checked: Boolean = false,
            focused: Boolean = false,
            enabled: Boolean = true,
            password: Boolean = false,
            showingHint: Boolean = false,
        ): Int {
            val depth = if (parent < 0) 0 else elements[parent].depth + 1
            elements += ScreenElement(
                index = elements.size, parent = parent, depth = depth, className = className,
                bounds = Box(left, top, right, top + height), text = text, description = description, hint = hint,
                viewId = viewId, clickable = clickable, editable = editable, scrollable = scrollable,
                checkable = checkable, checked = checked, focused = focused, enabled = enabled,
                password = password, showingHint = showingHint,
            )
            return elements.lastIndex
        }

        /** A tappable settings row: a clickable container with a title and an optional summary. */
        fun row(parent: Int, top: Int, title: String, summary: String? = null): Int {
            val row = add(parent, top, height = 160, className = "LinearLayout", clickable = true)
            add(row, top + 20, height = 60, text = title)
            summary?.let { add(row, top + 90, height = 50, text = it) }
            return row
        }

        fun snapshot() = ScreenSnapshot(1, "com.android.settings", app, null, 1080, 2400, elements.toList())
    }

    private fun settingsScreen(): ScreenSnapshot = Screen().apply {
        add(top = 100, height = 120, text = "Settings", className = "TextView")
        val list = add(top = 300, height = 2000, className = "RecyclerView", scrollable = true)
        row(list, 300, "Network & internet", "Mobile, Wi-Fi, hotspot")
        row(list, 460, "Connected devices", "Bluetooth, pairing")
        row(list, 620, "Wi-Fi calling")
        row(list, 780, "Apps")
        val toggleRow = row(list, 940, "Wi-Fi")
        add(toggleRow, 960, height = 80, left = 900, className = "Switch", checkable = true, checked = true)
    }.snapshot()

    // ---- Matching ----

    @Test fun tapFindsRowByTitle() {
        val snap = settingsScreen()
        val match = ScreenMatcher.find(snap, "network and internet") as ScreenMatch.Found
        assertEquals("Network & internet", snap.labelFor(match.element))
        assertTrue(match.element.clickable)
    }

    @Test fun spokenWifiPrefersExactRowOverLongerLabel() {
        val snap = settingsScreen()
        val match = ScreenMatcher.find(snap, "wifi") as ScreenMatch.Found
        assertEquals("Wi-Fi", snap.labelFor(match.element))
    }

    @Test fun summaryWordsReachTheirRow() {
        val snap = settingsScreen()
        val match = ScreenMatcher.find(snap, "bluetooth") as ScreenMatch.Found
        assertEquals("Connected devices", snap.labelFor(match.element))
    }

    @Test fun clickableBeatsPlainHeading() {
        val snap = Screen().apply {
            add(top = 100, text = "Apps", className = "TextView")
            row(-1, 400, "Apps")
        }.snapshot()
        val match = ScreenMatcher.find(snap, "apps") as ScreenMatch.Found
        assertTrue(match.element.clickable)
    }

    @Test fun unknownLabelListsWhatIsThere() {
        val match = ScreenMatcher.find(settingsScreen(), "display") as ScreenMatch.NotFound
        assertEquals(listOf("Network & internet", "Connected devices", "Wi-Fi calling", "Apps", "Wi-Fi"), match.visible)
    }

    private fun mailScreen(): ScreenSnapshot = Screen("Gmail").apply {
        val list = add(top = 200, height = 2000, className = "RecyclerView", scrollable = true)
        val first = add(list, 200, height = 300, className = "LinearLayout")
        add(first, 220, height = 60, text = "Mom: see you soon")
        add(first, 400, height = 80, left = 800, text = "Reply", className = "Button", clickable = true)
        val second = add(list, 520, height = 300, className = "LinearLayout")
        add(second, 540, height = 60, text = "Rahul: lunch?")
        add(second, 720, height = 80, left = 800, text = "Reply", className = "Button", clickable = true)
    }.snapshot()

    @Test fun identicalButtonsAreAmbiguousWithContext() {
        val match = ScreenMatcher.find(mailScreen(), "reply") as ScreenMatch.Ambiguous
        assertEquals(2, match.options.size)
        assertTrue(match.details[0]!!.startsWith("Mom: see you soon"))
        assertTrue(match.details[1]!!.startsWith("Rahul: lunch?"))
    }

    @Test fun ordinalPicksInReadingOrder() {
        val snap = mailScreen()
        val match = ScreenMatcher.find(snap, "reply", ordinal = 1) as ScreenMatch.Found
        assertEquals(720, match.element.bounds.top)
    }

    @Test fun ordinalBeyondWhatIsVisible() =
        assertEquals(ScreenMatch.OutOfRange(2), ScreenMatcher.find(mailScreen(), "reply", ordinal = 2))

    @Test fun firstResultIsTheFirstListItem() {
        val snap = Screen("YouTube").apply {
            add(top = 80, height = 120, description = "Search", className = "ImageButton", clickable = true)
            val list = add(top = 300, height = 2000, className = "RecyclerView", scrollable = true)
            val a = add(list, 300, height = 500, className = "FrameLayout", clickable = true)
            add(a, 700, height = 60, text = "Lofi beats to relax")
            add(a, 760, height = 40, description = "More options", className = "ImageButton", clickable = true)
            val b = add(list, 820, height = 500, className = "FrameLayout", clickable = true)
            add(b, 1220, height = 60, text = "Rain sounds")
        }.snapshot()
        val first = ScreenMatcher.find(snap, "result", ordinal = 0) as ScreenMatch.Found
        assertEquals("Lofi beats to relax", snap.labelFor(first.element))
        val last = ScreenMatcher.find(snap, "video", ordinal = -1) as ScreenMatch.Found
        assertEquals("Rain sounds", snap.labelFor(last.element))
    }

    @Test fun iconFoundByDescription() {
        val snap = Screen("WhatsApp").apply {
            add(top = 2200, height = 120, left = 950, description = "Send", viewId = "send", className = "ImageButton", clickable = true)
        }.snapshot()
        assertTrue(ScreenMatcher.find(snap, "send") is ScreenMatch.Found)
    }

    @Test fun locateFollowsAnElementThatMoved() {
        val before = settingsScreen()
        val target = (ScreenMatcher.find(before, "apps") as ScreenMatch.Found).element
        val ref = ElementRef.of(before, target)
        val after = Screen().apply {
            val list = add(top = 300, height = 2000, className = "RecyclerView", scrollable = true)
            row(list, 300, "Connected devices")
            row(list, 460, "Apps")
        }.snapshot()
        assertEquals(460, ScreenMatcher.locate(after, ref)!!.bounds.top)
    }

    @Test fun locateGivesUpWhenItIsGone() {
        val before = settingsScreen()
        val ref = ElementRef.of(before, (ScreenMatcher.find(before, "apps") as ScreenMatch.Found).element)
        val after = Screen().apply { row(-1, 300, "Battery") }.snapshot()
        assertNull(ScreenMatcher.locate(after, ref))
    }

    @Test fun searchFieldDetected() {
        val snap = Screen().apply {
            add(top = 100, hint = "Search settings", text = "Search settings", className = "EditText", editable = true, clickable = true, showingHint = true)
        }.snapshot()
        assertTrue(ScreenMatcher.isSearchField(snap, snap.elements[0]))
    }

    @Test fun namedFieldFound() {
        val snap = Screen().apply {
            add(top = 100, hint = "To", className = "EditText", editable = true)
            add(top = 300, hint = "Subject", className = "EditText", editable = true)
        }.snapshot()
        assertEquals("Subject", ScreenMatcher.findField(snap, "subject")!!.hint)
    }

    // ---- Risky actions ----

    @Test fun sendIsRisky() = assertTrue(RiskyActions.isRisky("Send"))

    @Test fun riskyFromViewId() = assertTrue(RiskyActions.isRisky(null, "send_button"))

    @Test fun riskyFromCamelCaseId() = assertTrue(RiskyActions.isRisky("fabDeleteItem"))

    @Test fun signOutIsRisky() = assertTrue(RiskyActions.isRisky("Sign out"))

    @Test fun payIsRisky() = assertTrue(RiskyActions.isRisky("Proceed to pay ₹499"))

    @Test fun ordinaryRowIsNotRisky() = assertFalse(RiskyActions.isRisky("Network & internet"))

    @Test fun wordsInsideOtherWordsDoNotCount() = assertFalse(RiskyActions.isRisky("Facebook"))

    @Test fun pluralTabIsNotRisky() = assertFalse(RiskyActions.isRisky("Posts"))

    @Test fun sendingVerb() = assertEquals("send", RiskyActions.sendingVerb("Send message"))

    @Test fun riskyTapAlwaysConfirms() {
        val ref = ElementRef("Send", null, "ImageButton", Box(0, 0, 10, 10))
        assertTrue(Action.Tap("Send", ref, risky = true).alwaysConfirm)
        assertFalse(Action.Tap("Apps", ref).alwaysConfirm)
    }

    @Test fun tapsShareOneMeaning() {
        val ref = ElementRef("x", null, "View", Box(0, 0, 10, 10))
        assertEquals(Action.Tap("Apps", ref).trustKey, Action.Tap("Battery", ref).trustKey)
    }

    @Test fun screenActionsAreNotLearnableAsPhrases() {
        val ref = ElementRef("x", null, "View", Box(0, 0, 10, 10))
        assertFalse(Action.Tap("Apps", ref).learnable)
        assertFalse(Action.TypeText("hi", false, ref, "the text box").learnable)
        assertTrue(Action.Scroll(com.example.privateassistance.assistant.ScrollDirection.Down).learnable)
    }

    // ---- Reading ----

    @Test fun summaryCountsEachRowOnceAndReadsToggles() {
        val items = ScreenReader.items(settingsScreen())
        assertEquals(listOf("Settings", "Network & internet", "Connected devices", "Wi-Fi calling", "Apps", "Wi-Fi, on"), items)
    }

    @Test fun spokenSummaryIsShort() {
        val summary = ScreenReader.summarize(settingsScreen())
        assertEquals(
            "You're in Settings. I can see Network and internet, Connected devices, Wi-Fi calling, Apps and Wi-Fi, on.",
            summary.speech,
        )
    }

    @Test fun repeatedTextIsReadOnce() {
        val snap = Screen("Settings").apply {
            add(top = 100, description = "Charging. The current battery level is 94%", className = "FrameLayout")
            add(top = 100, text = "94 %")
            add(top = 160, text = "Charging")
            add(top = 300, text = "Battery Saver settings")
        }.snapshot()
        assertEquals(listOf("Charging. The current battery level is 94%", "Battery Saver settings"), ScreenReader.items(snap))
    }

    @Test fun passwordsAreNeverRead() {
        val snap = Screen("Bank").apply {
            add(top = 100, hint = "Username", text = "himanshu", className = "EditText", editable = true)
            add(top = 300, hint = "Password", className = "EditText", editable = true, password = true)
        }.snapshot()
        val items = ScreenReader.items(snap)
        assertEquals(listOf("Username box with “himanshu”", "password field"), items)
        assertNull(snap.elements[1].typedText)
    }

    @Test fun readBackPrefersTheFocusedField() {
        val snap = Screen("WhatsApp").apply {
            add(top = 100, hint = "Search", text = "mom", className = "EditText", editable = true)
            add(top = 2200, hint = "Message", text = "On my way!", className = "EditText", editable = true, focused = true)
            add(top = 2200, left = 950, description = "Send", className = "ImageButton", clickable = true)
        }.snapshot()
        assertEquals("On my way!", ScreenReader.readBack(snap, snap.elements[2]))
    }

    @Test fun readBackIgnoresPlaceholders() {
        val snap = Screen("WhatsApp").apply {
            add(top = 2200, hint = "Message", text = "Message", className = "EditText", editable = true, showingHint = true)
            add(top = 2200, left = 950, description = "Send", className = "ImageButton", clickable = true)
        }.snapshot()
        assertNull(ScreenReader.readBack(snap, snap.elements[1]))
    }

    @Test fun locateRefusesBlankLabelWithoutViewId() {
        val snap = Screen().apply {
            add(top = 100, height = 80, className = "ImageButton", clickable = true)
        }.snapshot()
        val ref = ElementRef("", null, "ImageButton", Box(0, 100, 1080, 180))
        assertNull(ScreenMatcher.locate(snap, ref))
    }

    @Test fun describeIsCompactForPlanners() {
        val text = settingsScreen().describe()
        assertTrue(text.startsWith("app=Settings\n"))
        assertTrue(text.contains("\"Wi-Fi\""))
        assertTrue(text.contains("[tap]"))
    }

    @Test fun locateRefusesViewIdWhenLabelChangedMeaning() {
        val before = Screen().apply {
            add(top = 100, text = "Cancel", viewId = "primary_btn", className = "Button", clickable = true)
        }.snapshot()
        val ref = ElementRef.of(before, before.elements[0])
        val after = Screen().apply {
            add(top = 100, text = "Delete", viewId = "primary_btn", className = "Button", clickable = true)
        }.snapshot()
        assertNull(ScreenMatcher.locate(after, ref))
    }

    @Test fun realLabelBeatsGenericListFallbackWithoutOrdinal() {
        val snap = Screen("Reddit").apply {
            add(top = 100, height = 100, text = "Create Post", className = "Button", clickable = true)
            val list = add(top = 300, height = 2000, className = "RecyclerView", scrollable = true)
            row(list, 320, "First feed story")
        }.snapshot()
        val match = ScreenMatcher.find(snap, "post") as ScreenMatch.Found
        assertEquals("Create Post", snap.labelFor(match.element))
    }
}
