package com.example.tabletcharge

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var bm: BatteryManager
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var timeView: TextView
    private lateinit var subView: TextView
    private val rows = LinkedHashMap<String, TextView>()
    private var designMah: Double? = null

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        designMah = readDesignCapacity()
        buildUi()
    }

    override fun onResume() { super.onResume(); handler.post(ticker) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(ticker) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(36), dp(20), dp(32))
        }
        root.addView(TextView(this).apply {
            text = "Charge monitor"; textSize = 22f; setTypeface(null, Typeface.BOLD)
        })
        timeView = TextView(this).apply {
            textSize = 42f; setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#14806B")); setPadding(0, dp(20), 0, 0)
        }
        subView = TextView(this).apply {
            textSize = 15f; setTextColor(Color.GRAY); setPadding(0, 0, 0, dp(20))
        }
        root.addView(timeView); root.addView(subView)

        listOf(
            "Tablet", "Battery level", "Charging", "Charging speed", "Temperature",
            "Voltage", "Capacity now", "Original capacity", "Battery health",
            "Health status", "Charge cycles"
        ).forEach { label ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, dp(10))
            }
            line.addView(TextView(this).apply {
                text = label; textSize = 15f; setTextColor(Color.GRAY)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            val v = TextView(this).apply {
                textSize = 15f; setTypeface(null, Typeface.BOLD); gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1.3f)
            }
            line.addView(v); rows[label] = v; root.addView(line)
        }
        root.addView(TextView(this).apply {
            text = "Speed, capacity and health come from sensors your tablet reports. " +
                "Some tablets report none or inaccurate values."
            textSize = 12f; setTextColor(Color.GRAY); setPadding(0, dp(20), 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun refresh() {
        val i: Intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val pct = if (level >= 0) level * 100f / scale
                  else bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).toFloat()
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val full = status == BatteryManager.BATTERY_STATUS_FULL || pct >= 100f
        val charging = plugged && !full
        val tempRaw = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val mv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val healthCode = i.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)

        // Current: most devices report microamps, a few report milliamps.
        val raw = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val ma: Double? = if (raw == Long.MIN_VALUE || raw == 0L) null
            else if (abs(raw) < 10_000) abs(raw).toDouble() else abs(raw) / 1000.0
        val watts: Double? = if (ma != null && mv > 0) ma * mv / 1_000_000.0 else null

        // Capacity now: charge counter divided by charge level (needs level above ~20%).
        val counterUah = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val capNow: Double? = if (counterUah > 0 && pct >= 20f) counterUah / 1000.0 / (pct / 100.0) else null
        val capacityForTime = capNow ?: designMah

        // Health: Android 14+ reports it directly, otherwise estimate from capacity.
        var healthPct: Int? = null
        var healthNote = ""
        if (Build.VERSION.SDK_INT >= 34) {
            val soh = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATE_OF_HEALTH)
            if (soh in 1..100) healthPct = soh
        }
        if (healthPct == null && capNow != null && designMah != null) {
            healthPct = min(100.0, capNow / designMah!! * 100.0).roundToInt()
            healthNote = " (estimate)"
        }
        var cycles: Int? = null
        if (Build.VERSION.SDK_INT >= 34) {
            val c = i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)
            if (c > 0) cycles = c
        }

        val na = "Not available"
        rows["Tablet"]!!.text = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        rows["Battery level"]!!.text = "${pct.roundToInt()}%"
        rows["Charging"]!!.text = when {
            full -> "Full"; charging -> "Yes"; else -> "No"
        }
        rows["Charging speed"]!!.text =
            if (watts != null && ma != null) "%.1f W (%d mA)".format(watts, ma.roundToInt()) else na
        rows["Temperature"]!!.text =
            if (tempRaw != Int.MIN_VALUE) "%.1f °C".format(tempRaw / 10f) else na
        rows["Voltage"]!!.text = if (mv > 0) "%.2f V".format(mv / 1000f) else na
        rows["Capacity now"]!!.text = capNow?.let { "${it.roundToInt()} mAh" } ?: "Needs level above 20%"
        rows["Original capacity"]!!.text = designMah?.let { "${it.roundToInt()} mAh" } ?: na
        rows["Battery health"]!!.text = healthPct?.let { "$it%$healthNote" } ?: na
        rows["Health status"]!!.text = when (healthCode) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheated"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Too cold"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Failure"
            else -> "Unknown"
        }
        rows["Charge cycles"]!!.text = cycles?.toString() ?: na

        when {
            full -> { timeView.text = "Fully charged"; subView.text = "" }
            !charging -> { timeView.text = "Not charging"; subView.text = "Plug in a charger to see the time to full." }
            ma == null || ma < 50 || capacityForTime == null -> {
                timeView.text = "Measuring…"
                subView.text = "This tablet doesn’t report enough data to estimate the time."
            }
            else -> {
                // Charging slows above 80%. Below 80% use the measured speed;
                // above 80% assume about 40% of it, or 70% if already measured there.
                val fastPct = max(0f, min(pct, 80f).let { 80f - it })
                val slowPct = 100f - max(pct, 80f)
                val slowFactor = if (pct >= 80f) 0.7 else 0.4
                val hours = (fastPct / 100.0 * capacityForTime) / ma +
                            (slowPct / 100.0 * capacityForTime) / (ma * slowFactor)
                val m = max(1, (hours * 60).roundToInt())
                timeView.text = if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
                val doneAt = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                    .format(java.util.Date(System.currentTimeMillis() + m * 60_000L))
                subView.text = "Full around $doneAt"
            }
        }
    }

    // Reads the battery size from Android's internal power profile; null if the device blocks it.
    private fun readDesignCapacity(): Double? = try {
        val c = Class.forName("com.android.internal.os.PowerProfile")
        val o = c.getConstructor(Context::class.java).newInstance(this)
        (c.getMethod("getBatteryCapacity").invoke(o) as Double).takeIf { it > 0 }
    } catch (e: Throwable) { null }
}
