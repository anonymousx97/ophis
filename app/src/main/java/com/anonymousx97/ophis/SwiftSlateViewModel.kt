package com.anonymousx97.ophis

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import com.anonymousx97.ophis.manager.CommandManager
import com.anonymousx97.ophis.manager.StatsManager

class SwiftSlateViewModel(application: Application) : AndroidViewModel(application) {
    internal val app = application as OphisApp
    val prefs: SharedPreferences = application.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val securityGuard = app.securityGuard
    val commandManager = CommandManager(application, securityGuard)
    val statsManager = StatsManager(application)
    internal val moduleRuntime = app.moduleRuntime
}
