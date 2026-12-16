package com.earlixlabs.airplanectl.data

import android.content.Context
import java.security.SecureRandom

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("p", Context.MODE_PRIVATE)

    fun token(c: Context): String {
        val p = sp(c)
        return p.getString("t2", null) ?: ByteArray(20)
            .also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
            .also { p.edit().putString("t2", it).apply() }
    }

    fun pin(c: Context): String = sp(c).getString("pin", "") ?: ""
    fun setPin(c: Context, v: String) = sp(c).edit().putString("pin", v.filter { it.isDigit() }).apply()

    /** 0 = follow system, 1 = light, 2 = dark */
    fun theme(c: Context): Int = sp(c).getInt("theme", 0)
    fun setTheme(c: Context, v: Int) = sp(c).edit().putInt("theme", v).apply()

    fun port(c: Context): Int = sp(c).getInt("port", 8765)
    fun setPort(c: Context, v: Int) = sp(c).edit().putInt("port", v.coerceIn(1024, 65535)).apply()
}