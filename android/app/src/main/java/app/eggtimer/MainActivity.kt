package app.eggtimer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

private data class Doneness(val name: String, val desc: String, val baseSec: Int, val yolk: Int)

private val DONENESS = listOf(
    Doneness("عسلی روان", "سفیده بسته، زرده کاملاً روان", 375, Color.rgb(243, 140, 18)),
    Doneness("عسلی غلیظ", "زرده کرمی و چسبناک، نه روان نه سفت", 435, Color.rgb(245, 166, 35)),
    Doneness("نیم‌پز", "زرده نیمه‌بسته و نرم", 495, Color.rgb(247, 183, 49)),
    Doneness("سفت", "زرده بسته ولی هنوز لطیف", 600, Color.rgb(250, 199, 84)),
    Doneness("کاملاً سفت", "برای سالاد و ساندویچ", 750, Color.rgb(252, 213, 120)),
)

private val SIZES = listOf("کوچک" to -60, "متوسط" to -30, "بزرگ" to 0, "خیلی‌بزرگ" to 60)
private val TEMPS = listOf("از یخچال" to 0, "دمای اتاق" to -60)
// More eggs pull the water temperature down further, so it takes longer to come back to a boil.
private val COUNTS = listOf("۱ تا ۲" to 0, "۳ تا ۴" to 30, "۵ تا ۶" to 60, "۷ به بالا" to 90)

private val BG = Color.rgb(23, 18, 14)
private val CARD = Color.rgb(43, 33, 24)
private val ACCENT = Color.rgb(245, 166, 35)
private val TEXT = Color.rgb(255, 248, 236)
private val MUTED = Color.rgb(196, 178, 158)

private fun fa(text: String): String =
    text.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")

private fun formatTime(totalSec: Long): String =
    fa("%d:%02d".format(totalSec / 60, totalSec % 60))

/** Egg with a progress ring; the yolk colour follows the chosen doneness. */
private class EggView(context: android.content.Context) : View(context) {
    var yolkColor: Int = ACCENT
    var progress: Float = 0f // 0..1 elapsed
    var sizeDp: Int = 200

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = (sizeDp * resources.displayMetrics.density).toInt()
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f

        // progress ring
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.07f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.rgb(74, 58, 42)
        canvas.drawCircle(cx, cy, r * 0.92f, paint)
        paint.color = ACCENT
        canvas.drawArc(
            RectF(cx - r * 0.92f, cy - r * 0.92f, cx + r * 0.92f, cy + r * 0.92f),
            -90f, 360f * progress.coerceIn(0f, 1f), false, paint,
        )

        // egg white
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(255, 248, 236)
        val eggW = r * 0.95f
        val eggH = r * 1.25f
        val path = android.graphics.Path()
        path.moveTo(cx, cy - eggH / 2)
        path.cubicTo(cx + eggW * 0.42f, cy - eggH / 2, cx + eggW / 2, cy - eggH * 0.05f, cx + eggW / 2, cy + eggH * 0.12f)
        path.cubicTo(cx + eggW / 2, cy + eggH * 0.42f, cx + eggW * 0.28f, cy + eggH / 2, cx, cy + eggH / 2)
        path.cubicTo(cx - eggW * 0.28f, cy + eggH / 2, cx - eggW / 2, cy + eggH * 0.42f, cx - eggW / 2, cy + eggH * 0.12f)
        path.cubicTo(cx - eggW / 2, cy - eggH * 0.05f, cx - eggW * 0.42f, cy - eggH / 2, cx, cy - eggH / 2)
        canvas.drawPath(path, paint)

        // yolk
        paint.color = yolkColor
        canvas.drawCircle(cx, cy + eggH * 0.08f, r * 0.30f, paint)
        paint.color = Color.argb(70, 255, 255, 255)
        canvas.drawCircle(cx - r * 0.10f, cy - r * 0.02f, r * 0.09f, paint)
    }
}

class MainActivity : Activity() {
    private var donenessIndex = 1
    private var sizeIndex = 2
    private var tempIndex = 0
    private var countIndex = 0
    private var highAltitude = false

    private val handler = Handler(Looper.getMainLooper())
    private var eggView: EggView? = null
    private var countdownText: TextView? = null
    private var computedText: TextView? = null

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 200L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TimerState.init(this)
        val prefs = getSharedPreferences("choices", MODE_PRIVATE)
        donenessIndex = prefs.getInt("doneness", 1)
        sizeIndex = prefs.getInt("size", 2)
        tempIndex = prefs.getInt("temp", 0)
        countIndex = prefs.getInt("count", 0)
        highAltitude = prefs.getBoolean("altitude", false)
        if (!prefs.getBoolean("altitude_preset_karaj", false)) {
            // User said he is in Karaj (~1300 m): preset high altitude once.
            highAltitude = true
            prefs.edit().putBoolean("altitude", true)
                .putBoolean("altitude_preset_karaj", true).apply()
        }
        window.statusBarColor = BG
        window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("notif_asked", false)
        ) {
            prefs.edit().putBoolean("notif_asked", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        show()
    }

    private fun notificationAllowed(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun askNotification() {
        if (Build.VERSION.SDK_INT >= 33 &&
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else if (Build.VERSION.SDK_INT >= 26) {
            // permanently denied: the system dialog will not show again, open settings instead
            try {
                startActivity(
                    Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName),
                )
            } catch (ignored: Exception) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        TimerState.init(this)
        show()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun computedSec(): Int {
        var sec = DONENESS[donenessIndex].baseSec + SIZES[sizeIndex].second + TEMPS[tempIndex].second + COUNTS[countIndex].second
        if (highAltitude) sec = (sec * 1.10).roundToInt()
        return sec.coerceAtLeast(180)
    }

    private fun saveChoices() {
        getSharedPreferences("choices", MODE_PRIVATE).edit()
            .putInt("doneness", donenessIndex)
            .putInt("size", sizeIndex)
            .putInt("temp", tempIndex)
            .putInt("count", countIndex)
            .putBoolean("altitude", highAltitude)
            .apply()
    }

    // ------------------------------------------------------------ UI helpers
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun text(content: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = content
            textSize = sizeSp
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 14f
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            minimumHeight = 0
            setSingleLine(true)
            setTextColor(if (selected) Color.rgb(43, 29, 18) else TEXT)
            background = rounded(if (selected) ACCENT else CARD, 24)
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
            setOnClickListener { onClick() }
        }

    private fun chipRow(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            options.forEachIndexed { index, label ->
                addView(chip(label, index == selected) { onPick(index) })
            }
        }

    private fun sectionTitle(content: String): TextView =
        text(content, 15f, MUTED, bold = true).apply {
            gravity = Gravity.START
            setPadding(dp(4), dp(7), dp(4), dp(2))
        }

    private fun bigButton(label: String, color: Int, textColor: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 20f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            background = rounded(color, 28)
            setPadding(dp(24), dp(11), dp(24), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, dp(12), 0, 0) }
            setOnClickListener { onClick() }
        }

    // ---------------------------------------------------------------- screens
    private fun show() {
        if (TimerState.running || TimerState.paused) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        setContentView(
            when {
                TimerState.finished -> finishedScreen()
                TimerState.running || TimerState.paused -> runningScreen()
                else -> setupScreen()
            },
        )
        tick()
    }

    private fun rootLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(BG)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT,
        )
    }

    private fun setupScreen(): View {
        val root = rootLayout()
        root.addView(text("تایمر تخم‌مرغ", 24f, TEXT, bold = true))
        root.addView(text("آب رو بجوشون، تخم‌مرغ رو بنداز توش، بعد شروع رو بزن", 13f, MUTED).apply {
            setPadding(0, dp(3), 0, 0)
        })

        eggView = EggView(this).apply {
            yolkColor = DONENESS[donenessIndex].yolk
            progress = 0f
            sizeDp = 104
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { gravity = Gravity.CENTER; setMargins(0, dp(8), 0, 0) }
        }
        root.addView(eggView)

        computedText = text("", 32f, TEXT, bold = true)
        root.addView(computedText)
        root.addView(text(DONENESS[donenessIndex].desc, 14f, MUTED))

        root.addView(sectionTitle("چطور دوست داری؟"))
        // two rows so the five chips fit
        root.addView(chipRow(DONENESS.take(3).map { it.name }, donenessIndex) {
            donenessIndex = it; saveChoices(); show()
        })
        root.addView(chipRow(DONENESS.drop(3).map { it.name }, donenessIndex - 3) {
            donenessIndex = it + 3; saveChoices(); show()
        })

        root.addView(sectionTitle("اندازه تخم‌مرغ"))
        root.addView(chipRow(SIZES.map { it.first }, sizeIndex) {
            sizeIndex = it; saveChoices(); show()
        })

        root.addView(sectionTitle("تعداد تخم‌مرغ"))
        root.addView(chipRow(COUNTS.map { it.first }, countIndex) {
            countIndex = it; saveChoices(); show()
        })

        root.addView(sectionTitle("دمای شروع"))
        root.addView(chipRow(TEMPS.map { it.first }, tempIndex) {
            tempIndex = it; saveChoices(); show()
        })

        val altitudeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(4), dp(7), dp(4), 0)
            addView(text("ارتفاع بالا (مثل کرج و تهران)", 16f, TEXT).apply {
                gravity = Gravity.START
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Switch(this@MainActivity).apply {
                isChecked = highAltitude
                setOnCheckedChangeListener { _, checked ->
                    highAltitude = checked; saveChoices(); updateComputed()
                }
            })
        }
        root.addView(altitudeRow)
        root.addView(text("در ارتفاع، آب زودتر می‌جوشه ولی سردتره؛ زمان رو ۱۰٪ بیشتر می‌کنم", 13f, MUTED).apply {
            gravity = Gravity.START
            setPadding(dp(4), dp(4), dp(4), 0)
        })

        if (Build.VERSION.SDK_INT >= 34 &&
            getSystemService(android.app.NotificationManager::class.java)
                ?.canUseFullScreenIntent() == false
        ) {
            root.addView(bigButton("اجازه روشن شدن صفحه موقع زنگ رو بده", CARD, ACCENT) {
                try {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                            .setData(android.net.Uri.parse("package:$packageName")),
                    )
                } catch (ignored: Exception) {
                }
            }.apply { textSize = 15f })
        }
        if (!notificationAllowed()) {
            root.addView(bigButton("اجازه اعلان رو بده تا وقتی آماده شد خبرت کنم", CARD, ACCENT) {
                askNotification()
            }.apply { textSize = 15f })
        }
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })
        root.addView(bigButton("شروع", ACCENT, Color.rgb(43, 29, 18)) { startTimer() })
        root.addView(text("سازنده: مصطفی ماندگاری", 13f, MUTED).apply {
            setPadding(0, dp(12), 0, 0)
        })
        updateComputed()
        return root
    }

    private fun updateComputed() {
        computedText?.text = formatTime(computedSec().toLong())
    }

    private fun runningScreen(): View {
        val root = rootLayout()
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(text(TimerState.label.ifEmpty { "در حال پختن…" }, 22f, TEXT, bold = true))

        eggView = EggView(this).apply {
            yolkColor = DONENESS[donenessIndex].yolk
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { gravity = Gravity.CENTER; setMargins(0, dp(20), 0, 0) }
        }
        root.addView(eggView)

        countdownText = text("", 64f, TEXT, bold = true)
        root.addView(countdownText)
        root.addView(text(
            if (TimerState.paused) "متوقف شده" else "وقتی آماده شد زنگ می‌زنم، حتی اگه صفحه خاموش باشه",
            14f, MUTED,
        ))

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(24), 0, 0)
            addView(chip(if (TimerState.paused) "ادامه" else "توقف", true) {
                if (TimerState.paused) resumeTimer() else pauseTimer()
            })
            addView(chip("۳۰ ثانیه بیشتر", false) { addTime(30_000L) })
            addView(chip("لغو", false) { cancelTimer() })
        }
        root.addView(buttons)
        return root
    }

    private fun finishedScreen(): View {
        val root = rootLayout()
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(text("آماده‌ست! 🥚", 36f, TEXT, bold = true).apply {
            setPadding(0, dp(40), 0, 0)
        })
        eggView = EggView(this).apply {
            yolkColor = DONENESS[donenessIndex].yolk
            progress = 1f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { gravity = Gravity.CENTER; setMargins(0, dp(20), 0, 0) }
        }
        root.addView(eggView)
        root.addView(text("بندازش تو آب سرد تا پختنش متوقف بشه و راحت پوست کنده بشه", 16f, MUTED))
        root.addView(bigButton("قطع زنگ", ACCENT, Color.rgb(43, 29, 18)) {
            stopService(Intent(this, AlarmService::class.java))
            TimerState.clear()
            show()
        })
        return root
    }

    // ---------------------------------------------------------------- actions
    private fun startTimer() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val totalMs = computedSec() * 1000L
        TimerState.clear()
        TimerState.totalMs = totalMs
        TimerState.label = DONENESS[donenessIndex].name
        TimerState.endElapsed = SystemClock.elapsedRealtime() + totalMs
        TimerState.scheduleAlarm(this, totalMs)
        show()
    }

    private fun pauseTimer() {
        TimerState.pausedRemainingMs = TimerState.remainingMs()
        TimerState.endElapsed = 0L
        TimerState.cancelAlarm(this)
        show()
    }

    private fun resumeTimer() {
        val remaining = TimerState.pausedRemainingMs
        TimerState.pausedRemainingMs = 0L
        TimerState.endElapsed = SystemClock.elapsedRealtime() + remaining
        TimerState.scheduleAlarm(this, remaining)
        show()
    }

    private fun addTime(extraMs: Long) {
        TimerState.totalMs = TimerState.totalMs + extraMs
        if (TimerState.paused) {
            TimerState.pausedRemainingMs = TimerState.pausedRemainingMs + extraMs
        } else if (TimerState.running) {
            TimerState.endElapsed = TimerState.endElapsed + extraMs
            TimerState.scheduleAlarm(this, TimerState.remainingMs())
        }
        tick()
    }

    private fun cancelTimer() {
        TimerState.cancelAlarm(this)
        TimerState.clear()
        show()
    }

    private fun tick() {
        if (!TimerState.running && !TimerState.paused) return
        val remaining = TimerState.remainingMs()
        if (TimerState.running && remaining <= 0L) {
            // the alarm receiver normally flips this; cover the in-app case too
            if (!TimerState.finished) {
                TimerState.finished = true
                TimerState.endElapsed = 0L
            }
            show()
            return
        }
        countdownText?.text = formatTime((remaining + 999) / 1000)
        val total = TimerState.totalMs
        if (total > 0) {
            eggView?.progress = 1f - remaining.toFloat() / total.toFloat()
            eggView?.invalidate()
        }
    }
}
