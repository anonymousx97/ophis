package com.anonymousx97.rei.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import com.anonymousx97.rei.MainActivity
import kotlin.system.exitProcess

/**
 * Isolated `:restart` trampoline Activity that terminates the main process (forcing a fresh
 * Chaquopy CPython interpreter) and relaunches [MainActivity] without BAL restrictions.
 */
class RestartActivity : Activity() {
    companion object {
        private const val EXTRA_MAIN_PID = "extra_main_pid"
        private const val EXTRA_LAUNCH_INTENT = "extra_launch_intent"

        fun restartApp(context: Context) {
            val appCtx = context.applicationContext ?: context
            val launchIntent = Intent.makeRestartActivityTask(
                ComponentName(appCtx, MainActivity::class.java)
            )
            val intent = Intent(context, RestartActivity::class.java).apply {
                putExtra(EXTRA_MAIN_PID, Process.myPid())
                putExtra(EXTRA_LAUNCH_INTENT, launchIntent)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mainPid = intent?.getIntExtra(EXTRA_MAIN_PID, -1) ?: -1
        val launchIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_LAUNCH_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_LAUNCH_INTENT)
        }
        if (mainPid > 0 && mainPid != Process.myPid()) {
            try {
                Process.killProcess(mainPid)
            } catch (_: Throwable) {
            }
            try {
                Thread.sleep(150L)
            } catch (_: InterruptedException) {
            }
        }
        if (launchIntent != null) {
            try {
                startActivity(launchIntent)
            } catch (_: Throwable) {
            }
        }
        finish()
        exitProcess(0)
    }
}
