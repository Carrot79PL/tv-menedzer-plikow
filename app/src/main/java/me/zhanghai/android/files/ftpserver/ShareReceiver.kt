package me.zhanghai.android.files.ftpserver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Turns network access back on after the TV restarts or the app is updated, if it was on and may start by itself. */
class ShareReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences("tv", Context.MODE_PRIVATE)
        if (prefs.getBoolean("share_on", false) && prefs.getBoolean("share_boot", true)) FtpServerService.start(context)
    }
}
