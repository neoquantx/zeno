package com.example.privateassistance.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerSeekerTest {

    private fun line(index: Int, top: Int, text: String) = ScreenElement(
        index = index, parent = -1, depth = 1, className = "TextView",
        bounds = Box(40, top, 1040, top + 100), text = text, clickable = false,
    )

    private fun balanceScreen() = ScreenSnapshot(
        id = 1, packageName = "com.myairtelapp", appLabel = "Airtel", windowTitle = null,
        screenWidth = 1080, screenHeight = 2400,
        elements = listOf(
            line(0, 200, "Good morning"),
            line(1, 400, "2.4 GB left"),
            line(2, 520, "Validity 28 days"),
            line(3, 2000, "Recharge now"),
        ),
    )

    @Test fun findsDataBalance() =
        assertEquals("2.4 GB left", AnswerSeeker.bestAnswer(balanceScreen(), "how much data is left"))

    @Test fun findsValidity() =
        assertEquals("Validity 28 days", AnswerSeeker.bestAnswer(balanceScreen(), "when does my plan expire validity"))

    @Test fun ignoresUnrelatedQuestion() =
        assertNull(AnswerSeeker.bestAnswer(balanceScreen(), "who won the match"))

    @Test fun emptyScreenHasNoAnswer() {
        val snap = balanceScreen().copy(elements = listOf(line(0, 200, "Good morning")))
        assertNull(AnswerSeeker.bestAnswer(snap, "how much data is left"))
    }

    @Test fun keywordsDropFiller() =
        assertTrue(AnswerSeeker.keywords("how much data is left") == setOf("data", "left"))

    @Test fun ignoresNonNumericButtonHeadings() {
        val snap = balanceScreen().copy(
            elements = listOf(
                line(0, 200, "Check data left"),
                line(1, 350, "View data left details"),
            ),
        )
        assertNull(AnswerSeeker.bestAnswer(snap, "how much data is left"))
    }

    @Test fun pairsAdjacentLabelAndAmount() {
        val snap = balanceScreen().copy(
            elements = listOf(
                line(0, 200, "Data left"),
                line(1, 280, "1.8 GB"),
            ),
        )
        assertEquals("Data left: 1.8 GB", AnswerSeeker.bestAnswer(snap, "how much data is left"))
    }

    @Test fun findsDateBasedDueAnswer() {
        val snap = balanceScreen().copy(
            elements = listOf(
                line(0, 200, "Due on 15 Nov"),
            ),
        )
        assertEquals("Due on 15 Nov", AnswerSeeker.bestAnswer(snap, "when is my bill due"))
    }
}
