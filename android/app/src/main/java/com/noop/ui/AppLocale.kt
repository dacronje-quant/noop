package com.noop.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * NOOP is English-only. Both the Application and the Activity wrap their base contexts through this
 * object so resources, plural rules and `Locale.getDefault()` formatting all run in English while
 * keeping the phone's regional conventions (date order, decimal separator): an English UI on a German
 * phone formats through `en_DE`. Twin of the iOS `AppLanguage.activeLocale`.
 */
object AppLocale {
    fun wrap(context: Context): Context {
        val locale = englishWithPhoneRegion()
        Locale.setDefault(locale)
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocales(LocaleList(locale))
        return context.createConfigurationContext(configuration)
    }

    private fun englishWithPhoneRegion(): Locale {
        val system = Resources.getSystem().configuration.locales
        val region = if (system.isEmpty) "" else system[0].country
        return if (region.isEmpty()) Locale.ENGLISH else Locale.Builder().setLanguage("en").setRegion(region).build()
    }
}
