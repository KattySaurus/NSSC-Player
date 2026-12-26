package com.ssc.transmitter

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

object AppAppearance {
    const val PREF_KEY = "appearanceMode"
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    fun apply(context: Context) {
        val selected = context.getSharedPreferences("ssc_transmitter", Context.MODE_PRIVATE)
            .getString(PREF_KEY, SYSTEM)
        AppCompatDelegate.setDefaultNightMode(when (selected) {
            LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        })
    }
}
