package com.ck.trendtakibi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat

object NotificationHelper {

    const val CHANNEL_SERVICE = "trend_monitor_service"
    const val CHANNEL_SIGNAL = "trend_signals_channel"
    const val CHANNEL_ALARM = "price_alarms_loud_channel"

    private var activePlayer: MediaPlayer? = null

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // 1. Arka Plan İzleme Servisi Kanalı (Sessiz / Düşük öncelik)
        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            "Arka Plan Trend & Alarm İzleme",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Uygulama kapalıyken sinyalleri ve fiyat alarmlarını takip eder."
            setShowBadge(false)
        }
        nm.createNotificationChannel(serviceChannel)

        // 2. Trend Sinyali Kanalı (AL / SAT bildirimleri)
        val signalSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val signalChannel = NotificationChannel(
            CHANNEL_SIGNAL,
            "Trend Sinyalleri (Heiken Ashi · EMA21)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Seçilen zaman diliminde AL veya SAT sinyali oluştuğunda bildirim verir."
            enableVibration(true)
            setSound(
                signalSound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        nm.createNotificationChannel(signalChannel)

        // 3. Gür Fiyat Alarmı Kanalı (Alarm ses kanalını kullanır, Rahatsız Etmeyin'i aşabilir)
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val alarmChannel = NotificationChannel(
            CHANNEL_ALARM,
            "Fiyat Alarmları (Yüksek Sesli)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Hedef fiyata ulaşıldığında uygulama kapalıyken bile gür alarm çalar."
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 700, 300, 700, 300, 900)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
            setSound(
                alarmSound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        nm.createNotificationChannel(alarmChannel)
    }

    fun buildServiceNotification(context: Context, statusText: String): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            context, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Trend Takibi Aktif")
            .setContentText(statusText)
            .setContentIntent(pendingOpen)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun showSignalNotification(context: Context, title: String, body: String, signalType: String) {
        ensureChannels(context)
        val prefs = context.getSharedPreferences("trend_takibi_prefs", Context.MODE_PRIVATE)
        val soundOn = prefs.getBoolean("sound_enabled", true)

        val openIntent = Intent(context, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            context, 10, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_SIGNAL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("🔔 $title")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingOpen)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (!soundOn) {
            builder.setSilent(true)
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify((System.currentTimeMillis() % 100000).toInt() + 2000, builder.build())
    }

    fun triggerLoudAlarm(context: Context, title: String, body: String) {
        ensureChannels(context)
        val prefs = context.getSharedPreferences("trend_takibi_prefs", Context.MODE_PRIVATE)
        val soundOn = prefs.getBoolean("sound_enabled", true)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            context, 20, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, AlarmStopReceiver::class.java)
        val pendingStop = PendingIntent.getBroadcast(
            context, 21, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("🚨 $title")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingOpen)
            .setFullScreenIntent(pendingOpen, true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .addAction(android.R.drawable.ic_lock_silent_mode, "Alarmı Sustur", pendingStop)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(9991, builder.build())

        if (soundOn) {
            playAlarmRingtone(context)
            vibratePhone(context)
        }
    }

    private fun playAlarmRingtone(context: Context) {
        stopRingtoneOnly()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val mp = MediaPlayer().apply {
                setDataSource(context, uri)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                isLooping = true
                prepare()
                start()
            }
            activePlayer = mp
        } catch (_: Exception) {
        }
    }

    private fun vibratePhone(context: Context) {
        try {
            val pattern = longArrayOf(0, 800, 300, 800, 300, 1000)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(pattern, -1)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun stopRingtoneOnly() {
        try {
            activePlayer?.stop()
            activePlayer?.release()
        } catch (_: Exception) {
        }
        activePlayer = null
    }

    fun stopLoudAlarm(context: Context) {
        stopRingtoneOnly()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(9991)
    }
}
