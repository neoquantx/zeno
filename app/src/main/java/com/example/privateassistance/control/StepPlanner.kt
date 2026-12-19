package com.example.privateassistance.control

/**
 * Plans multi-step taps inside one app. Pure logic, unit-tested.
 * A step only counts as visible when something on screen really matches its label;
 * the "first list item" fallback that single taps use is forbidden here, so a plan
 * can never tap the wrong row while looking for something else.
 */
object StepPlanner {

    /** True when [label] really matches something on [snapshot] (no generic fallback). */
    fun isOnScreen(snapshot: ScreenSnapshot, label: String): Boolean =
        when (ScreenMatcher.find(snapshot, label, ordinal = null, allowGenericFallback = false)) {
            is ScreenMatch.Found, is ScreenMatch.Ambiguous -> true
            is ScreenMatch.OutOfRange, is ScreenMatch.NotFound -> false
        }

    /**
     * Which step to attempt: the last step already visible, so the plan skips whatever the
     * user (or a previous run) already opened. Null when none of the steps are visible yet.
     */
    fun startIndex(visible: List<Boolean>): Int? =
        visible.indexOfLast { it }.takeIf { it >= 0 }
}
