package app.eggtimer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        TimerState.init(context)
        when (intent.action) {
            ACTION_FIRE -> {
                TimerState.finished = true
                TimerState.endElapsed = 0L
                TimerState.pausedRemainingMs = 0L
                val service = Intent(context, AlarmService::class.java)
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(service)
                } else {
                    context.startService(service)
                }
            }
            ACTION_STOP -> {
                context.stopService(Intent(context, AlarmService::class.java))
                TimerState.clear()
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "app.eggtimer.FIRE"
        const val ACTION_STOP = "app.eggtimer.STOP"
    }
}
