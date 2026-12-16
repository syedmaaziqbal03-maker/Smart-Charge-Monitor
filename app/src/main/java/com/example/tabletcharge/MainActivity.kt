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
            try {
                refresh()
            } catch (e: Throwable) {
                showError(e)
                return
            }
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            designMah = readDesignCapacity()
            buildUi()
        } catch (e: Throwable) {
            showError(e)
        }
    }

    override fun onResume() { super.onResume(); if (rows.isNotEmpty()) handler.post(ticker) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(ticker) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showError(e: Throwable) {
        val tv = TextView(this)
        tv.text = "Error (please send a screenshot):\n\n" + android.util.Log.getStackTraceString(e)
        tv.textSize = 12f
        tv.setPadding(dp(16), dp(32), dp(16), dp(16))
        val sv = ScrollView(this)
        sv.addView(tv)
        setContentView(sv)
    }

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
        handler.post(ticker)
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
        val raw = try { bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) } catch (e: Throwable) { Long.MIN_VALUE }
        val ma: Double? = if (raw == Long.MIN_VALUE || raw == 0L) null
            else if (abs(raw) < 10_000) abs(raw).toDouble() else abs(raw) / 1000.0
        val watts: Double? = if (ma != null && mv > 0) ma * mv / 1_000_000.0 else null

        // Capacity now: charge counter divided by charge level (needs level above ~20%).
        val counterUah = try { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) } catch (e: Throwable) { 0 }
        val capNow: Double? = if (counterUah > 0 && pct >= 20f) counterUah / 1000.0 / (pct / 100.0) else null
        val capacityForTime = capNow ?: designMah

        // Health: Android 14+ reports it directly, otherwise estimate from capacity.
        var healthPct: Int? = null
        var healthNote = ""
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                val soh = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATE_OF_HEALTH)
                if (soh in 1..100) healthPct = soh
            } catch (e: Throwable) { }
        }
        val design = designMah
        if (healthPct == null && capNow != null && design != null) {
            healthPct = min(100.0, capNow / design * 100.0).roundToInt()
            healthNote = " (estimate)"
        }
        var cycles: Int? = null
        if (Build.VERSION.SDK_INT >= 34) {
            val c = i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)
            if (c > 0) cycles = c
        }

        val na = "Not available"
        rows["Tablet"]?.text = Build.MANUFACTURER + " " + Build.MODEL
        rows["Battery level"]?.text = "" + pct.roundToInt() + "%"
        rows["Charging"]?.text = if (full) "Full" else if (charging) "Yes" else "No"
        rows["Charging speed"]?.text =
            if (watts != null && ma != null) String.format("%.1f W (%d mA)", watts, ma.roundToInt()) else na
        rows["Temperature"]?.text =
            if (tempRaw != Int.MIN_VALUE) String.format("%.1f °C", tempRaw / 10f) else na
        rows["Voltage"]?.text
