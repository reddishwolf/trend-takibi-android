package com.ck.trendtakibi

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.concurrent.TimeUnit

class TrendMonitorService : Service() {

    companion object {
        const val ACTION_SYNC = "com.ck.trendtakibi.SYNC_STATE"
        private const val SERVICE_NOTIF_ID = 1001
        private const val OZ = 31.1034768
        private val SPOT_HOSTS = listOf(
            "https://data-api.binance.vision",
            "https://api.binance.com",
            "https://api1.binance.com",
            "https://api2.binance.com"
        )
        private val FUT_HOSTS = listOf(
            "https://fapi.binance.com",
            "https://fapi1.binance.com"
        )
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private var pairs = listOf("BTCUSDT", "ETHUSDT", "BTCTRY", "ETHTRY")
    private var tf = "1d"
    private var soundEnabled = true
    private var alarms = mutableListOf<AlarmItem>()
    private val lastSignals = mutableMapOf<String, String>() // "tf|SYM" -> "AL" / "SAT"
    private var lastIndCheckMs = 0L

    data class AlarmItem(
        val id: String,
        val symbol: String,
        val dir: String,
        val target: Double,
        val repeat: Boolean,
        var enabled: Boolean,
        val note: String,
        val createdAt: String,
        var lastTriggeredAt: String?
    )

    override fun onCreate() {
        super.onCreate()
        loadStateFromPrefs()
        startForeground(
            SERVICE_NOTIF_ID,
            NotificationHelper.buildServiceNotification(this, buildStatusSummary())
        )
        startLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        loadStateFromPrefs()
        updateServiceNotification()
        if (intent?.action == ACTION_SYNC) {
            lastIndCheckMs = 0L // Yeni zaman dilimi seçildiyse hemen kontrol et
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun buildStatusSummary(): String {
        val activeAlarms = alarms.count { it.enabled }
        return "Zaman Dilimi: ${tfLabel(tf)} · ${pairs.size} Parite · $activeAlarms Aktif Alarm"
    }

    private fun updateServiceNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(SERVICE_NOTIF_ID, NotificationHelper.buildServiceNotification(this, buildStatusSummary()))
    }

    private fun loadStateFromPrefs() {
        val prefs = getSharedPreferences("trend_takibi_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("state_json", null) ?: return
        try {
            val obj = JSONObject(raw)
            tf = obj.optString("tf", "1d")
            soundEnabled = obj.optBoolean("sound", true)
            prefs.edit().putBoolean("sound_enabled", soundEnabled).apply()

            val pArr = obj.optJSONArray("pairs")
            if (pArr != null) {
                val list = mutableListOf<String>()
                for (i in 0 until pArr.length()) {
                    val s = pArr.optString(i).uppercase(Locale.US)
                    if (s.isNotEmpty()) list.add(s)
                }
                if (list.isNotEmpty()) pairs = list
            }

            val aArr = obj.optJSONArray("alarms")
            val parsedAlarms = mutableListOf<AlarmItem>()
            if (aArr != null) {
                for (i in 0 until aArr.length()) {
                    val a = aArr.getJSONObject(i)
                    parsedAlarms.add(
                        AlarmItem(
                            id = a.optString("id"),
                            symbol = a.optString("symbol").uppercase(Locale.US),
                            dir = a.optString("dir", "above"),
                            target = a.optDouble("target", 0.0),
                            repeat = a.optBoolean("repeat", false),
                            enabled = a.optBoolean("enabled", true),
                            note = a.optString("note", ""),
                            createdAt = a.optString("createdAt", ""),
                            lastTriggeredAt = if (a.isNull("lastTriggeredAt")) null else a.optString("lastTriggeredAt")
                        )
                    )
                }
            }
            alarms = parsedAlarms
        } catch (_: Exception) {
        }
    }

    private fun saveAlarmsBackToPrefs() {
        val prefs = getSharedPreferences("trend_takibi_prefs", Context.MODE_PRIVATE)
        val arr = JSONArray()
        for (a in alarms) {
            val o = JSONObject().apply {
                put("id", a.id)
                put("symbol", a.symbol)
                put("dir", a.dir)
                put("target", a.target)
                put("repeat", a.repeat)
                put("enabled", a.enabled)
                put("note", a.note)
                put("createdAt", a.createdAt)
                put("lastTriggeredAt", a.lastTriggeredAt ?: JSONObject.NULL)
            }
            arr.put(o)
        }
        prefs.edit().putString("alarms_json", arr.toString()).apply()

        // state_json içindeki alarmları da güncelle
        val stateRaw = prefs.getString("state_json", null)
        if (!stateRaw.isNullOrEmpty()) {
            try {
                val st = JSONObject(stateRaw)
                st.put("alarms", arr)
                prefs.edit().putString("state_json", st.toString()).apply()
            } catch (_: Exception) {
            }
        }
    }

    private fun startLoop() {
        scope.launch {
            while (isActive) {
                try {
                    val livePrices = fetchAllNeededPrices()
                    if (livePrices.isNotEmpty()) {
                        evaluateAlarms(livePrices)
                    }

                    val now = System.currentTimeMillis()
                    if (now - lastIndCheckMs >= 45_000L) {
                        lastIndCheckMs = now
                        evaluateTrendSignals()
                    }
                } catch (_: Exception) {
                }
                delay(4_000L) // 4 saniyede bir fiyat & alarm kontrolü
            }
        }
    }

    private fun isFut(sym: String) = sym == "XAUUSDT" || sym == "XAGUSDT"
    private fun isSyn(sym: String) = sym in listOf("XAUTRY", "XAGTRY", "GAUTRY", "GAGTRY")

    private fun fetchAllNeededPrices(): Map<String, Double> {
        val needed = (pairs + alarms.filter { it.enabled }.map { it.symbol }).toSet()
        if (needed.isEmpty()) return emptyMap()

        val spotSet = mutableSetOf<String>()
        val futSet = mutableSetOf<String>()
        for (s in needed) {
            when {
                isSyn(s) -> {
                    futSet.add(if (s.startsWith("XAU") || s.startsWith("GAU")) "XAUUSDT" else "XAGUSDT")
                    spotSet.add("USDTTRY")
                }
                isFut(s) -> futSet.add(s)
                else -> spotSet.add(s)
            }
        }

        val prices = mutableMapOf<String, Double>()

        for (s in spotSet) {
            val p = fetchSingleTicker(s, false)
            if (p != null && p > 0) prices[s] = p
        }
        for (s in futSet) {
            val p = fetchSingleTicker(s, true)
            if (p != null && p > 0) prices[s] = p
        }

        val usdtTry = prices["USDTTRY"]
        if (usdtTry != null && usdtTry > 0) {
            prices["XAUUSDT"]?.let { xau ->
                prices["XAUTRY"] = xau * usdtTry
                prices["GAUTRY"] = (xau / OZ) * usdtTry
            }
            prices["XAGUSDT"]?.let { xag ->
                prices["XAGTRY"] = xag * usdtTry
                prices["GAGTRY"] = (xag / OZ) * usdtTry
            }
        }
        return prices
    }

    private fun fetchSingleTicker(sym: String, fut: Boolean): Double? {
        val hosts = if (fut) FUT_HOSTS else SPOT_HOSTS
        val path = if (fut) "/fapi/v1/ticker/price?symbol=$sym" else "/api/v3/ticker/price?symbol=$sym"
        for (h in hosts) {
            try {
                val req = Request.Builder().url(h + path).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string() ?: return@use
                        return JSONObject(body).optDouble("price", 0.0)
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun evaluateAlarms(prices: Map<String, Double>) {
        var changed = false
        val triggeredList = mutableListOf<String>()

        for (a in alarms) {
            if (!a.enabled) continue
            val cur = prices[a.symbol] ?: continue
            val hit = if (a.dir == "below") cur <= a.target else cur >= a.target
            if (hit) {
                changed = true
                a.lastTriggeredAt = java.time.Instant.now().toString()
                if (!a.repeat) a.enabled = false
                val op = if (a.dir == "below") "≤" else "≥"
                val notePart = if (a.note.isNotEmpty()) " · ${a.note}" else ""
                triggeredList.add("${a.symbol} $op ${fmtPx(a.target)} (Canlı: ${fmtPx(cur)})$notePart")
            }
        }

        if (changed) {
            saveAlarmsBackToPrefs()
            updateServiceNotification()
            val title = "Fiyat Alarmı: ${triggeredList.first()}"
            val desc = triggeredList.joinToString("
")
            NotificationHelper.triggerLoudAlarm(this, title, desc)
        }
    }

    private fun evaluateTrendSignals() {
        val currentTf = tf
        val changedSignals = mutableListOf<String>()

        for (sym in pairs) {
            val sig = computeHeikenAshiEma21Signal(sym, currentTf) ?: continue
            val key = "$currentTf|$sym"
            val prev = lastSignals[key]
            lastSignals[key] = sig
            if (prev != null && prev != sig) {
                changedSignals.add("$sym → $sig (${tfLabel(currentTf)})")
            }
        }

        if (changedSignals.isNotEmpty()) {
            NotificationHelper.showSignalNotification(
                this,
                "Trend Sinyali Değişti (${tfLabel(currentTf)})",
                changedSignals.joinToString(" · "),
                "SIGNAL"
            )
        }
    }

    private fun computeHeikenAshiEma21Signal(sym: String, tfVal: String): String? {
        val rawKlines = fetchKlines(sym, tfVal) ?: return null
        val now = System.currentTimeMillis()
        val closed = rawKlines.filter { it[6] < now.toDouble() }
        if (closed.size < 22) return null

        // Heiken Ashi kapanış serisi
        val haClose = DoubleArray(closed.size)
        var po = 0.0
        var pc = 0.0
        for (i in closed.indices) {
            val o = closed[i][1]
            val h = closed[i][2]
            val l = closed[i][3]
            val c = closed[i][4]
            val hc = (o + h + l + c) / 4.0
            val ho = if (i == 0) (o + c) / 2.0 else (po + pc) / 2.0
            po = ho
            pc = hc
            haClose[i] = hc
        }

        // EMA 21
        val n = 21
        val alpha = 2.0 / (n + 1.0)
        var ema = 0.0
        for (i in 0 until n) ema += haClose[i]
        ema /= n

        var lastSig: String? = null
        for (i in n until haClose.size) {
            ema = haClose[i] * alpha + ema * (1.0 - alpha)
            val s = if (haClose[i] > ema) "AL" else if (haClose[i] < ema) "SAT" else null
            if (s != null) lastSig = s
        }
        return lastSig
    }

    private fun fetchKlines(sym: String, tfVal: String): List<DoubleArray>? {
        if (tfVal == "3h") {
            val k1h = fetchKlines(sym, "1h") ?: return null
            return merge3h(k1h)
        }
        val limit = if (tfVal == "1h") 300 else 150
        val q = "&interval=$tfVal&limit=$limit"

        if (isFut(sym)) {
            return requestKlineArray("/fapi/v1/klines?symbol=$sym$q", true)
        }
        if (isSyn(sym)) {
            val base = if (sym.startsWith("XAU") || sym.startsWith("GAU")) "XAUUSDT" else "XAGUSDT"
            val factor = if (sym.startsWith("GAU") || sym.startsWith("GAG")) 1.0 / OZ else 1.0
            val kb = requestKlineArray("/fapi/v1/klines?symbol=$base$q", true) ?: return null
            val kt = requestKlineArray("/api/v3/klines?symbol=USDTTRY$q", false) ?: return null
            val tryMap = kt.associate { it[0].toLong() to it[4] }
            return kb.mapNotNull { k ->
                val rate = tryMap[k[0].toLong()] ?: return@mapNotNull null
                val mult = rate * factor
                doubleArrayOf(k[0], k[1] * mult, k[2] * mult, k[3] * mult, k[4] * mult, k[5], k[6])
            }
        }
        return requestKlineArray("/api/v3/klines?symbol=$sym$q", false)
    }

    private fun merge3h(k: List<DoubleArray>): List<DoubleArray> {
        val step = 3.0 * 3600_000.0
        val out = mutableListOf<DoubleArray>()
        for (x in k) {
            val t = x[0] - (x[0] % step)
            val last = out.lastOrNull()
            if (last != null && last[0] == t) {
                last[2] = maxOf(last[2], x[2])
                last[3] = minOf(last[3], x[3])
                last[4] = x[4]
            } else {
                out.add(doubleArrayOf(t, x[1], x[2], x[3], x[4], 0.0, t + step - 1.0))
            }
        }
        if (k.isNotEmpty() && out.isNotEmpty() && k[0][0] != out[0][0]) {
            out.removeAt(0)
        }
        return out
    }

    private fun requestKlineArray(path: String, fut: Boolean): List<DoubleArray>? {
        val hosts = if (fut) FUT_HOSTS else SPOT_HOSTS
        for (h in hosts) {
            try {
                val req = Request.Builder().url(h + path).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string() ?: return@use)
                        val list = ArrayList<DoubleArray>(arr.length())
                        for (i in 0 until arr.length()) {
                            val row = arr.getJSONArray(i)
                            list.add(
                                doubleArrayOf(
                                    row.getDouble(0),
                                    row.getString(1).toDouble(),
                                    row.getString(2).toDouble(),
                                    row.getString(3).toDouble(),
                                    row.getString(4).toDouble(),
                                    row.getString(5).toDouble(),
                                    row.getDouble(6)
                                )
                            )
                        }
                        return list
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun tfLabel(t: String) = when (t) {
        "1h" -> "1 saat"
        "2h" -> "2 saat"
        "3h" -> "3 saat"
        "4h" -> "4 saat"
        "8h" -> "8 saat"
        "1d" -> "Gün"
        "1w" -> "Hafta"
        "1M" -> "Ay"
        else -> t
    }

    private fun fmtPx(v: Double): String {
        val symbols = DecimalFormatSymbols(Locale("tr", "TR"))
        val pattern = when {
            kotlin.math.abs(v) >= 1000 -> "#,##0.00"
            kotlin.math.abs(v) >= 1 -> "#,##0.00##"
            else -> "#,##0.0000##"
        }
        return DecimalFormat(pattern, symbols).format(v)
    }
}
