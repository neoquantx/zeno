package com.example.privateassistance.assistant

import com.example.privateassistance.control.RiskyActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustKeyRegressionTest {

    @Test fun alarmKeyIncludesTime() {
        assertEquals("alarm:7:0", Action.Alarm(7, 0, "7:00").trustKey)
        assertNotEquals(Action.Alarm(7, 0, "").trustKey, Action.Alarm(19, 0, "").trustKey)
    }

    @Test fun timerKeyIncludesSeconds() {
        assertEquals("timer:300", Action.Timer(300).trustKey)
    }

    @Test fun callKeyUsesFullNumberNotLast10() {
        // Different country codes with same last 10 must NOT collide
        assertNotEquals(
            Action.CallNumber("A", "+919876543210").trustKey,
            Action.CallNumber("B", "+155512345678").trustKey
        )
        assertEquals("call:+919876543210", Action.CallNumber("A", "+919876543210").trustKey)
    }

    @Test fun messageKeyUsesFullNumber() {
        assertEquals("message:+919876543210", Action.MessageNumber("A", "+919876543210", null).trustKey)
    }

    @Test fun navigateKeyNormalized() {
        assertEquals(Action.Navigate("Pune Station").trustKey, Action.Navigate("pune station").trustKey)
        assertNotEquals(Action.Navigate("Pune").trustKey, Action.Navigate("Mumbai").trustKey)
    }

    @Test fun riskyDetectsHyphenAndArchive() {
        assertTrue(RiskyActions.isRisky("Archive chat"))
        assertTrue(RiskyActions.isRisky("Move-to-bin"))
        assertTrue(RiskyActions.isRisky("Send-Message"))
        assertEquals("send", RiskyActions.riskyWord("Send-Message"))
    }

    @Test fun riskyDetectsPost() {
        assertTrue(RiskyActions.isRisky("Post"))
    }

    @Test fun riskyNonRiskyIsFalse() {
        assertEquals(false, RiskyActions.isRisky("Settings"))
    }
}
