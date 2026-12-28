package com.example

import android.app.Application
import com.example.billing.PlayBillingManager
import com.example.data.IntruderRepository
import com.example.data.LockGuardDatabase
import com.example.data.SettingsRepository
import com.example.security.CrashLogger
import com.example.security.NotificationHelper

class LockGuardApplication : Application() {

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var intruderRepository: IntruderRepository
        private set

    lateinit var billingManager: PlayBillingManager
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        runCatching { NotificationHelper.ensureChannels(this) }
        settingsRepository = SettingsRepository(this)
        val database = LockGuardDatabase.getInstance(this)
        intruderRepository = IntruderRepository(database.intruderEventDao())
        billingManager = PlayBillingManager(this)
        runCatching { billingManager.connectAndRefresh() }
    }
}
