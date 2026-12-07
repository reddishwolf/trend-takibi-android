package com.ck.trendtakibi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.getcapacitor.BridgeActivity

class MainActivity : BridgeActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // WebView ayarları ve JavaScript köprüsü
        bridge?.webView?.settings?.apply {
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptEnabled = true
            mediaPlaybackRequiresUserGesture = false
        }
        bridge?.webView?.addJavascriptInterface(WebAppBridge(), "AndroidBridge")

        requestRequiredPermissions()
        startMonitorService()
    }

    override fun onResume() {
        super.onResume()
        // Arka planda tek seferlik alarm tetiklendiyse güncel listeyi WebView'e aktar
        val prefs = getSharedPreferences("trend_takibi_prefs", Context.MODE_PRIVATE)
        val alarmsJson = prefs.getString("alarms_json", null)
        if (!alarmsJson.isNullOrEmpty()) {
            val escaped = alarmsJson.replace("\\", "\\\\").replace("'", "\\'")
            bridge?.webView?.post {
                bridge?.webView?.evaluateJavascript(
                    "if(window.onNativeAlarmUpdated) window.onNativeAlarmUpdated('$escaped');",
                    null
                )
            }
        }
    }

    private fun requestRequiredPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }

        // Uygulama kapalıyken sistemin arka plan servisini öldürmemesi için pil optimizasyonu muafiyeti iste
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                try {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun startMonitorService() {
        val intent = Intent(this, TrendMonitorService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    inner class WebAppBridge {
        @JavascriptInterface
        fun syncState(jsonPayload: String) {
            val prefs = getSharedPreferences("trend_takibi_prefs", Context.MODE_PRIVATE)
            prefs.edit().putString("state_json", jsonPayload).apply()
            // Servisi güncel verilerle anında uyar
            val intent = Intent(this@MainActivity, TrendMonitorService::class.java).apply {
                action = TrendMonitorService.ACTION_SYNC
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }

        @JavascriptInterface
        fun sendSignalNotification(title: String, body: String, signalType: String) {
            NotificationHelper.showSignalNotification(this@MainActivity, title, body, signalType)
        }

        @JavascriptInterface
        fun triggerNativeAlarm(title: String, body: String) {
            NotificationHelper.triggerLoudAlarm(this@MainActivity, title, body)
        }

        @JavascriptInterface
        fun stopNativeAlarm() {
            NotificationHelper.stopLoudAlarm(this@MainActivity)
        }
    }
}
