package com.meteocompare.app.core.locale

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.LanguagePreference
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

class LocaleUtilsTest {
    private lateinit var context: Context
    private lateinit var originalLocale: Locale

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        originalLocale = Locale.getDefault()
        localePreferences(context).edit().clear().commit()
        refreshPersistedLocaleCache(context)
    }

    @After
    fun tearDown() {
        localePreferences(context).edit().clear().commit()
        refreshPersistedLocaleCache(context)
        Locale.setDefault(originalLocale)
    }

    @Test
    fun no_persisted_language_returns_original_context() {
        assertSame(context, applyPersistedLocale(context))
    }

    @Test
    fun persisted_language_updates_context_resources_and_default_locale() {
        localePreferences(context).edit()
            .putString(LOCALE_LANGUAGE_TAG_KEY, "en")
            .commit()
        refreshPersistedLocaleCache(context)

        val localized = applyPersistedLocale(context)

        assertEquals("en", localized.resources.configuration.locales[0].language)
        assertEquals("en", Locale.getDefault().language)
    }

    @Test
    fun persisted_language_localizes_detailed_forecast_title() {
        persistLocalePreference(context, "fr")
        val french = applyPersistedLocale(context)
        assertEquals(
            "Prévisions détaillées",
            french.getString(R.string.forecast_tables_section)
        )

        persistLocalePreference(context, "en")
        val english = applyPersistedLocale(context)
        assertEquals(
            "Detailed forecasts",
            english.getString(R.string.forecast_tables_section)
        )
    }

    @Test
    fun spanish_german_italian_turkish_and_russian_resources_are_resolved() {
        val expected = mapOf(
            "es" to "Previsiones detalladas",
            "de" to "Detaillierte Vorhersagen",
            "it" to "Previsioni dettagliate",
            "tr" to "Ayrıntılı tahminler",
            "ru" to "Подробные прогнозы"
        )

        expected.forEach { (tag, title) ->
            persistLocalePreference(context, tag)
            val localized = applyPersistedLocale(context)

            assertEquals(tag, localized.resources.configuration.locales[0].language)
            assertEquals(title, localized.getString(R.string.forecast_tables_section))
        }
    }

    @Test
    fun russian_resources_and_plural_categories_resolve_after_persisting() {
        persistLocalePreference(context, "ru")
        refreshPersistedLocaleCache(context)
        val russian = applyPersistedLocale(context)
        assertEquals(LanguagePreference.RUSSIAN, currentPersistedLanguagePreference(context))
        assertEquals("ru", Locale.getDefault().language)
        assertEquals("Погода", russian.getString(R.string.widget_label_weather))
        assertEquals("Обновить устаревшие прогнозы", russian.getString(R.string.home_manual_refresh_stale))
        for ((count, text) in mapOf(1 to "1 модель", 2 to "2 модели", 5 to "5 моделей", 11 to "11 моделей", 21 to "21 модель", 22 to "22 модели", 25 to "25 моделей")) {
            assertEquals(text, russian.resources.getQuantityString(R.plurals.forecast_insights_models, count, count))
        }
    }

    @Test
    fun turkish_unavailable_rain_risk_is_not_presented_as_no_risk() {
        persistLocalePreference(context, "tr")
        val turkish = applyPersistedLocale(context)

        assertEquals(
            "Yağış riski bilgisi mevcut değil.",
            turkish.getString(R.string.metric_calc_rain_probability_unknown)
        )
    }

    @Test
    fun persisted_language_updates_memory_cache_immediately() {
        persistLocalePreference(context, "en")

        // Modifier le disque directement simule une valeur devenue différente
        // sans passer par l'API de persistance. applyPersistedLocale doit garder
        // le cache "en" et ne pas relire SharedPreferences sur ce chemin.
        localePreferences(context).edit()
            .putString(LOCALE_LANGUAGE_TAG_KEY, "fr")
            .commit()

        val localized = applyPersistedLocale(context)

        assertEquals("en", localized.resources.configuration.locales[0].language)
    }

    @Test
    fun forced_language_then_system_restores_context_default_locale() {
        val systemLanguage = context.resources.configuration.locales[0].language
        val forcedTag = if (systemLanguage == "fr") "en" else "fr"

        persistLocalePreference(context, forcedTag)
        applyPersistedLocale(context)
        assertEquals(forcedTag, Locale.getDefault().language)

        persistLocalePreference(context, null)
        val restored = applyPersistedLocale(context)

        assertSame(context, restored)
        assertEquals(systemLanguage, Locale.getDefault().language)
    }
}
