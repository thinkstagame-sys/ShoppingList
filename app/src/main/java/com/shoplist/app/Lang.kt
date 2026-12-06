package com.shoplist.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import java.util.Locale

/** In-app language (English / Français / العربية). Without a choice, the phone language is used. */
object Lang {
    private const val PREFS = "shoplist"
    private const val KEY = "lang"

    /** Wraps a context so its resources use the chosen language (and RTL for Arabic). */
    fun wrap(base: Context): Context {
        val code = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return base
        val locale = if (code == "ar") Locale("ar", "TN") else Locale(code) // "TN" keeps 0-9 digits
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    fun set(context: Context, code: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, code).apply()
        context.findActivity()?.recreate()
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
