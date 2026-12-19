package com.example.privateassistance.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.privateassistance.ZenoApplication
import com.example.privateassistance.assistant.ZenoNotifications
import com.example.privateassistance.data.ZenoSettings
import com.example.privateassistance.system.SystemStatus
import com.example.privateassistance.ui.history.HistoryScreen
import com.example.privateassistance.ui.home.HomeScreen
import com.example.privateassistance.ui.hud.BottomTab
import com.example.privateassistance.ui.hud.HudBackground
import com.example.privateassistance.ui.hud.HudBottomBar
import com.example.privateassistance.ui.hud.HudIconKind
import com.example.privateassistance.ui.onboarding.OnboardingScreen
import com.example.privateassistance.ui.privacy.PrivacyScreen
import com.example.privateassistance.ui.settings.SettingsScreen
import com.example.privateassistance.ui.theme.ZenoTheme
import com.example.privateassistance.ui.wakeword.WakeWordScreen
import com.example.privateassistance.wakeword.WakeWord

private object Routes {
    const val HOME = "home"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val PRIVACY = "privacy"
    const val WAKE_WORD = "wake_word"
}

private val TABS = listOf(
    BottomTab(Routes.HOME, "Core", HudIconKind.Core),
    BottomTab(Routes.HISTORY, "History", HudIconKind.History),
    BottomTab(Routes.SETTINGS, "Settings", HudIconKind.Settings),
)

/** Activity-side effects the UI can request; screens never touch Android APIs directly. */
interface ZenoActions {
    fun talk(status: SystemStatus)
    fun requestMicrophone()
    fun requestCallPermissions()
    fun openAssistantSettings()
    fun requestBatteryExemption()
    fun openAppDetails()
    fun openAccessibilitySettings()
    fun setWakeWord(enabled: Boolean)
}

@Composable
fun ZenoApp(
    app: ZenoApplication,
    status: SystemStatus,
    hint: String?,
    actions: ZenoActions,
    openWakeWord: Boolean = false,
    onWakeWordOpened: () -> Unit = {},
) {
    val settings by app.settings.settings.collectAsState()
    ZenoTheme(hapticsEnabled = settings.haptics) {
        HudBackground {
            AnimatedContent(
                targetState = settings.onboardingDone,
                transitionSpec = { fadeIn(tween(600, delayMillis = 150)) togetherWith fadeOut(tween(300)) },
                label = "onboardingGate",
            ) { onboarded ->
                if (onboarded) {
                    MainShell(app, settings, status, hint, actions, openWakeWord, onWakeWordOpened)
                } else {
                    OnboardingScreen(
                        status = status,
                        onGrantMic = actions::requestMicrophone,
                        onSetAssistant = actions::openAssistantSettings,
                        onAllowCalls = actions::requestCallPermissions,
                        onAllowBattery = actions::requestBatteryExemption,
                        onEnablePhoneControl = actions::openAccessibilitySettings,
                        onOpenAppDetails = actions::openAppDetails,
                        onFinish = { app.settings.update { it.copy(onboardingDone = true) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun MainShell(
    app: ZenoApplication,
    settings: ZenoSettings,
    status: SystemStatus,
    hint: String?,
    actions: ZenoActions,
    openWakeWord: Boolean,
    onWakeWordOpened: () -> Unit,
) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val history by app.history.items.collectAsState()
    val wakeWord by WakeWord.state.collectAsState()
    LaunchedEffect(openWakeWord) {
        if (openWakeWord) {
            if (route != Routes.WAKE_WORD) nav.navigate(Routes.WAKE_WORD) { launchSingleTop = true }
            onWakeWordOpened()
        }
    }
    val learned by app.learnedContacts.items.collectAsState()
    val memory by app.learnedActions.memory.collectAsState()
    val updateSettings: ((ZenoSettings) -> ZenoSettings) -> Unit = { transform ->
        app.settings.update(transform)
        app.history.prune(app.settings.current.historyRetentionDays)
    }

    Column(Modifier.fillMaxSize()) {
        NavHost(
            navController = nav,
            startDestination = Routes.HOME,
            modifier = Modifier.weight(1f),
            enterTransition = { if (isTabSwitch()) tabEnter() else pushEnter() },
            exitTransition = { if (isTabSwitch()) tabExit() else pushExit() },
            popEnterTransition = { if (isTabSwitch()) tabEnter() else popEnter() },
            popExitTransition = { if (isTabSwitch()) tabExit() else popExit() },
        ) {
            composable(Routes.HOME) {
                HomeScreen(
                    status = status,
                    hint = hint,
                    recent = history,
                    onTalk = { actions.talk(status) },
                    onGrantMic = actions::requestMicrophone,
                    onSetAssistant = actions::openAssistantSettings,
                    onEnablePhoneControl = actions::openAccessibilitySettings,
                    onOpenHistory = { nav.switchTab(Routes.HISTORY) },
                    onOpenPrivacy = { nav.navigate(Routes.PRIVACY) },
                    wakeWordEnabled = settings.wakeWordEnabled,
                    wakeWord = wakeWord,
                    onOpenWakeWord = { nav.navigate(Routes.WAKE_WORD) },
                )
            }
            composable(Routes.HISTORY) {
                HistoryScreen(
                    items = history,
                    recordingEnabled = settings.saveHistory,
                    onDelete = app.history::delete,
                    onClearAll = app.history::clear,
                    onOpenSettings = { nav.switchTab(Routes.SETTINGS) },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    settings = settings,
                    status = status,
                    historyCount = history.size,
                    learnedContacts = learned,
                    memory = memory,
                    onForgetContact = app.learnedContacts::remove,
                    onForgetTrusted = app.learnedActions::forgetTrusted,
                    onForgetApp = app.learnedActions::forgetApp,
                    onForgetPhrase = app.learnedActions::forgetPhrase,
                    onForgetAll = {
                        app.learnedActions.clear()
                        app.learnedContacts.clear()
                    },
                    onRequestCallPermissions = actions::requestCallPermissions,
                    onUpdate = updateSettings,
                    onClearHistory = app.history::clear,
                    onClearCaughtMessages = { ZenoNotifications.clear(app) },
                    onOpenPrivacy = { nav.navigate(Routes.PRIVACY) },
                    onRequestBatteryExemption = actions::requestBatteryExemption,
                    onOpenAppDetails = actions::openAppDetails,
                    onOpenAssistantSettings = actions::openAssistantSettings,
                    onOpenAccessibilitySettings = actions::openAccessibilitySettings,
                    wakeWord = wakeWord,
                    onOpenWakeWord = { nav.navigate(Routes.WAKE_WORD) },
                )
            }
            composable(Routes.WAKE_WORD) {
                WakeWordScreen(
                    settings = settings,
                    status = status,
                    state = wakeWord,
                    onToggle = actions::setWakeWord,
                    onUpdate = updateSettings,
                    onRequestBatteryExemption = actions::requestBatteryExemption,
                    onOpenAppDetails = actions::openAppDetails,
                    onOpenAssistantSettings = actions::openAssistantSettings,
                    onBack = { nav.popBackStack() },
                )
            }
            composable(Routes.PRIVACY) {
                PrivacyScreen(
                    status = status,
                    settings = settings,
                    historyCount = history.size,
                    onBack = { nav.popBackStack() },
                )
            }
        }

        AnimatedVisibility(
            visible = TABS.any { it.route == route },
            enter = slideInVertically(tween(260)) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(150)),
        ) {
            HudBottomBar(tabs = TABS, selectedRoute = route, onSelect = nav::switchTab)
        }
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean {
    val from = initialState.destination.route
    val to = targetState.destination.route
    return TABS.any { it.route == from } && TABS.any { it.route == to }
}

private fun tabEnter(): EnterTransition =
    fadeIn(tween(280, delayMillis = 60)) + scaleIn(tween(320, easing = FastOutSlowInEasing), initialScale = 0.97f)

private fun tabExit(): ExitTransition = fadeOut(tween(160))

private fun pushEnter(): EnterTransition =
    slideInHorizontally(tween(360, easing = FastOutSlowInEasing)) { it / 4 } + fadeIn(tween(280))

private fun pushExit(): ExitTransition =
    slideOutHorizontally(tween(360, easing = FastOutSlowInEasing)) { -it / 10 } + fadeOut(tween(220))

private fun popEnter(): EnterTransition =
    slideInHorizontally(tween(360, easing = FastOutSlowInEasing)) { -it / 10 } + fadeIn(tween(280))

private fun popExit(): ExitTransition =
    slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(200))
