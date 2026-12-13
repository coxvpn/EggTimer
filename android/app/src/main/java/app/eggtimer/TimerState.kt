package app.eggtimer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock

/** Saved timer state, so the countdown survives the app being closed. */
object TimerState {
    private fun prefs(context: Context) =
        context.getSharedPreferences("timer", Context.MODE_PRIVATE)

    var endElapsed: Long
        get() = prefs(appContext).getLong("endElapsed", 0L)
        set(value) = prefs(appContext).edit().putLong("endElapsed", value).apply()

    var totalMs: Long
        get() = prefs(appContext).getLong("totalMs", 0L)
        set(value) = prefs(appContext).edit().putLong("totalMs", value).apply()

    var pausedRemainingMs: Long
        get() = prefs(appContext).getLong("pausedRemainingMs", 0L)
        set(value) = prefs(appContext).edit().putLong("pausedRemainingMs", value).apply()

    var label: String
        get() = prefs(appContext).getString("label", "") ?: ""
        set(value) = prefs(appContext).edit().putString("label", value).apply()

    var finished: Boolean
        get() = prefs(appContext).getBoolean("finished", false)
        set(value) = prefs(appContext).edit().putBoolean("finished", value).apply()

    lateinit var appContext: Context

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    val running: Boolean get() = endElapsed > 0L
    val paused: Boolean get() = pausedRemainingMs > 0L

    fun remainingMs(): Long = when {
        running -> (endElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        paused -> pausedRemainingMs
        else -> 0L
    }

    fun clear() {
        prefs(appContext).edit().clear().apply()
    }

    private fun alarmPending(context: Context): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE)
        return PendingIntent.getBroadcast(
            context, 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun scheduleAlarm(context: Context, delayMs: Long) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = System.currentTimeMillis() + delayMs
        try {
            if (Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, alarmPending(context))
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, alarmPending(context))
            }
        } catch (e: Exception) {
            try {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, alarmPending(context))
            } catch (ignored: Exception) {
            }
        }
    }

    fun cancelAlarm(context: Context) {
        try {
            context.getSystemService(AlarmManager::class.java)?.cancel(alarmPending(context))
        } catch (ignored: Exception) {
        }
    }
}
