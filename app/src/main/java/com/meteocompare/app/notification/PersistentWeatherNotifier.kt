package com.meteocompare.app.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.createBitmap
import com.meteocompare.app.MainActivity
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.WeatherTimeFormat
import com.meteocompare.app.core.locale.applyPersistedLocale
import com.meteocompare.app.core.locale.forecastConditionLabelRes
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.domain.model.ClockFormatPreference
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.publicForecastCondition
import com.meteocompare.app.widget.WidgetWeatherIconRenderer
import java.time.Instant
import kotlin.math.roundToInt

internal data class PersistentWeatherHour(val start: Instant, val temperature: Double?, val decision: ConditionDecision?, val probability: Int?, val night: Boolean)
internal data class PersistentWeatherSnapshot(
    val name: String, val zone: String? = null, val fetchedAt: Instant? = null,
    val temperature: Double? = null, val apparent: Double? = null,
    val current: ConditionDecision? = null, val probability: Int? = null,
    val min: Double? = null, val max: Double? = null, val wind: Double? = null,
    val convergence: Int? = null, val hours: List<PersistentWeatherHour> = emptyList(),
    val isNight: Boolean = false
)

internal class PersistentWeatherNotifier(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(NotificationManager::class.java)

    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return false
        val res = applyPersistedLocale(app)
        val name = res.getString(R.string.persistent_weather_title)
        val description = res.getString(R.string.persistent_weather_channel_desc)
        val existing = manager.getNotificationChannel(CHANNEL)
        if (existing == null || existing.name.toString() != name || existing.description != description) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW).apply {
                this.description = description
                setShowBadge(false)
            })
        }
        return manager.getNotificationChannel(CHANNEL)?.let { it.importance != NotificationManager.IMPORTANCE_NONE } == true
    }

    @SuppressLint("MissingPermission")
    fun post(key: String, notification: Notification): Boolean {
        if (!canPost()) return false
        manager.notify(PersistentWeatherStore.tag(key), PersistentWeatherStore.NOTIFICATION_ID, notification)
        return true
    }

    fun activeKeys(): Set<String> = manager.activeNotifications.asSequence()
        .filter { it.id == PersistentWeatherStore.NOTIFICATION_ID }
        .mapNotNull { it.tag?.takeIf { tag -> tag.startsWith("persistent_weather:") }?.removePrefix("persistent_weather:") }
        .toSet()

    private fun uri(key: String): Uri = Uri.Builder().scheme("meteocompare").authority("persistent-weather").appendPath(key).build()
    private fun action(key: String, action: String): PendingIntent = PendingIntent.getBroadcast(app, 0,
        Intent(app, PersistentWeatherReceiver::class.java).setAction(action).setData(uri(key)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun open(key: String): PendingIntent = PendingIntent.getActivity(app, 0,
        Intent(app, MainActivity::class.java).setAction(PersistentWeatherReceiver.OPEN).setData(uri(key))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun build(key: String, snapshot: PersistentWeatherSnapshot, settings: PersistentWeatherSettings, units: WeatherUnits, clock: ClockFormatPreference): Notification {
        val res = applyPersistedLocale(app)
        val locale = res.resources.configuration.locales[0]
        fun temp(v: Double?) = units.temp(v, locale = locale)
        fun label(d: ConditionDecision?) = res.getString(forecastConditionLabelRes(d?.condition, d))
        fun chance(p: Int?, d: ConditionDecision?) = com.meteocompare.app.domain.util.displayPrecipitationLabel(p, d?.precipitationProbabilityRaw)
            ?.let { res.getString(R.string.public_precip_probability) + " $it" }
        val title = listOfNotNull(snapshot.name, snapshot.temperature?.let { temp(it) }).joinToString(" · ")
        val condition = if (snapshot.current == null) res.getString(R.string.condition_forecast_unavailable) else label(snapshot.current)
        val text = listOfNotNull(condition, snapshot.apparent?.let { res.getString(R.string.apparent_temperature_summary, temp(it)) }, chance(snapshot.probability, snapshot.current)).joinToString(" · ")
        val zone = resolveZoneOrUtc(snapshot.zone)
        val public = publicForecastCondition(snapshot.current?.condition, snapshot.current)
        fun color(id: Int) = ContextCompat.getColor(res, id)
        val rainColor = color(R.color.notification_text_precipitation)
        val zeroProbabilityColor = color(R.color.notification_text_probability_zero)
        fun probabilityColor(probability: Int?) = if (probability == null || probability == 0) zeroProbabilityColor else rainColor
        val accentRes = if (snapshot.isNight && public.condition in setOf(WeatherCondition.CLEAR, WeatherCondition.MAINLY_CLEAR, WeatherCondition.VEILED))
            R.color.notification_accent_default else weatherAccentColorRes(public.condition)
        val conditionColor = when (public.condition) {
            WeatherCondition.CLEAR, WeatherCondition.MAINLY_CLEAR, WeatherCondition.VEILED ->
                color(if (snapshot.isNight) R.color.notification_text_info else R.color.notification_text_weather)
            WeatherCondition.THUNDERSTORM -> color(R.color.notification_text_low_confidence)
            WeatherCondition.RAIN, WeatherCondition.RAIN_SHOWERS, WeatherCondition.DRIZZLE,
            WeatherCondition.FREEZING_RAIN, WeatherCondition.SNOW, WeatherCondition.SNOW_SHOWERS,
            WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN,
            WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN -> rainColor
            else -> null // Neutral sky and unavailable text follow the system template.
        }
        val freshness = snapshot.fetchedAt?.let { res.getString(R.string.persistent_weather_data_time, WeatherTimeFormat.dateClock(locale, clock).format(it.atZone(zone))) }
            ?: res.getString(R.string.persistent_weather_no_data).takeIf { snapshot.temperature == null && snapshot.current == null }
        val compactFreshness = snapshot.fetchedAt?.let { res.getString(R.string.persistent_weather_data_time, WeatherTimeFormat.shortDateClock(locale, clock).format(it.atZone(zone))) } ?: freshness
        val expanded = RemoteViews(app.packageName, R.layout.notification_persistent_weather_expanded).apply {
            setTextViewText(R.id.persistent_weather_expanded_title, snapshot.name)
            setViewVisibility(R.id.persistent_weather_current_icon, if (snapshot.current == null) View.GONE else View.VISIBLE)
            snapshot.current?.let {
                setImageViewBitmap(R.id.persistent_weather_current_icon, WidgetWeatherIconRenderer.render(it.condition, 96, snapshot.isNight, it))
            }
            setTextViewText(R.id.persistent_weather_expanded_temperature, temp(snapshot.temperature))
            setTextViewText(R.id.persistent_weather_expanded_condition, emphasis(condition, conditionColor))
            setTextViewText(R.id.persistent_weather_freshness, freshness.orEmpty())
            setViewVisibility(R.id.persistent_weather_freshness, if (freshness == null) View.GONE else View.VISIBLE)

            // RemoteViews are inflated by SystemUI, not the app's localized Compose context.
            setTextViewText(R.id.persistent_weather_apparent_label, res.getString(R.string.apparent_temperature_widget_prefix))
            setTextViewText(R.id.persistent_weather_probability_label, res.getString(R.string.persistent_weather_precip_short))
            setTextViewText(R.id.persistent_weather_min_label, res.getString(R.string.today_summary_temp_min_short))
            setTextViewText(R.id.persistent_weather_max_label, res.getString(R.string.today_summary_temp_max_short))
            setTextViewText(R.id.persistent_weather_wind_label, res.getString(R.string.metric_wind))
            setTextViewText(R.id.persistent_weather_convergence_label, res.getString(R.string.persistent_weather_agreement_short))
            // Separate values and labels, rather than a single ellipsized summary sentence.
            setTextViewText(R.id.persistent_weather_apparent, temp(snapshot.apparent))
            setViewVisibility(R.id.persistent_weather_apparent_group, if (snapshot.apparent == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.persistent_weather_probability, com.meteocompare.app.domain.util.displayPrecipitationLabel(snapshot.probability, snapshot.current?.precipitationProbabilityRaw).orEmpty())
            setTextColor(R.id.persistent_weather_probability, probabilityColor(snapshot.probability))
            chance(snapshot.probability, snapshot.current)?.let { setContentDescription(R.id.persistent_weather_probability, it) }
            setViewVisibility(R.id.persistent_weather_probability_group, if (snapshot.probability == null) View.GONE else View.VISIBLE)
            val convergence = snapshot.convergence?.takeIf { settings.convergence }
            setViewVisibility(R.id.persistent_weather_current_metrics, if (snapshot.apparent == null && snapshot.probability == null && convergence == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.persistent_weather_min, temp(snapshot.min))
            setTextViewText(R.id.persistent_weather_max, temp(snapshot.max))
            setViewVisibility(R.id.persistent_weather_range_group, if (snapshot.min == null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.persistent_weather_max_group, if (snapshot.max == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.persistent_weather_wind, snapshot.wind?.let { units.speed(it, locale) }.orEmpty())
            snapshot.wind?.let { setContentDescription(R.id.persistent_weather_wind, res.getString(R.string.persistent_weather_wind, units.speed(it, locale))) }
            setViewVisibility(R.id.persistent_weather_wind_group, if (snapshot.wind == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.persistent_weather_convergence, convergence?.let { "$it%" }.orEmpty())
            convergence?.let {
                setTextColor(R.id.persistent_weather_convergence, color(convergenceColorRes(it)))
                setContentDescription(R.id.persistent_weather_convergence_group, res.getString(R.string.metric_agreement, it))
            }
            setViewVisibility(R.id.persistent_weather_convergence_group, if (convergence == null) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.persistent_weather_daily_metrics, if (snapshot.min != null || snapshot.max != null || snapshot.wind != null) View.VISIBLE else View.GONE)

            val hours = if (settings.hourly) snapshot.hours.take(6) else emptyList()
            setViewVisibility(R.id.persistent_weather_hour_row_0, if (hours.isEmpty()) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.persistent_weather_hour_row_1, if (hours.size <= 3) View.GONE else View.VISIBLE)
            val cells = intArrayOf(R.id.persistent_weather_cell_0, R.id.persistent_weather_cell_1, R.id.persistent_weather_cell_2, R.id.persistent_weather_cell_3, R.id.persistent_weather_cell_4, R.id.persistent_weather_cell_5)
            val icons = intArrayOf(R.id.persistent_weather_icon_0, R.id.persistent_weather_icon_1, R.id.persistent_weather_icon_2, R.id.persistent_weather_icon_3, R.id.persistent_weather_icon_4, R.id.persistent_weather_icon_5)
            val labels = intArrayOf(R.id.persistent_weather_hour_0, R.id.persistent_weather_hour_1, R.id.persistent_weather_hour_2, R.id.persistent_weather_hour_3, R.id.persistent_weather_hour_4, R.id.persistent_weather_hour_5)
            val temperatures = intArrayOf(R.id.persistent_weather_temperature_0, R.id.persistent_weather_temperature_1, R.id.persistent_weather_temperature_2, R.id.persistent_weather_temperature_3, R.id.persistent_weather_temperature_4, R.id.persistent_weather_temperature_5)
            val probabilities = intArrayOf(R.id.persistent_weather_probability_0, R.id.persistent_weather_probability_1, R.id.persistent_weather_probability_2, R.id.persistent_weather_probability_3, R.id.persistent_weather_probability_4, R.id.persistent_weather_probability_5)
            val exactTimeFormat = WeatherTimeFormat.clock(locale, clock)
            val shortHourFormat = WeatherTimeFormat.hour(locale, clock)
            val twelveHour = WeatherTimeFormat.usesTwelveHourClock(locale, clock)
            for (index in cells.indices) {
                val hour = hours.getOrNull(index)
                setViewVisibility(cells[index], if (hour == null) View.INVISIBLE else View.VISIBLE)
                if (hour == null) continue
                val local = hour.start.atZone(zone)
                // Omit :00 in the 12-hour format only. Preserve fractional hours at DST transitions.
                val time = if (twelveHour && local.minute == 0) shortHourFormat.format(local) else exactTimeFormat.format(local)
                setTextViewText(labels[index], time)
                setTextViewText(temperatures[index], temp(hour.temperature))
                setTextViewText(probabilities[index], com.meteocompare.app.domain.util.displayPrecipitationLabel(hour.probability, hour.decision?.precipitationProbabilityRaw) ?: "—")
                setTextColor(probabilities[index], probabilityColor(hour.probability))
                setImageViewBitmap(icons[index], WidgetWeatherIconRenderer.render(hour.decision?.condition, 64, hour.night, hour.decision))
                setContentDescription(cells[index], listOfNotNull(exactTimeFormat.format(local), label(hour.decision), temp(hour.temperature), chance(hour.probability, hour.decision)).joinToString(" · "))
            }
        }
        // Native collapsed template: keep it compatible with the platform's tight height.
        val compactTitle = emphasis(title)
        val compactText = SpannableString(text).apply {
            if (condition.isNotEmpty()) {
                setSpan(StyleSpan(Typeface.BOLD), 0, condition.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                conditionColor?.let { setSpan(ForegroundColorSpan(it), 0, condition.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
            chance(snapshot.probability, snapshot.current)?.let { risk ->
                val start = text.lastIndexOf(risk)
                if (start >= 0) setSpan(ForegroundColorSpan(probabilityColor(snapshot.probability)), start, start + risk.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val builder = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_meteocompare)
            .setContentTitle(compactTitle).setContentText(compactText)
            .setSubText(compactFreshness)
            .setColor(color(accentRes))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            // Current position and favorite names are private on a secure lock screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true).setAutoCancel(false).setOnlyAlertOnce(true).setSilent(true)
            .setShowWhen(false)
            .setContentIntent(open(key)).setDeleteIntent(action(key, PersistentWeatherReceiver.DISMISS))
            .addAction(R.drawable.ic_stat_meteocompare, res.getString(R.string.action_refresh), action(key, PersistentWeatherReceiver.REFRESH))
            .addAction(R.drawable.ic_stat_meteocompare, res.getString(R.string.persistent_weather_open), open(key))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomBigContentView(expanded)
        // Keep the weather icon inside the custom header: the system large icon reserves a side column.
        if (settings.temperatureIcon) snapshot.temperature?.takeIf { it.isFinite() }?.let {
            builder.setSmallIcon(IconCompat.createWithBitmap(temperatureBitmap(units.temperature(it).roundToInt())))
        }
        return builder.build()
    }

    companion object {
        const val CHANNEL = "persistent_weather_v1"

        private fun emphasis(text: String, color: Int? = null): CharSequence = SpannableString(text).apply {
            if (text.isNotEmpty()) {
                setSpan(StyleSpan(Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                color?.let { setSpan(ForegroundColorSpan(it), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
        }

        // Same convergence bands as ConfidenceTone (descriptive, not accuracy).
        internal fun convergenceColorRes(percent: Int): Int = when {
            percent >= 80 -> R.color.notification_text_convergence_high
            percent >= 50 -> R.color.notification_text_convergence_medium
            else -> R.color.notification_text_low_confidence
        }

        /** Transparent, monochrome alpha mask, as required by Android status icons. */
        internal fun temperatureBitmap(value: Int): Bitmap {
            val bitmap = createBitmap(72, 72, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val text = value.toString() + "°"
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; textSize = 48f
                if (measureText(text) > 68f) textSize *= 68f / measureText(text)
            }
            canvas.drawText(text, 36f, 36f - (paint.ascent() + paint.descent()) / 2f, paint)
            return bitmap
        }
    }
}
