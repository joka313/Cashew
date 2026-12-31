package com.budget.tracker_app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Which icon the home screen shows. The normal one follows the phone's dark mode, but only on
 * home screens that ask for the night version; the dark one is dark everywhere.
 */
object LauncherIcon {
    private const val NORMAL = "com.budget.tracker_app.MainActivity"
    private const val DARK = "com.budget.tracker_app.DarkIconActivity"

    fun isAlwaysDark(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(ComponentName(context, DARK)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setAlwaysDark(context: Context, dark: Boolean) {
        if (dark == isAlwaysDark(context)) return
        // Enable first, so the app is never without an icon
        set(context, if (dark) DARK else NORMAL, true)
        set(context, if (dark) NORMAL else DARK, false)
    }

    private fun set(context: Context, name: String, enabled: Boolean) =
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, name),
            if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            },
            PackageManager.DONT_KILL_APP
        )
}
