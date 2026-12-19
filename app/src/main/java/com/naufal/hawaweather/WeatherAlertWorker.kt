package com.naufal.hawaweather

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class AlertContent(
    val notificationId: Int,
    val title: String,
    val body: String,
    val isRainAlert: Boolean,
)

object WeatherAlertLogic {
    private const val RAIN_COOLDOWN_MS = 6L * 60L * 60L * 1000L

    /**
     * Pure decision helper for weather notifications.
     * Returns null if no notification should be shown right now.
     */
    fun decideAlert(
        summary: ForecastSummary,
        cityLabel: String,
        nowMs: Long,
        hourOfDay: Int,
        dayOfYear: Int,
        lastRainAlertMs: Long,
        lastMorningDay: Int,
    ): AlertContent? {
        val tempStr = "${summary.current.temp.roundToInt()}°C"
        val feelsStr = "${summary.current.feels.roundToInt()}°C"
        val isRainLikely = summary.maxRainProbNext3h >= 60 ||
            summary.hasRainCodeNext3h ||
            Weather.isRainCode(summary.current.code)

        if (isRainLikely && (nowMs - lastRainAlertMs >= RAIN_COOLDOWN_MS)) {
            val probText = if (summary.maxRainProbNext3h > 0) {
                "Peluang hujan ${summary.maxRainProbNext3h}% dalam beberapa jam ke depan"
            } else {
                "Hujan terdeteksi di sekitar lokasi Anda"
            }
            return AlertContent(
                notificationId = 1001,
                title = "🌧️ Siap-siap Hujan di $cityLabel",
                body = "$probText ($tempStr). Jangan lupa bawa payung!",
                isRainAlert = true,
            )
        }

        if (hourOfDay in 6..9 && lastMorningDay != dayOfYear) {
            val icon = Weather.icon(summary.current.code)
            val cond = Weather.conditionName(summary.current.code)
            return AlertContent(
                notificationId = 1002,
                title = "$icon Cuaca Pagi di $cityLabel: $tempStr",
                body = "$cond, terasa seperti $feelsStr. Ketuk untuk lihat prakiraan hari ini.",
                isRainAlert = false,
            )
        }

        return null
    }
}

class WeatherAlertWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result {
        if (!hasNotificationPermission(applicationContext)) {
            return Result.success()
        }

        val (cityLabel, coords) = resolveLocation(applicationContext)
        val summary = Weather.fetchForecast(coords.first, coords.second)
            ?: return Result.retry()

        val prefs = applicationContext.getSharedPreferences(PREFS_ALERTS, Context.MODE_PRIVATE)
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val day = cal.get(Calendar.DAY_OF_YEAR)

        val alert = WeatherAlertLogic.decideAlert(
            summary = summary,
            cityLabel = cityLabel,
            nowMs = nowMs,
            hourOfDay = hour,
            dayOfYear = day,
            lastRainAlertMs = prefs.getLong(KEY_LAST_RAIN_MS, 0L),
            lastMorningDay = prefs.getInt(KEY_LAST_MORNING_DAY, -1),
        ) ?: return Result.success()

        showNotification(alert)

        prefs.edit().apply {
            if (alert.isRainAlert) {
                putLong(KEY_LAST_RAIN_MS, nowMs)
            } else {
                putInt(KEY_LAST_MORNING_DAY, day)
            }
        }.apply()

        return Result.success()
    }

    private fun showNotification(alert: AlertContent) {
        ensureChannel(applicationContext)
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            alert.notificationId,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(alert.title)
            .setContentText(alert.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(applicationContext).notify(alert.notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore safely.
        }
    }

    companion object {
        private const val WORK_NAME = "hawa_weather_alerts_periodic"
        private const val CHANNEL_ID = "hawa_weather_alerts"
        private const val PREFS_ALERTS = "hawa_weather_alerts_prefs"
        private const val KEY_LAST_RAIN_MS = "last_rain_alert_ms"
        private const val KEY_LAST_MORNING_DAY = "last_morning_day"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<WeatherAlertWorker>(3, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        private fun hasNotificationPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }

        private fun ensureChannel(context: Context) {
            val mgr = context.getSystemService(NotificationManager::class.java) ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Peringatan Cuaca & Hujan",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Ringkasan cuaca pagi dan peringatan potensi hujan di lokasi Anda"
            }
            mgr.createNotificationChannel(channel)
        }

        private fun resolveLocation(context: Context): Pair<String, Pair<Double, Double>> {
            val widgetPrefs = context.getSharedPreferences(HawaWidget.PREFS, Context.MODE_PRIVATE)
            for ((k, v) in widgetPrefs.all) {
                if (k.startsWith("city_") && v is String) {
                    val coords = HawaWidget.CITIES[v]
                    if (coords != null) return v to coords
                }
            }

            val hasLocation = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED

            if (hasLocation) {
                val lm = context.getSystemService(LocationManager::class.java)
                val loc = try {
                    lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                        ?: lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                } catch (_: SecurityException) {
                    null
                }
                if (loc != null) {
                    return "Lokasi Anda" to (loc.latitude to loc.longitude)
                }
            }

            return "Jakarta" to (HawaWidget.CITIES["Jakarta"] ?: (-6.2088 to 106.8456))
        }
    }
}
