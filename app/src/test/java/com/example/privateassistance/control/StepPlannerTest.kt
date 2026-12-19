package com.example.privateassistance.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepPlannerTest {

    @Test fun nothingVisibleStartsNowhere() = assertNull(StepPlanner.startIndex(listOf(false, false)))

    @Test fun firstVisibleStartsThere() = assertEquals(0, StepPlanner.startIndex(listOf(true, false)))

    @Test fun laterVisibleSkipsEarlier() = assertEquals(1, StepPlanner.startIndex(listOf(false, true)))

    @Test fun lastVisibleWins() = assertEquals(1, StepPlanner.startIndex(listOf(true, true)))

    @Test fun strictMatchRefusesFirstListItemFallback() {
        // A Reddit-style home: no inbox/chat labels, but tappable rows exist.
        val snap = Screen("Reddit").apply {
            val list = add(top = 300, height = 2000, className = "RecyclerView", scrollable = true)
            row(list, 400, "r/pics: cute dog")
            row(list, 560, "r/news: headlines")
        }.snapshot()
        // Single taps fall back to the first row for generic words ("chat")...
        assertTrue(ScreenMatcher.find(snap, "chat") is ScreenMatch.Found)
        // ...but plans must report it missing instead of tapping the wrong row.
        assertTrue(ScreenMatcher.find(snap, "chat", allowGenericFallback = false) is ScreenMatch.NotFound)
        assertTrue(ScreenMatcher.find(snap, "inbox", allowGenericFallback = false) is ScreenMatch.NotFound)
    }

    @Test fun strictMatchStillFindsRealLabels() {
        val snap = Screen("Reddit").apply {
            add(top = 2200, height = 120, description = "Inbox", className = "ImageButton", clickable = true)
        }.snapshot()
        assertTrue(StepPlanner.isOnScreen(snap, "inbox"))
    }

    /** Builds elements in depth-first order, like the service does. Depths nest under parents. */
    private class Builder(val app: String) {
        private val elements = mutableListOf<ScreenElement>()

        fun add(
            parent: Int = -1,
            top: Int,
            height: Int = 120,
            left: Int = 40,
            text: String? = null,
            description: String? = null,
            className: String = "TextView",
            clickable: Boolean = false,
            scrollable: Boolean = false,
        ): Int {
            val depth = if (parent < 0) 1 else elements[parent].depth + 1
            elements += ScreenElement(
                index = elements.size,
                parent = parent,
                depth = depth,
                className = className,
                bounds = Box(left, top, left + 1000, top + height),
                text = text,
                description = description,
                clickable = clickable,
                scrollable = scrollable,
            )
            return elements.lastIndex
        }

        /** A tappable row: a clickable container with a title inside it. */
        fun row(parent: Int, top: Int, title: String) {
            val card = add(parent, top, height = 140, className = "FrameLayout", clickable = true)
            add(card, top, height = 60, text = title)
        }

        fun snapshot() = ScreenSnapshot(1, "com.reddit.frontpage", app, null, 1080, 2400, elements.toList())
    }

    private fun Screen(app: String) = Builder(app)
}
