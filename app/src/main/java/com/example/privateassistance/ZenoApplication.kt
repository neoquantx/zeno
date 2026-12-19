package com.example.privateassistance

import android.app.Application
import android.content.Context
import com.example.privateassistance.data.HistoryRepository
import com.example.privateassistance.data.LearnedActionsRepository
import com.example.privateassistance.data.LearnedContactsRepository
import com.example.privateassistance.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

class ZenoApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob())

    val settings: SettingsRepository by lazy { SettingsRepository(this) }
    val history: HistoryRepository by lazy { HistoryRepository(this, appScope) }
    val learnedContacts: LearnedContactsRepository by lazy { LearnedContactsRepository(this) }
    val learnedActions: LearnedActionsRepository by lazy { LearnedActionsRepository(this) }

    override fun onCreate() {
        super.onCreate()
        history.prune(settings.current.historyRetentionDays)
    }
}

val Context.zeno: ZenoApplication get() = applicationContext as ZenoApplication
