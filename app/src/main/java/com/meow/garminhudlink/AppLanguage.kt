package com.meow.garminhudlink

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import com.meow.garminhudlink.bt.HudPrefs
import java.util.Locale

/**
 * In-app language override (1.3, second-user request). "system" follows Android (including
 * Android 13+ per-app language via localeConfig); en/pl/de wrap the activity base context
 * with that locale, so it works on every supported API without AppCompat or LocaleManager.
 */
object AppLanguage {
    const val SYSTEM = "system"
    val supported: List<String> = listOf(SYSTEM, "en", "pl", "de")

    fun normalize(tag: String?): String = if (tag in supported) tag!! else SYSTEM

    fun currentTag(context: Context): String = normalize(HudPrefs(context).appLanguage)

    /** Wrap the activity base context for an explicit in-app language. */
    fun wrap(base: Context): Context {
        val tag = currentTag(base)
        if (tag == SYSTEM) return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** Persist the choice and recreate the activity so every string updates immediately. */
    fun set(context: Context, tag: String) {
        val safe = normalize(tag)
        if (currentTag(context) == safe) return
        HudPrefs(context).appLanguage = safe
        // Refresh the status notification language right away (service is not recreated).
        HudService.repost(context)
        context.findActivity()?.recreate()
    }

    private fun Context.findActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return c as? Activity
    }
}
