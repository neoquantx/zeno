package com.example.privateassistance.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class MatchingTest {

    @Test fun exactName() = assertEquals(100, NameMatcher.score("Rahul Sharma", "rahul sharma"))

    @Test fun firstName() = assertEquals(90, NameMatcher.score("rahul", "Rahul Sharma"))

    @Test fun familySynonym() = assertEquals(75, NameMatcher.score("mom", "Mummy"))

    @Test fun familySynonymInLongerName() = assertEquals(75, NameMatcher.score("my mom", "Aai Jio"))

    @Test fun typoTolerance() = assertTrue(NameMatcher.score("priyanka", "Priyanca") >= NameMatcher.MIN_SCORE)

    @Test fun unrelatedNamesDoNotMatch() = assertEquals(0, NameMatcher.score("mom", "Rahul Sharma"))

    @Test fun shortPrefixIsNotEnough() = assertEquals(0, NameMatcher.score("ra", "Rahul"))

    private fun at(hour: Int, minute: Int) = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
    }

    @Test fun alarmAmExplicit() = assertEquals(7, DeviceActions.resolveAlarmHour(7, 0, Meridiem.AM, at(22, 0)))

    @Test fun alarmPmExplicit() = assertEquals(19, DeviceActions.resolveAlarmHour(7, 0, Meridiem.PM, at(1, 0)))

    @Test fun alarmTwelveAm() = assertEquals(0, DeviceActions.resolveAlarmHour(12, 0, Meridiem.AM, at(1, 0)))

    @Test fun alarmTwelvePm() = assertEquals(12, DeviceActions.resolveAlarmHour(12, 0, Meridiem.PM, at(1, 0)))

    @Test fun ambiguousPicksNextMorning() = assertEquals(7, DeviceActions.resolveAlarmHour(7, 0, null, at(1, 50)))

    @Test fun ambiguousPicksTonight() = assertEquals(19, DeviceActions.resolveAlarmHour(7, 0, null, at(10, 0)))

    @Test fun ambiguousAfterBothPicksTomorrowMorning() = assertEquals(7, DeviceActions.resolveAlarmHour(7, 0, null, at(21, 0)))

    @Test fun twentyFourHourKept() = assertEquals(18, DeviceActions.resolveAlarmHour(18, 15, null, at(9, 0)))

    @Test fun indianNumber() = assertEquals("+91 98765 43210", ZenoBrain.formatNumber("+919876543210"))

    @Test fun localNumber() = assertEquals("98765 43210", ZenoBrain.formatNumber("98765-43210"))

    @Test fun duration() = assertEquals("1 hour 30 minutes", ZenoBrain.formatDuration(5400))
}
