package com.example.privateassistance.control

import com.example.privateassistance.assistant.GlobalNav
import com.example.privateassistance.assistant.ScrollDirection

/**
 * The primitive moves Zeno can make on another app. Elements must come from the latest
 * [snapshot]; a stale snapshot makes node actions fail rather than hit the wrong thing.
 * Blocking calls: use from a background thread.
 */
interface PhoneControl {
    /** The app the user is looking at (never Zeno's own overlay), or null if nothing readable is shown. */
    fun snapshot(): ScreenSnapshot?

    /** Taps [element], or its nearest clickable ancestor; falls back to a tap gesture at its centre. */
    fun click(snapshot: ScreenSnapshot, element: ScreenElement): Boolean

    /** Replaces the whole content of [field] with [text] and puts the cursor at the end. */
    fun setText(snapshot: ScreenSnapshot, field: ScreenElement, text: String): Boolean

    /** Presses the keyboard's action key (enter/search/send) for [field]. Needs Android 11+. */
    fun pressEnter(snapshot: ScreenSnapshot, field: ScreenElement): Boolean

    /** Scrolls the main scrollable area, falling back to a swipe gesture. */
    fun scroll(snapshot: ScreenSnapshot, direction: ScrollDirection): Boolean

    fun global(nav: GlobalNav): Boolean

    /** Waits briefly for the screen to settle after an action. */
    fun settle()
}
