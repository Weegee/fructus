// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import de.wg.fructus.R
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/**
 * The app's language, as Android keeps it per app: the settings page and Android's own settings show the same
 * choice, and nothing is stored here. The languages come from res/xml/locales_config.xml.
 */
object AppLanguage {
    private const val ANDROID = "http://schemas.android.com/apk/res/android"

    /** The language tags the app has texts for. */
    fun offered(context: Context): List<String> = context.resources.getXml(R.xml.locales_config).use { xml ->
        buildList {
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.name == "locale") xml.getAttributeValue(ANDROID, "name")?.let(::add)
            }
        }
    }

    /** The chosen tag, or null for the system's language. */
    fun chosen(context: Context): String? {
        val locales = manager(context).applicationLocales
        if (locales.isEmpty) return null
        val language = locales[0].language
        // Android's settings may add a region; the row shows the language it belongs to.
        return offered(context).firstOrNull { Locale.forLanguageTag(it).language == language } ?: locales[0].toLanguageTag()
    }

    /** Chooses [tag], or the system's language for null. Android recreates the activity. */
    fun choose(context: Context, tag: String?) {
        manager(context).applicationLocales = if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }

    /** A language in its own words: "English", "Deutsch". */
    fun nameOf(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    }

    private fun manager(context: Context) = context.getSystemService(LocaleManager::class.java)
}
