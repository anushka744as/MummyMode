package com.mummymode.app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tiny wrapper around SharedPreferences, shared by the activity and the service. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("mummy_mode", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var testMode: Boolean
        get() = sp.getBoolean("testMode", false)
        set(v) = sp.edit().putBoolean("testMode", v).apply()

    /** Mummy "rings" first with a fake incoming call before the overlay. */
    var fakeCall: Boolean
        get() = sp.getBoolean("fakeCall", true)
        set(v) = sp.edit().putBoolean("fakeCall", v).apply()

    /** Minutes since midnight. Default 12:00 AM. */
    var startMin: Int
        get() = sp.getInt("startMin", 0)
        set(v) = sp.edit().putInt("startMin", v).apply()

    /** Minutes since midnight. Default 5:00 AM. */
    var endMin: Int
        get() = sp.getInt("endMin", 5 * 60)
        set(v) = sp.edit().putInt("endMin", v).apply()

    var blocked: List<String>
        get() = (sp.getString("blocked", null)
            ?: "com.instagram.android,com.google.android.youtube")
            .split(",").filter { it.isNotBlank() }
        set(v) = sp.edit().putString("blocked", v.joinToString(",")).apply()

    /** A "night" runs 6am to 6am, so 11pm Monday and 1am Tuesday count as the same night. */
    fun nightKey(t: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(t - 6 * 3600_000L))

    private fun readCatches(): MutableMap<String, Int> {
        val m = linkedMapOf<String, Int>()
        (sp.getString("catches", "") ?: "").split(",").filter { it.contains(":") }.forEach {
            val (k, v) = it.split(":")
            m[k] = v.toIntOrNull() ?: 0
        }
        return m
    }

    fun catchesFor(key: String): Int = readCatches()[key] ?: 0

    /** Records one caught-on-phone event and returns tonight's new total. */
    fun addCatch(): Int {
        val m = readCatches()
        val k = nightKey()
        m[k] = (m[k] ?: 0) + 1
        val kept = m.entries.sortedBy { it.key }.takeLast(30)
        sp.edit().putString("catches", kept.joinToString(",") { "${it.key}:${it.value}" }).apply()
        return m[k]!!
    }

    /** Cycles 1..5 so "Preview Mummy" shows every anger level. */
    fun nextPreview(): Int {
        val n = sp.getInt("previewN", 0) % 5 + 1
        sp.edit().putInt("previewN", n).apply()
        return n
    }
}
