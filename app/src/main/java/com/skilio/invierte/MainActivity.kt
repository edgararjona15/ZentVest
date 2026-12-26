package com.skilio.invierte

import android.os.Bundle
import android.widget.Toast
import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.skilio.invierte.data.*
import com.skilio.invierte.domain.*
import com.skilio.invierte.ui.theme.*
import okhttp3.*
import java.util.Locale
import java.text.SimpleDateFormat
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

// --- DTO for Portfolio Calculations ---
data class Position(
    val asset: Asset,
    val units: Double,
    val totalCost: Double,
    val avgPrice: Double,
    val currentValue: Double,
    val pl: Double,
    val plPercent: Double,
    val plan: DcaPlan?
)

data class RealizedSale(
    val id: String,
    val asset: Asset,
    val units: Double,
    val sellPrice: Double,
    val costBasisPrice: Double,
    val amountReceived: Double,
    val realizedPL: Double,
    val date: String
)

data class Opportunity(
    val asset: Asset,
    val currentPrice: Double,
    val ema200: Double,
    val direction: String, // "up", "down", "buy", "sell"
    val daysAgo: Int,
    val timeframe: String, // "4h", "1d", "1s"
    val type: String = "ema",
    val gchannelAvg: Double = 0.0,
    val rsiValue: Double = 0.0,
    val ema50: Double = 0.0,
    val score: Int = 0,
    val detailText: String = ""
)

data class PortfolioState(
    val positions: List<Position>,
    val totalInvested: Double,
    val totalCurrentValue: Double,
    val totalPL: Double,
    val totalPLPercent: Double,
    val annualReturn: Double,
    val annualReturnAvailable: Boolean = false,
    val categoriesPercent: Map<String, Double>,
    val rawCategories: Map<String, Double>,
    val totalRealizedPL: Double = 0.0,
    val realizedSales: List<RealizedSale> = emptyList()
)

data class ProjectionPoint(
    val year: String,
    val projectedValue: Double,
    val investedValue: Double
)

class MainActivity : FragmentActivity() {
    private var appUnlocked by mutableStateOf(true)
    private var biometricPromptVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val securityPrefs = getSharedPreferences("zenvest_security", Context.MODE_PRIVATE)
        appUnlocked = !securityPrefs.getBoolean("biometric_lock", false)
        
        setContent {
            InvierteTheme {
                if (appUnlocked) MainAppScreen() else BiometricLockScreen { requestBiometricUnlock() }
            }
        }

        // Waiting until the activity has a window avoids vendor-specific biometric crashes
        // during the first frame. Background work must never prevent the app from opening.
        window.decorView.post {
            if (!appUnlocked) requestBiometricUnlock()
            scheduleBackgroundWorkSafely()
        }
    }

    private fun requestBiometricUnlock() {
        if (biometricPromptVisible || appUnlocked || isFinishing || isDestroyed) return
        biometricPromptVisible = true

        runCatching {
            val prompt = androidx.biometric.BiometricPrompt(
                this,
                androidx.core.content.ContextCompat.getMainExecutor(this),
                object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                        biometricPromptVisible = false
                        appUnlocked = true
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        biometricPromptVisible = false
                        // If the device cannot authenticate anymore, keep the user's data
                        // accessible and turn off the unusable lock instead of trapping them.
                        if (errorCode == androidx.biometric.BiometricPrompt.ERROR_HW_NOT_PRESENT ||
                            errorCode == androidx.biometric.BiometricPrompt.ERROR_NO_BIOMETRICS ||
                            errorCode == androidx.biometric.BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL ||
                            errorCode == androidx.biometric.BiometricPrompt.ERROR_HW_UNAVAILABLE
                        ) {
                            disableUnavailableBiometricLock()
                        }
                    }
                }
            )

            val promptInfo = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                .setTitle("Desbloquear ZenVest")
                .setSubtitle("Protege la información de tu cartera")
                .apply {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                        setAllowedAuthenticators(
                            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        setDeviceCredentialAllowed(true)
                    }
                }
                .build()
            prompt.authenticate(promptInfo)
        }.onFailure { error ->
            android.util.Log.e("ZenVest", "Biometric prompt could not be shown", error)
            biometricPromptVisible = false
            disableUnavailableBiometricLock()
        }
    }

    private fun disableUnavailableBiometricLock() {
        getSharedPreferences("zenvest_security", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("biometric_lock", false)
            .apply()
        appUnlocked = true
    }

    private fun scheduleBackgroundWorkSafely() {
        runCatching {
            val workManager = WorkManager.getInstance(applicationContext)
            val alertWork = PeriodicWorkRequestBuilder<PriceAlertWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            workManager.enqueueUniquePeriodicWork(
                "zenvest-price-alerts",
                ExistingPeriodicWorkPolicy.UPDATE,
                alertWork
            )
            val dcaWork = PeriodicWorkRequestBuilder<DcaReminderWorker>(24, TimeUnit.HOURS).build()
            workManager.enqueueUniquePeriodicWork(
                "zenvest-dca-reminders",
                ExistingPeriodicWorkPolicy.UPDATE,
                dcaWork
            )
        }.onFailure { error ->
            android.util.Log.e("ZenVest", "Background work could not be scheduled", error)
        }
    }
}

@Composable
fun BiometricLockScreen(onUnlock: () -> Unit) {
    Box(Modifier.fillMaxSize().background(DarkBackground), contentAlignment = Alignment.Center) {
        Card(colors = CardDefaults.cardColors(containerColor = DarkSurface), modifier = Modifier.padding(28.dp)) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text("ZenVest está bloqueado", color = TextPrimary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onUnlock) { Text("Desbloquear") }
            }
        }
    }
}

// --- CURRENCY HELPERS ---
fun formatCurrency(value: Double, currency: String, exchangeRateEUR: Double? = null): String {
    val finalVal = if (currency == "EUR") {
        if (exchangeRateEUR != null) value * exchangeRateEUR else FxRateStore.current.fromUsd(value, "EUR")
    } else value
    val symbol = if (currency == "EUR") "€" else "$"
    return String.format(Locale.GERMANY, "%,.2f %s", finalVal, symbol)
}

fun formatPercent(value: Double): String {
    return String.format(Locale.GERMANY, "%,.1f%%", value * 100)
}

fun getCategoryColor(catId: String): Color {
    return when (catId) {
        "global" -> ColorGlobal
        "us" -> ColorUS
        "fija" -> ColorFixed
        "metales" -> ColorMetals
        "cripto" -> ColorCrypto
        else -> PrimaryBlue
    }
}

fun sendLocalNotification(context: Context, title: String, message: String) {
    try {
        val channelId = "invierte_price_alerts"
        val notificationId = System.currentTimeMillis().toInt()
        
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        
        val channel = android.app.NotificationChannel(
            channelId,
            "Alertas de Precios",
            android.app.NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notificaciones de alertas de precios de activos de ZenVest"
            enableLights(true)
            lightColor = android.graphics.Color.BLUE
            enableVibration(true)
        }
        notificationManager.createNotificationChannel(channel)
        
        val builder = androidx.core.app.NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            
        notificationManager.notify(notificationId, builder.build())
    } catch (e: Exception) {
        e.printStackTrace()
    }
    // Fallback toast
    android.widget.Toast.makeText(context, "$title: $message", android.widget.Toast.LENGTH_LONG).show()
}

fun checkPriceAlerts(
    prices: Map<String, Double>,
    alerts: List<PriceAlert>,
    allAssets: List<Asset>,
    context: Context,
    onTrigger: (PriceAlert) -> Unit
) {
    alerts.forEach { alert ->
        if (alert.triggered) return@forEach
        val asset = allAssets.find { it.id == alert.assetId } ?: return@forEach
        val rawPrice = prices[asset.yahooSymbol] ?: return@forEach
        val currentPrice = assetPriceInUsd(asset, rawPrice, FxRateStore.current)
        
        val isHit = if (alert.condition == "above") {
            currentPrice >= alert.targetPrice
        } else {
            currentPrice <= alert.targetPrice
        }
        
        if (isHit) {
            onTrigger(alert)
            val dir = if (alert.condition == "above") "superó" else "bajó de"
            val title = "Alerta de Precio 🔔"
            val msg = "${asset.name} (${asset.ticker}) $dir $${String.format(Locale.GERMANY, "%,.2f", alert.targetPrice)} (Actual: $${String.format(Locale.GERMANY, "%,.2f", currentPrice)})"
            
            sendLocalNotification(context, title, msg)
        }
    }
}


fun calculateDaysBetween(dateStr: String): Long {
    return try {
        val sdf = java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US)
        val txDate = sdf.parse(dateStr) ?: return 0L
        val today = java.util.Date()
        val diffInMillis = today.time - txDate.time
        val days = diffInMillis / (1000L * 60L * 60L * 24L)
        days.coerceAtLeast(0L)
    } catch (e: Exception) {
        0L
    }
}

fun calculateAccruedInterest(
    asset: Asset,
    transactions: List<Transaction>,
    fx: FxTable = FxRateStore.current,
    untilMillis: Long = System.currentTimeMillis(),
    plans: List<DcaPlan> = emptyList()
): Double {
    if (asset.category != "fija" && asset.type != "Efectivo") return 0.0
    if (asset.annualReturn <= 0.0 && asset.rateHistory.none { it.rate > 0.0 }) return 0.0

    val virtualTxs = plans
        .filter { it.assetId == asset.id }
        .flatMap { expandVirtualPlanTransactions(it, asset, untilMillis) }
    val allTxs = transactions.filter { it.assetId == asset.id } + virtualTxs

    val sortedTxs = allTxs
        .sortedWith(compareBy<Transaction> { parseTransactionDate(it.date) ?: Long.MAX_VALUE }.thenBy { it.id })
    val buyPiles = mutableListOf<Pair<Long, Double>>() // Pair(txDateMillis, unitsRemaining)

    sortedTxs.forEach { tx ->
        val txDateMillis = parseTransactionDate(tx.date) ?: return@forEach
        if (txDateMillis > untilMillis) return@forEach

        if (tx.type == "buy") {
            buyPiles.add(Pair(txDateMillis, tx.units))
        } else if (tx.type == "sell") {
            var unitsToDeduct = tx.units
            for (i in buyPiles.indices) {
                val pile = buyPiles[i]
                if (pile.second >= unitsToDeduct) {
                    buyPiles[i] = Pair(pile.first, pile.second - unitsToDeduct)
                    unitsToDeduct = 0.0
                    break
                } else {
                    unitsToDeduct -= pile.second
                    buyPiles[i] = Pair(pile.first, 0.0)
                }
            }
        }
    }

    var totalInterest = 0.0
    val priceInUsd = assetPriceInUsd(asset, asset.price, fx)
    buyPiles.forEach { (txDateMillis, units) ->
        if (units > 0.0) {
            totalInterest += calculateInterestForRange(asset, units, priceInUsd, txDateMillis, untilMillis)
        }
    }
    return totalInterest
}

// --- PORTFOLIO RISK AND ASSET STATISTICS CALCULATIONS ---

data class PortfolioRiskStats(
    val maxDrawdown: Double,
    val volatility: Double,
    val worstMonth: Double,
    val potentialDropValue: Double
)

data class AssetRiskStats(
    val cagr: Double,
    val totalReturn: Double,
    val volatility: Double,
    val maxDrawdown: Double,
    val worstMonth: Double,
    val ratio: Double,
    val posMonthsPercent: Double,
    val bestYear: Pair<Int, Double>?,
    val worstYear: Pair<Int, Double>?
)

fun calculatePortfolioRisk(
    positions: List<Position>,
    totalValue: Double
): PortfolioRiskStats? {
    val activePositions = positions.filter { it.currentValue > 0.0 && it.units > 0.0 }
    if (activePositions.isEmpty() || totalValue <= 0.0) return null
    
    val numMonths = activePositions.minOfOrNull { it.asset.history.size } ?: 0
    if (numMonths < 2) return null
    
    val weights = activePositions.map { it.currentValue / totalValue }
    
    val monthlyReturns = mutableListOf<Double>()
    val closesIndex = mutableListOf<Double>()
    var currentIndexValue = 100.0
    closesIndex.add(currentIndexValue)
    
    for (m in 1 until numMonths) {
        var weightedReturn = 0.0
        var weightSum = 0.0
        for (i in activePositions.indices) {
            val pos = activePositions[i]
            val w = weights[i]
            val history = pos.asset.history
            if (m < history.size && (m - 1) < history.size) {
                val prevPrice = history[m - 1].price
                val currPrice = history[m].price
                if (prevPrice > 0.0) {
                    val r = (currPrice - prevPrice) / prevPrice
                    weightedReturn += w * r
                    weightSum += w
                }
            }
        }
        val r = if (weightSum > 0.0) weightedReturn / weightSum else 0.0
        monthlyReturns.add(r)
        currentIndexValue *= (1.0 + r)
        closesIndex.add(currentIndexValue)
    }
    
    if (monthlyReturns.isEmpty()) return null
    
    val mean = monthlyReturns.average()
    val variance = monthlyReturns.map { (it - mean).pow(2.0) }.average()
    val volatility = Math.sqrt(variance) * Math.sqrt(12.0)
    
    // Drawdown
    var peak = closesIndex.firstOrNull() ?: 100.0
    var maxDrawdown = 0.0
    for (c in closesIndex) {
        if (c > peak) peak = c
        val dd = (c - peak) / peak
        if (dd < maxDrawdown) maxDrawdown = dd
    }
    
    // Worst monthly period
    val worstMonth = monthlyReturns.minOrNull() ?: 0.0
    
    val potentialDropValue = totalValue * maxDrawdown
    
    return PortfolioRiskStats(maxDrawdown, volatility, worstMonth, potentialDropValue)
}

fun calculateAssetRiskStats(history: List<PricePoint>, annualReturn: Double): AssetRiskStats? {
    if (history.size < 6) return null
    
    val prices = history.map { it.price }
    val startPrice = prices.first()
    val endPrice = prices.last()
    
    if (startPrice <= 0.0) return null
    
    val totalReturn = (endPrice - startPrice) / startPrice
    
    val months = history.size - 1
    val years = months / 12.0
    val cagr = if (years > 0.0 && endPrice / startPrice > 0.0) (endPrice / startPrice).pow(1.0 / years) - 1.0 else annualReturn
    
    val monthlyReturns = mutableListOf<Double>()
    for (i in 1 until prices.size) {
        val prev = prices[i - 1]
        val curr = prices[i]
        if (prev > 0.0) {
            monthlyReturns.add((curr - prev) / prev)
        }
    }
    
    val mean = monthlyReturns.average()
    val variance = monthlyReturns.map { (it - mean).pow(2.0) }.average()
    val volatility = Math.sqrt(variance) * Math.sqrt(12.0)
    
    var peak = startPrice
    var maxDrawdown = 0.0
    for (c in prices) {
        if (c > peak) peak = c
        val dd = (c - peak) / peak
        if (dd < maxDrawdown) maxDrawdown = dd
    }
    
    // Worst monthly period
    val worstMonth = monthlyReturns.minOrNull() ?: 0.0
    
    val ratio = if (volatility > 0.0) cagr / volatility else 0.0
    
    val posMonthsCount = monthlyReturns.count { it > 0.0 }
    val posMonthsPercent = if (monthlyReturns.isNotEmpty()) posMonthsCount.toDouble() / monthlyReturns.size else 0.0
    
    val yearReturns = mutableMapOf<Int, MutableList<PricePoint>>()
    for (pt in history) {
        val parts = pt.date.split(" ")
        if (parts.size == 2) {
            val yrStr = parts[1]
            val yr = yrStr.toIntOrNull()
            if (yr != null) {
                yearReturns.getOrPut(yr) { mutableListOf() }.add(pt)
            }
        }
    }
    
    var bestYear: Pair<Int, Double>? = null
    var worstYear: Pair<Int, Double>? = null
    
    for ((yr, pts) in yearReturns) {
        if (pts.isNotEmpty()) {
            val startYPrice = pts.first().price
            val endYPrice = pts.last().price
            if (startYPrice > 0.0) {
                val ret = (endYPrice - startYPrice) / startYPrice
                if (bestYear == null || ret > bestYear.second) {
                    bestYear = Pair(yr + 2000, ret)
                }
                if (worstYear == null || ret < worstYear.second) {
                    worstYear = Pair(yr + 2000, ret)
                }
            }
        }
    }
    
    return AssetRiskStats(
        cagr = cagr,
        totalReturn = totalReturn,
        volatility = volatility,
        maxDrawdown = maxDrawdown,
        worstMonth = worstMonth,
        ratio = ratio,
        posMonthsPercent = posMonthsPercent,
        bestYear = bestYear,
        worstYear = worstYear
    )
}

// --- REAL-TIME PRICES FETCHERS (YAHOO FINANCE) ---
suspend fun fetchYahooPrice(symbol: String): Double? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    if (symbol == "CASH" || symbol == "DEP") return@withContext 1.0
    try {
        val url = java.net.URL("https://query1.finance.yahoo.com/v8/finance/chart/${symbol.trim()}?range=1d&interval=1d")
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
        
        if (conn.responseCode == 200) {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val root = org.json.JSONObject(text)
            val chart = root.getJSONObject("chart")
            val result = chart.getJSONArray("result")
            if (result.length() > 0) {
                val meta = result.getJSONObject(0).getJSONObject("meta")
                return@withContext meta.getDouble("regularMarketPrice")
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return@withContext null
}

suspend fun fetchFearGreedIndex(): Int = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    try {
        val url = java.net.URL("https://api.alternative.me/fng/?limit=1")
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        
        if (conn.responseCode == 200) {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val root = org.json.JSONObject(text)
            val data = root.getJSONArray("data")
            if (data.length() > 0) {
                val valueStr = data.getJSONObject(0).getString("value")
                return@withContext valueStr.toIntOrNull() ?: 50
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    // Neutral fallback: never fabricate a market signal when the provider is unavailable.
    return@withContext 50
}

// --- YAHOO FINANCE HISTORICAL FETCHING ---

fun formatTimestamp(timestampSec: Long, timeframe: String): String {
    val date = java.util.Date(timestampSec * 1000L)
    val locale = java.util.Locale("es", "ES")
    val sdf = when (timeframe) {
        "4h" -> java.text.SimpleDateFormat("HH:mm", locale)
        "1D", "1d" -> java.text.SimpleDateFormat("HH:mm", locale)
        "1S", "1s" -> java.text.SimpleDateFormat("dd MMM HH:mm", locale)
        "1M", "1A" -> java.text.SimpleDateFormat("dd MMM", locale)
        else -> java.text.SimpleDateFormat("MMM yy", locale)
    }
    val formatted = sdf.format(date)
    return formatted.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

suspend fun fetchYahooHistory(symbol: String, timeframe: String): List<PricePoint>? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    if (symbol == "CASH" || symbol == "DEP" || symbol.startsWith("custom_")) return@withContext null
    
    val (range, interval) = when (timeframe) {
        "4h" -> "1d" to "5m"
        "1D", "1d" -> "1d" to "15m"
        "1S", "1s" -> "7d" to "1h"
        "1M" -> "1mo" to "1d"
        "1A" -> "1y" to "1d"
        "5A" -> "5y" to "1mo"
        else -> "5y" to "1mo"
    }
    
    try {
        val url = java.net.URL("https://query1.finance.yahoo.com/v8/finance/chart/${symbol.trim()}?range=$range&interval=$interval")
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
        
        if (conn.responseCode == 200) {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val root = org.json.JSONObject(text)
            val chart = root.getJSONObject("chart")
            val result = chart.getJSONArray("result")
            if (result.length() > 0) {
                val resObj = result.getJSONObject(0)
                val timestamps = resObj.optJSONArray("timestamp")
                val indicators = resObj.optJSONObject("indicators")
                val quote = indicators?.optJSONArray("quote")
                if (timestamps != null && quote != null && quote.length() > 0) {
                    val closeArray = quote.getJSONObject(0).optJSONArray("close")
                    if (closeArray != null) {
                        val points = mutableListOf<PricePoint>()
                        val length = minOf(timestamps.length(), closeArray.length())
                        for (i in 0 until length) {
                            if (!closeArray.isNull(i)) {
                                val price = closeArray.getDouble(i)
                                val ts = timestamps.getLong(i)
                                val dateLabel = formatTimestamp(ts, timeframe)
                                points.add(PricePoint(dateLabel, price, ts * 1000L))
                            }
                        }
                        
                        if (points.isNotEmpty()) {
                            if (timeframe == "4h") {
                                return@withContext points.takeLast(48)
                            }
                            return@withContext points
                        }
                    }
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return@withContext null
}

fun simulateTimeframeHistory(asset: Asset, timeframe: String, currentPrice: Double): List<PricePoint> {
    val points = mutableListOf<PricePoint>()
    val locale = java.util.Locale("es", "ES")
    val now = System.currentTimeMillis()
    
    val (numPoints, stepMs, dateFormat) = when (timeframe) {
        "4h" -> Triple(48, 5 * 60 * 1000L, java.text.SimpleDateFormat("HH:mm", locale))
        "1d" -> Triple(96, 15 * 60 * 1000L, java.text.SimpleDateFormat("HH:mm", locale))
        "1s" -> Triple(168, 60 * 60 * 1000L, java.text.SimpleDateFormat("dd MMM HH:mm", locale))
        else -> return asset.history
    }
    
    val random = kotlin.random.Random(asset.id.hashCode() + timeframe.hashCode())
    val isCash = asset.category == "fija" || asset.type == "Efectivo"
    
    val vol = if (isCash) 0.0 else when (asset.category) {
        "cripto" -> 0.015
        "global", "us" -> 0.006
        "metales" -> 0.005
        else -> 0.001
    }
    
    var price = currentPrice
    val periodSeconds = (numPoints * stepMs) / 1000.0
    val periodYears = periodSeconds / (365.0 * 24.0 * 3600.0)
    val stepReturn = if (numPoints > 0) (asset.annualReturn * periodYears) / numPoints else 0.0
    
    for (i in (numPoints - 1) downTo 0) {
        val time = now - i * stepMs
        val dateLabel = dateFormat.format(java.util.Date(time))
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
        
        points.add(PricePoint(dateLabel, price))
        
        val change = if (isCash) 0.0 else (random.nextDouble() - 0.48) * vol
        price /= (1.0 + change + stepReturn)
    }
    
    if (points.isNotEmpty()) {
        points[points.size - 1] = PricePoint(points.last().date, currentPrice)
    }
    
    return points
}

suspend fun fetchAllPrices(symbols: List<String>): Map<String, Double> = kotlinx.coroutines.coroutineScope {
    val semaphore = Semaphore(8)
    val deferreds = symbols.map { symbol ->
        async {
            val price = semaphore.withPermit { fetchYahooPrice(symbol) }
            if (price != null) symbol to price else null
        }
    }
    deferreds.awaitAll().filterNotNull().toMap()
}

fun buildFixedIncomeChartPoints(
    asset: Asset,
    timeframe: String,
    transactions: List<Transaction>,
    plans: List<DcaPlan>,
    fx: FxTable = FxRateStore.current
): List<PricePoint> {
    val now = System.currentTimeMillis()
    val isCash = asset.category == "fija" || asset.type == "Efectivo"
    val (count, stepMs) = when (timeframe) {
        "4h" -> 48 to 5L * 60L * 1000L
        "1D", "1d" -> 25 to 60L * 60L * 1000L
        "1S", "1s" -> 28 to 6L * 60L * 60L * 1000L
        "1M" -> 30 to 24L * 60L * 60L * 1000L
        "1A" -> 52 to 7L * 24L * 60L * 60L * 1000L
        else -> 60 to 30L * 24L * 60L * 60L * 1000L
    }

    val assetTxs = transactions.filter { it.assetId == asset.id }
    val assetPlans = plans.filter { it.assetId == asset.id }
    val priceInUsd = assetPriceInUsd(asset, asset.price, fx)
    val hasPosition = assetTxs.isNotEmpty() || assetPlans.isNotEmpty()

    if (!isCash || !hasPosition) {
        val rate = asset.annualReturn.coerceAtLeast(0.0)
        val baseValue = if (priceInUsd > 0.0) priceInUsd else 1.0
        val startMs = now - (count - 1) * stepMs
        return (0 until count).map { idx ->
            val ts = startMs + idx * stepMs
            val yearsElapsed = (ts - startMs) / 31_556_952_000.0
            val value = baseValue * (1.0 + rate * yearsElapsed)
            PricePoint(formatHistoryLabel(ts, timeframe), value, ts)
        }
    }

    val virtualTxs = assetPlans.flatMap { expandVirtualPlanTransactions(it, asset, now) }
    val combined = (assetTxs + virtualTxs).mapNotNull { tx ->
        parseTransactionDate(tx.date)?.let { tx to it }
    }
    val dayFmt = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val isIntraday = timeframe == "4h" || timeframe == "1D" || timeframe == "1d"

    return (count - 1 downTo 0).map { offset ->
        val ts = now - offset * stepMs
        val tsDay = if (isIntraday) dayFmt.format(java.util.Date(ts)) else null
        var units = 0.0
        combined.forEach { (tx, txTime) ->
            val include = if (isIntraday && tsDay != null) {
                txTime <= ts || dayFmt.format(java.util.Date(txTime)) == tsDay
            } else {
                txTime <= ts
            }
            if (include) {
                units = if (tx.type == "buy") units + tx.units else (units - tx.units).coerceAtLeast(0.0)
            }
        }
        val accrued = if (units > 0.0) {
            calculateAccruedInterest(asset, assetTxs, fx, untilMillis = ts, plans = assetPlans)
        } else 0.0
        PricePoint(formatHistoryLabel(ts, timeframe), units * priceInUsd + accrued, ts)
    }
}

suspend fun fetchPortfolioNetWorthHistory(
    timeframe: String,
    transactions: List<Transaction>,
    assets: List<Asset>,
    fx: FxTable = FxRateStore.current,
    plans: List<DcaPlan> = emptyList()
): List<PricePoint> = kotlinx.coroutines.coroutineScope {
    val virtualTxs = expandVirtualTransactionsForPlans(plans, assets)
    val allTransactions = transactions + virtualTxs
    val heldIds = allTransactions.map { it.assetId }.distinct()
    val heldAssets = assets.filter { it.id in heldIds }
    val semaphore = Semaphore(6)
    val fetched = heldAssets.map { asset ->
        async {
            val history = if (
                asset.yahooSymbol == "CASH" || asset.yahooSymbol == "DEP" || asset.id.startsWith("custom_")
            ) null else semaphore.withPermit { fetchYahooHistory(asset.yahooSymbol, timeframe) }
            asset to history
        }
    }.awaitAll()

    val marketTimeline = fetched.asSequence()
        .mapNotNull { it.second }
        .maxByOrNull { it.size }
        .orEmpty()

    val fallbackTimeline = if (marketTimeline.isNotEmpty()) marketTimeline else {
        val now = System.currentTimeMillis()
        val (count, step) = when (timeframe) {
            "1D" -> 25 to 60L * 60L * 1000L
            "1S" -> 28 to 6L * 60L * 60L * 1000L
            "1M" -> 30 to 24L * 60L * 60L * 1000L
            else -> 52 to 7L * 24L * 60L * 60L * 1000L
        }
        (count - 1 downTo 0).map { offset ->
            val timestamp = now - offset * step
            PricePoint(formatHistoryLabel(timestamp, timeframe), 1.0, timestamp)
        }
    }

    val histories = fetched.associate { (asset, history) ->
        val resolved = history ?: fallbackTimeline.map { point ->
            PricePoint(point.date, asset.price, point.timestamp)
        }
        asset.id to resolved
    }
    aggregatePortfolioHistory(
        transactions = allTransactions,
        assets = heldAssets,
        historiesByAssetId = histories,
        fx = fx,
        timeframe = timeframe,
        includeAccruedInterest = true
    )
}

suspend fun fetchHistoricalPricesAndSignals(
    symbol: String,
    timeframe: String,
    scanType: String,
    allAssets: List<Asset> = emptyList()
): Pair<Opportunity?, String?> = withContext(Dispatchers.IO) {
    if (symbol == "CASH" || symbol == "DEP") return@withContext Pair(null, null)
    try {
        val (range, interval) = when (timeframe) {
            "4h" -> "300d" to "1h"
            "1s" -> "5y" to "1wk"
            else -> "1y" to "1d"
        }
        
        val url = java.net.URL("https://query1.finance.yahoo.com/v8/finance/chart/${symbol.trim()}?range=$range&interval=$interval")
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
        
        if (conn.responseCode == 200) {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val root = org.json.JSONObject(text)
            val chart = root.getJSONObject("chart")
            val result = chart.getJSONArray("result")
            if (result.length() > 0) {
                val resObj = result.getJSONObject(0)
                val indicators = resObj.getJSONObject("indicators")
                val quote = indicators.getJSONArray("quote")
                if (quote.length() > 0) {
                    val closeArray = quote.getJSONObject(0).getJSONArray("close")
                    val rawCloses = mutableListOf<Double>()
                    for (i in 0 until closeArray.length()) {
                        if (!closeArray.isNull(i)) {
                            rawCloses.add(closeArray.getDouble(i))
                        }
                    }
                    
                    val closes = if (timeframe == "4h") {
                        val aggregated = mutableListOf<Double>()
                        for (i in 3 until rawCloses.size step 4) {
                            aggregated.add(rawCloses[i])
                        }
                        aggregated
                    } else {
                        rawCloses
                    }

                    val candidateAsset = allAssets.find { it.yahooSymbol == symbol }
                        ?: ASSETS_DB.find { it.yahooSymbol == symbol }
                    
                    if (scanType == "ema") {
                        if (closes.size >= 200 && candidateAsset != null) {
                            val emaList = calculateEmaSeries(closes, 200)
                            val lastIdx = closes.size - 1
                            val checkRange = minOf(5, closes.size - 201)
                            for (d in 0 until checkRange) {
                                val idx = lastIdx - d
                                if (idx - 1 >= 200) {
                                    val prevClose = closes[idx - 1]
                                    val prevEma = emaList[idx - 1]
                                    val currClose = closes[idx]
                                    val currEma = emaList[idx]
                                    if (prevClose <= prevEma && currClose > currEma) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = emaList[lastIdx],
                                                direction = "up",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "ema",
                                                detailText = "Precio superó EMA 200"
                                            ), null
                                        )
                                    } else if (prevClose >= prevEma && currClose < currEma) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = emaList[lastIdx],
                                                direction = "down",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "ema",
                                                detailText = "Precio cayó bajo EMA 200"
                                            ), null
                                        )
                                    }
                                }
                            }
                        }
                    } else if (scanType == "gchannel") {
                        val length = 100
                        if (closes.size >= length && candidateAsset != null) {
                            val a = DoubleArray(closes.size)
                            val b = DoubleArray(closes.size)
                            a[0] = closes[0]
                            b[0] = closes[0]
                            
                            for (i in 1 until closes.size) {
                                val src = closes[i]
                                val prevA = a[i-1]
                                val prevB = b[i-1]
                                val prevDiff = prevA - prevB
                                a[i] = kotlin.math.max(src, prevA) - prevDiff / length
                                b[i] = kotlin.math.min(src, prevB) + prevDiff / length
                            }
                            
                            val avgLine = DoubleArray(closes.size)
                            val crossUp = BooleanArray(closes.size)
                            val crossDn = BooleanArray(closes.size)
                            for (i in 0 until closes.size) {
                                avgLine[i] = (a[i] + b[i]) / 2.0
                                if (i > 0) {
                                    crossUp[i] = (b[i-1] < closes[i-1] && b[i] > closes[i])
                                    crossDn[i] = (a[i-1] < closes[i-1] && a[i] > closes[i])
                                }
                            }
                            
                            var lastCrossUpIdx = -1
                            var lastCrossDnIdx = -1
                            val bullish = BooleanArray(closes.size)
                            for (i in 0 until closes.size) {
                                if (crossUp[i]) lastCrossUpIdx = i
                                if (crossDn[i]) lastCrossDnIdx = i
                                val barsSinceCrossUp = if (lastCrossUpIdx != -1) (i - lastCrossUpIdx) else 999999
                                val barsSinceCrossDn = if (lastCrossDnIdx != -1) (i - lastCrossDnIdx) else 999999
                                bullish[i] = if (lastCrossUpIdx == -1 && lastCrossDnIdx == -1) false else barsSinceCrossDn <= barsSinceCrossUp
                            }
                            
                            val buySignal = BooleanArray(closes.size)
                            val sellSignal = BooleanArray(closes.size)
                            for (i in 1 until closes.size) {
                                buySignal[i] = bullish[i] && !bullish[i-1]
                                sellSignal[i] = !bullish[i] && bullish[i-1]
                            }
                            
                            val lastIdx = closes.size - 1
                            val checkRange = minOf(5, closes.size - 2)
                            for (d in 0 until checkRange) {
                                val idx = lastIdx - d
                                if (idx >= 1) {
                                    if (buySignal[idx]) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = 0.0,
                                                direction = "buy",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "gchannel",
                                                gchannelAvg = avgLine[lastIdx],
                                                detailText = "Canal giró a alcista (LONG)"
                                            ), null
                                        )
                                    } else if (sellSignal[idx]) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = 0.0,
                                                direction = "sell",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "gchannel",
                                                gchannelAvg = avgLine[lastIdx],
                                                detailText = "Canal giró a bajista (SHORT)"
                                            ), null
                                        )
                                    }
                                }
                            }
                        }
                    } else if (scanType == "rsi") {
                        if (closes.size >= 20 && candidateAsset != null) {
                            val rsiList = calculateRsiSeries(closes, 14)
                            val lastIdx = closes.size - 1
                            val checkRange = minOf(5, closes.size - 2)
                            for (d in 0 until checkRange) {
                                val idx = lastIdx - d
                                if (idx >= 1) {
                                    val prevRsi = rsiList[idx - 1]
                                    val currRsi = rsiList[idx]
                                    val lastRsi = rsiList[lastIdx]

                                    // Señal de compra: rebote desde zona de sobreventa (< 32 subiendo)
                                    if (prevRsi <= 32.0 && currRsi > prevRsi) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = 0.0,
                                                direction = "buy",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "rsi",
                                                rsiValue = lastRsi,
                                                detailText = "Rebote desde sobreventa (RSI ${String.format(Locale.US, "%.1f", lastRsi)})"
                                            ), null
                                        )
                                    }
                                    // Señal de sobrecompra extrema (> 68 girando a la baja)
                                    else if (prevRsi >= 68.0 && currRsi < prevRsi) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = 0.0,
                                                direction = "sell",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "rsi",
                                                rsiValue = lastRsi,
                                                detailText = "Sobrecompra extrema (RSI ${String.format(Locale.US, "%.1f", lastRsi)})"
                                            ), null
                                        )
                                    }
                                }
                            }
                        }
                    } else if (scanType == "goldencross") {
                        if (closes.size >= 200 && candidateAsset != null) {
                            val ema50List = calculateEmaSeries(closes, 50)
                            val ema200List = calculateEmaSeries(closes, 200)
                            val lastIdx = closes.size - 1
                            val checkRange = minOf(5, closes.size - 201)
                            for (d in 0 until checkRange) {
                                val idx = lastIdx - d
                                if (idx - 1 >= 200) {
                                    val prev50 = ema50List[idx - 1]
                                    val curr50 = ema50List[idx]
                                    val prev200 = ema200List[idx - 1]
                                    val curr200 = ema200List[idx]

                                    if (prev50 <= prev200 && curr50 > curr200) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = curr200,
                                                ema50 = curr50,
                                                direction = "buy",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "goldencross",
                                                detailText = "Golden Cross (EMA 50 cruzó sobre EMA 200)"
                                            ), null
                                        )
                                    } else if (prev50 >= prev200 && curr50 < curr200) {
                                        return@withContext Pair(
                                            Opportunity(
                                                asset = candidateAsset,
                                                currentPrice = closes[lastIdx],
                                                ema200 = curr200,
                                                ema50 = curr50,
                                                direction = "sell",
                                                daysAgo = d,
                                                timeframe = timeframe,
                                                type = "goldencross",
                                                detailText = "Death Cross (EMA 50 cayó bajo EMA 200)"
                                            ), null
                                        )
                                    }
                                }
                            }
                        }
                    } else if (scanType == "confluence") {
                        if (closes.size >= 200 && candidateAsset != null) {
                            val ema50List = calculateEmaSeries(closes, 50)
                            val ema200List = calculateEmaSeries(closes, 200)
                            val rsiList = calculateRsiSeries(closes, 14)
                            val lastIdx = closes.size - 1

                            val currentPrice = closes[lastIdx]
                            val currentEma200 = ema200List[lastIdx]
                            val currentEma50 = ema50List[lastIdx]
                            val currentRsi = rsiList[lastIdx]

                            var score = 0
                            if (currentPrice > currentEma200) score += 35
                            if (currentEma50 > currentEma200) score += 35
                            if (currentRsi in 30.0..52.0) {
                                score += 30
                            } else if (currentRsi < 30.0) {
                                score += 25
                            } else if (currentRsi in 52.0..65.0) {
                                score += 20
                            } else {
                                score += 5
                            }

                            if (score >= 70) {
                                return@withContext Pair(
                                    Opportunity(
                                        asset = candidateAsset,
                                        currentPrice = currentPrice,
                                        ema200 = currentEma200,
                                        ema50 = currentEma50,
                                        direction = "buy",
                                        daysAgo = 0,
                                        timeframe = timeframe,
                                        type = "confluence",
                                        rsiValue = currentRsi,
                                        score = score,
                                        detailText = "Confluencia Alcista Alta ($score/100)"
                                    ), null
                                )
                            } else if (score <= 25) {
                                return@withContext Pair(
                                    Opportunity(
                                        asset = candidateAsset,
                                        currentPrice = currentPrice,
                                        ema200 = currentEma200,
                                        ema50 = currentEma50,
                                        direction = "sell",
                                        daysAgo = 0,
                                        timeframe = timeframe,
                                        type = "confluence",
                                        rsiValue = currentRsi,
                                        score = score,
                                        detailText = "Debilidad Técnica ($score/100)"
                                    ), null
                                )
                            }
                        }
                    }
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return@withContext Pair(null, symbol)
}

// --- HISTORICAL NET WORTH SIMULATOR ---
fun calculateNetWorthHistory(
    transactions: List<Transaction>,
    customAssets: List<Asset>,
    realTimePrices: Map<String, Double> = emptyMap(),
    historicalPricesCache: Map<String, List<PricePoint>> = emptyMap()
): List<PricePoint> {
    val allAssets = ASSETS_DB + customAssets
    val historyPoints = mutableListOf<PricePoint>()

    // Use MSCI price history dates as Master Timeline (60 months)
    val masterTimeline = ASSETS_DB.find { it.id == "msci" }?.history ?: emptyList()
    if (masterTimeline.isEmpty()) return emptyList()

    val calStart = java.util.Calendar.getInstance()
    calStart.add(java.util.Calendar.MONTH, -59)
    val startYear = calStart.get(java.util.Calendar.YEAR)
    val startMonth = calStart.get(java.util.Calendar.MONTH) // 0-11

    // Helper to map transaction date (dd-MM-yyyy) to index (0-59)
    fun getTimelineIndex(dateStr: String): Int {
        try {
            val parts = dateStr.split("-")
            if (parts.size == 3) {
                val month = parts[1].toInt() - 1 // 0-11
                val year = parts[2].toInt() // e.g. 2026
                
                val monthsDiff = (year - startYear) * 12 + (month - startMonth)
                return monthsDiff.coerceIn(0, 59)
            }
        } catch (e: Exception) {
            // ignore
        }
        return 59
    }

    // Loop through 60 months
    for (m in 0 until 60) {
        val dateLabel = masterTimeline[m].date
        var totalVal = 0.0

        val holdings = mutableMapOf<String, Double>() // assetId -> units
        transactions.forEach { tx ->
            val txMonthIdx = getTimelineIndex(tx.date)
            if (txMonthIdx <= m) {
                val currUnits = holdings[tx.assetId] ?: 0.0
                if (tx.type == "buy") {
                    holdings[tx.assetId] = currUnits + tx.units
                } else if (tx.type == "sell") {
                    holdings[tx.assetId] = (currUnits - tx.units).coerceAtLeast(0.0)
                }
            }
        }

        holdings.forEach { (assetId, units) ->
            if (units > 0.0001) {
                val asset = allAssets.find { it.id == assetId }
                if (asset != null) {
                    val cachedHistory = historicalPricesCache[asset.yahooSymbol]
                    var priceAtMonth = if (m < asset.history.size) {
                        if (m == 59) (realTimePrices[asset.yahooSymbol] ?: asset.history[m].price)
                        else asset.history[m].price
                    } else {
                        realTimePrices[asset.yahooSymbol] ?: asset.price
                    }
                    
                    if (cachedHistory != null) {
                        val cleanLabel = dateLabel.replace(".", "").lowercase().trim()
                        val matchingPoint = cachedHistory.find { 
                            it.date.replace(".", "").lowercase().trim() == cleanLabel 
                        }
                        if (matchingPoint != null) {
                            priceAtMonth = if (m == 59) (realTimePrices[asset.yahooSymbol] ?: matchingPoint.price) else matchingPoint.price
                        }
                    }

                    priceAtMonth = assetPriceInUsd(asset, priceAtMonth, FxRateStore.current)
                    var assetVal = units * priceAtMonth

                    // Add accrued interest for fixed income/cash
                    if ((asset.category == "fija" || asset.type == "Efectivo") && (asset.annualReturn > 0.0 || asset.rateHistory.any { it.rate > 0.0 })) {
                        val calMonth = java.util.Calendar.getInstance()
                        calMonth.set(startYear, startMonth, 1, 23, 59, 59)
                        calMonth.add(java.util.Calendar.MONTH, m)
                        calMonth.set(java.util.Calendar.DAY_OF_MONTH, calMonth.getActualMaximum(java.util.Calendar.DAY_OF_MONTH))
                        val monthEndMillis = if (m == 59) System.currentTimeMillis() else calMonth.timeInMillis

                        val interestVal = calculateAccruedInterest(asset, transactions, FxRateStore.current, monthEndMillis)
                        assetVal += interestVal
                    }

                    totalVal += assetVal
                }
            }
        }

        historyPoints.add(PricePoint(dateLabel, totalVal))
    }

    return historyPoints
}

// --- GET FILTERED NET WORTH HISTORY BY TIMEFRAME ---
fun getFilteredNetWorthHistory(
    netWorthHistory: List<PricePoint>,
    timeframe: String,
    positions: List<Position>
): List<PricePoint> {
    if (netWorthHistory.isEmpty()) return emptyList()
    
    val endPrice = netWorthHistory.last().price
    
    // Templates for realistic intraday/intramonth relative deviations
    val template1D = doubleArrayOf(
        -0.02, -0.015, -0.01, -0.005, 0.0, 0.01, 0.02, 0.015, 
        0.0, -0.02, -0.04, -0.06, -0.075, -0.08, -0.07, -0.05, 
        -0.04, -0.03, -0.02, -0.01, -0.005, -0.01, -0.015, -0.005, 0.0
    )
    val template1S = doubleArrayOf(-0.03, 0.01, 0.04, -0.02, -0.06, -0.03, 0.0)
    val template1M = doubleArrayOf(
        -0.05, -0.04, -0.02, 0.0, 0.02, 0.03, 0.01, -0.01, -0.04, -0.07,
        -0.10, -0.12, -0.09, -0.06, -0.03, -0.01, 0.01, 0.03, 0.02, 0.0,
        -0.03, -0.06, -0.08, -0.05, -0.02, 0.01, 0.03, 0.02, 0.01, 0.0
    )
    
    // Calculate portfolio's overall volatility based on active positions
    val totalValue = positions.sumOf { it.currentValue }
    val dailyVol = if (totalValue > 0.0) {
        positions.sumOf { pos ->
            val w = pos.currentValue / totalValue
            val isCash = pos.asset.category == "fija" || pos.asset.type == "Efectivo"
            val assetVol = if (isCash) 0.0 else when (pos.asset.category) {
                "cripto" -> 0.035
                "global", "us" -> 0.012
                "metales" -> 0.008
                else -> 0.005
            }
            w * assetVol
        }
    } else {
        0.01
    }
    
    when (timeframe) {
        "1D" -> {
            val points = mutableListOf<PricePoint>()
            val random = java.util.Random(42)
            val scale = dailyVol / 0.03
            
            for (h in 0..24) {
                val tVal = template1D[h]
                val baseDeviation = tVal * scale
                val noise = (random.nextDouble() - 0.5) * 0.1 * dailyVol
                
                val finalPrice = if (h == 24) endPrice else endPrice * (1.0 + baseDeviation + noise)
                val hourLabel = String.format("%02d:00", h)
                points.add(PricePoint(hourLabel, finalPrice))
            }
            return points
        }
        "1S" -> {
            val points = mutableListOf<PricePoint>()
            val random = java.util.Random(42)
            val cal = java.util.Calendar.getInstance()
            cal.add(java.util.Calendar.DAY_OF_YEAR, -6)
            val dateFormat = java.text.SimpleDateFormat("dd MMM", java.util.Locale("es", "ES"))
            val scale = dailyVol / 0.03
            
            for (d in 0..6) {
                val tVal = template1S[d]
                val baseDeviation = tVal * scale
                val noise = (random.nextDouble() - 0.5) * 0.15 * dailyVol
                
                val finalPrice = if (d == 6) endPrice else endPrice * (1.0 + baseDeviation + noise)
                val dateLabel = dateFormat.format(cal.time)
                points.add(PricePoint(dateLabel, finalPrice))
                cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            return points
        }
        "1M" -> {
            val points = mutableListOf<PricePoint>()
            val random = java.util.Random(42)
            val cal = java.util.Calendar.getInstance()
            cal.add(java.util.Calendar.DAY_OF_YEAR, -29)
            val dateFormat = java.text.SimpleDateFormat("dd MMM", java.util.Locale("es", "ES"))
            val scale = dailyVol / 0.03
            
            for (d in 0..29) {
                val tVal = template1M[d]
                val baseDeviation = tVal * scale
                val noise = (random.nextDouble() - 0.5) * 0.2 * dailyVol
                
                val finalPrice = if (d == 29) endPrice else endPrice * (1.0 + baseDeviation + noise)
                val dateLabel = dateFormat.format(cal.time)
                points.add(PricePoint(dateLabel, finalPrice))
                cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            return points
        }
        "1A" -> {
            return if (netWorthHistory.size >= 12) {
                netWorthHistory.takeLast(12)
            } else {
                netWorthHistory
            }
        }
        else -> {
            return netWorthHistory
        }
    }
}

// --- PORTFOLIO RETURNS FUTURE PROJECTION ---
fun calculateProjection(
    totalCurrentValue: Double,
    weightedReturn: Double,
    plans: List<DcaPlan>,
    years: Int = 10
): List<ProjectionPoint> {
    val points = mutableListOf<ProjectionPoint>()
    
    // Sum monthly DCA contributions
    var monthlyDca = 0.0
    plans.forEach { plan ->
        val monthlyAmount = when (plan.frequency) {
            "Diario" -> plan.amount * (365.0 / 12.0)
            "Semanal" -> plan.amount * 4.33
            "Quincenal" -> plan.amount * 2.0
            "Mensual" -> plan.amount
            "Cada 3 meses" -> plan.amount / 3.0
            else -> plan.amount
        }
        monthlyDca += monthlyAmount
    }
    
    val monthlyRate = (1.0 + weightedReturn).pow(1.0 / 12.0) - 1.0
    
    for (y in 0..years) {
        val months = y * 12
        
        // Compound interest on initial value
        val initialCompounded = totalCurrentValue * (1.0 + weightedReturn).pow(y.toDouble())
        
        // Compound interest on monthly DCA contributions
        var dcaCompounded = 0.0
        var totalInvestedDca = 0.0
        for (m in 0 until months) {
            dcaCompounded = dcaCompounded * (1.0 + monthlyRate) + monthlyDca
            totalInvestedDca += monthlyDca
        }
        
        val totalProjected = initialCompounded + dcaCompounded
        val totalInvested = totalCurrentValue + totalInvestedDca
        
        points.add(
            ProjectionPoint(
                year = "Año $y",
                projectedValue = totalProjected,
                investedValue = totalInvested
            )
        )
    }
    return points
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppScreen() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val repository: ZenVestRepository = remember(context) { LocalZenVestRepository(context) }

    // App states
    var activeTab by remember { mutableStateOf("portfolio") }
    var profile by remember { mutableStateOf<String?>(null) }
    var customIdealDist by remember { mutableStateOf<Map<String, Double>?>(null) }
    var testAnswers by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var transactions by remember { mutableStateOf<List<Transaction>>(emptyList()) }
    var plans by remember { mutableStateOf<List<DcaPlan>>(emptyList()) }
    var currency by remember { mutableStateOf("USD") }
    var customAssets by remember { mutableStateOf<List<Asset>>(emptyList()) }
    var realTimePrices by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    var isRefreshingPrices by remember { mutableStateOf(false) }
    var lastPriceUpdateMillis by remember { mutableStateOf<Long?>(null) }
    var fetchedFearGreedIndex by remember { mutableStateOf(50) }
    var priceAlerts by remember { mutableStateOf<List<PriceAlert>>(emptyList()) }
    var newsList by remember { mutableStateOf<List<NewsItem>>(emptyList()) }
    var isRefreshingNews by remember { mutableStateOf(false) }
    var goals by remember { mutableStateOf<List<FinancialGoal>>(emptyList()) }
    var dividends by remember { mutableStateOf<List<DividendEntry>>(emptyList()) }
    var watchlist by remember { mutableStateOf<Set<String>>(emptySet()) }
    var monthlyExpenses by remember { mutableStateOf(1200.0) }

    // Modal control states
    var selectedAsset by remember { mutableStateOf<Asset?>(null) }
    var showDataDialog by remember { mutableStateOf(false) }

    val refreshPrices: () -> Unit = {
        if (!isRefreshingPrices) {
            isRefreshingPrices = true
            coroutineScope.launch {
                try {
                    val allAssets = ASSETS_DB + customAssets
                    val symbols = (allAssets.map { it.yahooSymbol } + listOf("EURUSD=X", "GBPUSD=X", "CHFUSD=X")).distinct()
                    val updated = fetchAllPrices(symbols)
                    FxRateStore.updateFromYahoo(updated)
                    realTimePrices = updated
                    if (updated.isNotEmpty()) lastPriceUpdateMillis = System.currentTimeMillis()
                    checkPriceAlerts(updated, priceAlerts, allAssets, context) { triggeredAlert ->
                        priceAlerts = priceAlerts.map {
                            if (it.id == triggeredAlert.id) it.copy(triggered = true) else it
                        }
                    }
                    Toast.makeText(context, "Precios actualizados en tiempo real", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "Error al actualizar precios", Toast.LENGTH_SHORT).show()
                } finally {
                    isRefreshingPrices = false
                }
            }
        }
    }

    // Initial state load
    LaunchedEffect(Unit) {
        repository.loadMarketCache()?.let { cached ->
            realTimePrices = cached.prices
            lastPriceUpdateMillis = cached.updatedAt
        }
        val loaded = repository.load()
        profile = loaded.profile
        testAnswers = loaded.testAnswers
        transactions = loaded.transactions
        plans = loaded.plans
        currency = loaded.currency
        customAssets = loaded.customAssets
        priceAlerts = loaded.priceAlerts
        goals = loaded.goals
        dividends = loaded.dividends
        watchlist = loaded.watchlist
        customIdealDist = loaded.customIdealDist
        monthlyExpenses = loaded.monthlyExpenses

        coroutineScope.launch {
            try {
                val fng = fetchFearGreedIndex()
                fetchedFearGreedIndex = fng
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        coroutineScope.launch {
            try {
                val news = fetchNewsFeed(ASSETS_DB + loaded.customAssets)
                if (news.isNotEmpty()) {
                    newsList = news
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // Trigger initial real-time price fetch
        isRefreshingPrices = true
        try {
            val allAssets = ASSETS_DB + loaded.customAssets
            val relevantIds = loaded.transactions.map { it.assetId }.toSet() + loaded.priceAlerts.map { it.assetId } + loaded.watchlist
            val symbols = (allAssets.filter { it.id in relevantIds }.map { it.yahooSymbol } + listOf("EURUSD=X", "GBPUSD=X", "CHFUSD=X")).distinct()
            val updated = fetchAllPrices(symbols)
            FxRateStore.updateFromYahoo(updated)
            realTimePrices = updated
            if (updated.isNotEmpty()) lastPriceUpdateMillis = System.currentTimeMillis()
            if (updated.isNotEmpty()) MarketCache.save(context, updated)
            checkPriceAlerts(updated, loaded.priceAlerts, allAssets, context) { triggeredAlert ->
                priceAlerts = priceAlerts.map {
                    if (it.id == triggeredAlert.id) it.copy(triggered = true) else it
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            isRefreshingPrices = false
        }
    }

    // Periodic real-time price updater (runs every 15 seconds)
    LaunchedEffect(customAssets, transactions, priceAlerts, watchlist) {
        while (true) {
            kotlinx.coroutines.delay(60000L)
            try {
                try {
                    val fng = fetchFearGreedIndex()
                    fetchedFearGreedIndex = fng
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                val allAssets = ASSETS_DB + customAssets
                val relevantIds = transactions.map { it.assetId }.toSet() + priceAlerts.map { it.assetId } + watchlist
                val symbols = (allAssets.filter { it.id in relevantIds }.map { it.yahooSymbol } + listOf("EURUSD=X", "GBPUSD=X", "CHFUSD=X")).distinct()
                val updated = fetchAllPrices(symbols)
                FxRateStore.updateFromYahoo(updated)
                if (updated.isNotEmpty()) {
                    realTimePrices = updated
                    lastPriceUpdateMillis = System.currentTimeMillis()
                    checkPriceAlerts(updated, priceAlerts, allAssets, context) { triggeredAlert ->
                        priceAlerts = priceAlerts.map {
                            if (it.id == triggeredAlert.id) it.copy(triggered = true) else it
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // Binance WebSocket for real-time crypto price updates (every 1 second)
    var reconnectTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(customAssets, transactions, priceAlerts, watchlist, reconnectTrigger) {
        val relevantIds = transactions.map { it.assetId }.toSet() + priceAlerts.map { it.assetId } + watchlist
        val cryptos = (ASSETS_DB + customAssets).filter { it.category == "cripto" && it.id in relevantIds }
        if (cryptos.isEmpty()) return@LaunchedEffect

        val streams = cryptos.map { "${it.ticker.lowercase()}usdt@ticker" }.joinToString("/")
        val url = "wss://stream.binance.com:9443/stream?streams=$streams"

        val request = Request.Builder().url(url).build()
        val client = OkHttpClient()

        var webSocket: WebSocket? = null

        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val root = JSONObject(text)
                    if (root.has("data")) {
                        val data = root.getJSONObject("data")
                        if (data.optString("e") == "24hrTicker") {
                            val rawSym = data.getString("s") // e.g. "BTCUSDT"
                            val price = data.getDouble("c")
                            val ticker = rawSym.replace("USDT", "")
                            val yahooSym = "${ticker}-USD"

                            if (price > 0.0) {
                                realTimePrices = realTimePrices + (yahooSym to price)
                                lastPriceUpdateMillis = System.currentTimeMillis()
                                checkPriceAlerts(
                                    realTimePrices,
                                    priceAlerts,
                                    ASSETS_DB + customAssets,
                                    context
                                ) { triggeredAlert ->
                                    priceAlerts = priceAlerts.map {
                                        if (it.id == triggeredAlert.id) it.copy(triggered = true) else it
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                coroutineScope.launch {
                    kotlinx.coroutines.delay(5000)
                    reconnectTrigger += 1
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                coroutineScope.launch {
                    kotlinx.coroutines.delay(5000)
                    reconnectTrigger += 1
                }
            }
        }

        webSocket = client.newWebSocket(request, listener)

        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            webSocket.close(1000, "Closed")
        }
    }

    // Real-time active asset price updater (runs immediately on selection and every 10 seconds while open)
    LaunchedEffect(selectedAsset) {
        val asset = selectedAsset
        if (asset != null && !asset.id.startsWith("custom_") && asset.yahooSymbol != "CASH" && asset.yahooSymbol != "DEP") {
            // First immediate update
            try {
                val freshPrice = fetchYahooPrice(asset.yahooSymbol)
                if (freshPrice != null) {
                    val updated = realTimePrices + (asset.yahooSymbol to freshPrice)
                    realTimePrices = updated
                    lastPriceUpdateMillis = System.currentTimeMillis()
                    checkPriceAlerts(updated, priceAlerts, ASSETS_DB + customAssets, context) { triggeredAlert ->
                        priceAlerts = priceAlerts.map {
                            if (it.id == triggeredAlert.id) it.copy(triggered = true) else it
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            
            // Periodic updates every 10 seconds
            while (true) {
                kotlinx.coroutines.delay(10000L)
                try {
                    val freshPrice = fetchYahooPrice(asset.yahooSymbol)
                    if (freshPrice != null) {
                        val updated = realTimePrices + (asset.yahooSymbol to freshPrice)
                        realTimePrices = updated
                        lastPriceUpdateMillis = System.currentTimeMillis()
                        checkPriceAlerts(updated, priceAlerts, ASSETS_DB + customAssets, context) { triggeredAlert ->
                            priceAlerts = priceAlerts.map {
                                if (it.id == triggeredAlert.id) it.copy(triggered = true) else it
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    // Auto save state on updates
    LaunchedEffect(profile, testAnswers, transactions, plans, currency, customAssets, priceAlerts, goals, dividends, watchlist, customIdealDist, monthlyExpenses) {
        repository.save(
            AppState(
                profile, testAnswers, transactions, plans, currency, customAssets, priceAlerts,
                goals, dividends, watchlist, customIdealDist, monthlyExpenses
            )
        )
    }

    // Portfolio state math derived from transactions list
    val portfolioState = remember(transactions, plans, customAssets, realTimePrices) {
        derivedStateOf {
            val positionsMap = mutableMapOf<String, Pair<Double, Double>>() // assetId -> Pair(units, totalCost)
            val realizedSalesList = mutableListOf<RealizedSale>()
            var totalRealizedPL = 0.0

            val allAssets = ASSETS_DB + customAssets
            val virtualTxs = expandVirtualTransactionsForPlans(plans, allAssets)
            val sortedTxs = (transactions + virtualTxs).sortedWith(
                compareBy<Transaction> { parseTransactionDate(it.date) ?: Long.MAX_VALUE }.thenBy { it.id }
            )
            sortedTxs.forEach { tx ->
                val asset = allAssets.find { it.id == tx.assetId } ?: return@forEach
                val prev = positionsMap[tx.assetId] ?: Pair(0.0, 0.0)
                if (tx.type == "buy") {
                    val newUnits = prev.first + tx.units
                    val newCost = prev.second + tx.amount
                    positionsMap[tx.assetId] = Pair(newUnits, newCost)
                } else if (tx.type == "sell") {
                    val prevUnits = prev.first
                    val prevCost = prev.second
                    if (prevUnits > 0.0) {
                        val avgPrice = prevCost / prevUnits
                        val unitsToSell = kotlin.math.min(tx.units, prevUnits)
                        val costBasisOfSold = avgPrice * unitsToSell
                        val amountReceived = tx.amount
                        val realizedPL = amountReceived - costBasisOfSold

                        totalRealizedPL += realizedPL
                        realizedSalesList.add(
                            RealizedSale(
                                id = tx.id,
                                asset = asset,
                                units = unitsToSell,
                                sellPrice = tx.price,
                                costBasisPrice = avgPrice,
                                amountReceived = amountReceived,
                                realizedPL = realizedPL,
                                date = tx.date
                            )
                        )

                        val newUnits = prevUnits - unitsToSell
                        val newCost = prevCost - costBasisOfSold
                        positionsMap[tx.assetId] = Pair(newUnits, newCost)
                    }
                }
            }

            var totalInvested = 0.0
            var totalCurrentValue = 0.0
            val categories = mutableMapOf("global" to 0.0, "us" to 0.0, "fija" to 0.0, "metales" to 0.0, "cripto" to 0.0)

            val positionsList = positionsMap.mapNotNull { (assetId, pair) ->
                val units = pair.first
                val totalCost = pair.second
                if (units <= 0.0001) return@mapNotNull null

                val asset = (ASSETS_DB + customAssets).find { it.id == assetId } ?: return@mapNotNull null
                val currentPrice = assetPriceInUsd(asset, realTimePrices[asset.yahooSymbol] ?: asset.price, FxRateStore.current)
                val accruedInterest = calculateAccruedInterest(asset, transactions, plans = plans)
                val currentValue = units * currentPrice + accruedInterest
                val pl = currentValue - totalCost
                val plPercent = if (totalCost > 0.0) pl / totalCost else 0.0

                totalInvested += totalCost
                totalCurrentValue += currentValue
                categories[asset.category] = (categories[asset.category] ?: 0.0) + currentValue

                val plan = plans.find { it.assetId == assetId }

                Position(
                    asset = asset,
                    units = units,
                    totalCost = totalCost,
                    avgPrice = if (units > 0.0) totalCost / units else 0.0,
                    currentValue = currentValue,
                    pl = pl,
                    plPercent = plPercent,
                    plan = plan
                )
            }

            val categoriesPercent = categories.mapValues { (_, value) ->
                if (totalCurrentValue > 0.0) (value / totalCurrentValue) * 100.0 else 0.0
            }

            val totalPL = totalCurrentValue - totalInvested
            val totalPLPercent = if (totalInvested > 0.0) totalPL / totalInvested else 0.0

            val xirr = portfolioXirr(transactions, totalCurrentValue)
            val annualizedReturn = xirr ?: 0.0
            PortfolioState(
                positions = positionsList,
                totalInvested = totalInvested,
                totalCurrentValue = totalCurrentValue,
                totalPL = totalPL,
                totalPLPercent = totalPLPercent,
                annualReturn = annualizedReturn,
                annualReturnAvailable = xirr != null,
                categoriesPercent = categoriesPercent,
                rawCategories = categories,
                totalRealizedPL = totalRealizedPL,
                realizedSales = realizedSalesList
            )
        }
    }

    // Cache for historical prices of portfolio assets to show real fluctuations
    var historicalPricesCache by remember { mutableStateOf<Map<String, List<PricePoint>>>(emptyMap()) }
    var portfolioHistoryByTimeframe by remember {
        mutableStateOf<Map<String, List<PricePoint>>>(emptyMap())
    }

    val portfolioAssets = remember(transactions, plans, customAssets) {
        val allAssets = ASSETS_DB + customAssets
        val txAssetIds = transactions.map { it.assetId }
        val fixedPlanAssetIds = plans.mapNotNull { plan ->
            val asset = allAssets.find { it.id == plan.assetId } ?: return@mapNotNull null
            if (asset.category == "fija" || asset.type == "Efectivo") asset.id else null
        }
        (txAssetIds + fixedPlanAssetIds).distinct().mapNotNull { id ->
            allAssets.find { it.id == id }
        }
    }

    LaunchedEffect(portfolioAssets) {
        portfolioAssets.forEach { asset ->
            if (asset.yahooSymbol != "CASH" && asset.yahooSymbol != "DEP" && !asset.id.startsWith("custom_")) {
                if (!historicalPricesCache.containsKey(asset.yahooSymbol)) {
                    launch {
                        try {
                            val history = fetchYahooHistory(asset.yahooSymbol, "5A")
                            if (history != null) {
                                historicalPricesCache = historicalPricesCache + (asset.yahooSymbol to history)
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                }
            }
        }
    }

    // Each selector uses market data with its own range/interval. Keeping these series separate
    // fixes the previous behavior where every short timeframe reused a deterministic template.
    LaunchedEffect(portfolioAssets, transactions, plans, realTimePrices) {
        if (portfolioAssets.isEmpty()) {
            portfolioHistoryByTimeframe = emptyMap()
        } else {
            val assetsSnapshot = ASSETS_DB + customAssets
            val fxSnapshot = FxRateStore.current
            val results = listOf("1D", "1S", "1M", "1A").map { timeframe ->
                async {
                    timeframe to runCatching {
                        fetchPortfolioNetWorthHistory(timeframe, transactions, assetsSnapshot, fxSnapshot, plans)
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().toMap()
            portfolioHistoryByTimeframe = results
        }
    }

    // Historical Net Worth State
    val netWorthHistory = remember(transactions, customAssets, realTimePrices, historicalPricesCache) {
        derivedStateOf {
            calculateNetWorthHistory(transactions, customAssets, realTimePrices, historicalPricesCache)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DarkBackground,
                    titleContentColor = TextPrimary
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.TrendingUp,
                            contentDescription = null,
                            tint = PrimaryBlue,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "ZenVest",
                            style = Typography.titleLarge,
                            fontWeight = FontWeight.Black
                        )
                    }
                },
                actions = {
                    // Currency Toggle Selector
                    Row(
                        modifier = Modifier
                            .background(DarkSurface, RoundedCornerShape(10.dp))
                            .padding(2.dp)
                    ) {
                        listOf("USD", "EUR").forEach { curr ->
                            val isSelected = currency == curr
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) DarkSurfaceVariant else Color.Transparent)
                                    .clickable { currency = curr }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = curr,
                                    color = if (isSelected) TextPrimary else TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(
                        onClick = refreshPrices,
                        enabled = !isRefreshingPrices
                    ) {
                        if (isRefreshingPrices) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = PrimaryBlue
                            )
                        } else {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "Actualizar precios",
                                tint = TextSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(onClick = { activeTab = "test" }) {
                        Icon(
                            Icons.Default.Assignment,
                            contentDescription = "Test Perfil",
                            tint = if (activeTab == "test") PrimaryBlue else TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(onClick = { showDataDialog = true }) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Configuración",
                            tint = TextSecondary
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = DarkSurface,
                tonalElevation = 8.dp
            ) {
                listOf(
                    Triple("portfolio", "Resumen", Icons.Default.AccountBalanceWallet),
                    Triple("ideal", "Actual vs Ideal", Icons.Default.Adjust),
                    Triple("explore", "Explorar", Icons.Default.Search),
                    Triple("plan", "Plan", Icons.Default.TrackChanges),
                    Triple("mas", "Más", Icons.Default.MoreHoriz)
                ).forEach { (tabId, label, icon) ->
                    val isSelected = activeTab == tabId
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { activeTab = tabId },
                        icon = {
                            Icon(
                                imageVector = icon,
                                contentDescription = label,
                                tint = if (isSelected) TextPrimary else TextSecondary
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) TextPrimary else TextSecondary
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = DarkSurfaceVariant
                        )
                    )
                }
            }
        },
        floatingActionButton = {
            if (activeTab == "portfolio" || activeTab == "positions") {
                FloatingActionButton(
                    onClick = { activeTab = "explore" },
                    containerColor = PrimaryBlue,
                    contentColor = Color.White,
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Añadir compra")
                }
            }
        },
        containerColor = DarkBackground
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Tab contents with crossfade animation
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(220))
                },
                label = "pantallas_animadas"
            ) { targetTab ->
                when (targetTab) {
                    "portfolio" -> PortfolioScreen(
                        state = portfolioState.value,
                        netWorthHistory = netWorthHistory.value,
                        netWorthHistoryByTimeframe = portfolioHistoryByTimeframe,
                        plans = plans,
                        currency = currency,
                        transactions = transactions,
                        lastPriceUpdateMillis = lastPriceUpdateMillis,
                        monthlyExpenses = monthlyExpenses,
                        onMonthlyExpensesChange = { monthlyExpenses = it },
                        onAddClick = { activeTab = "explore" },
                        onAssetClick = { selectedAsset = it },
                        initialFearGreedIndex = fetchedFearGreedIndex
                    )
                    "positions" -> PositionsScreen(
                        state = portfolioState.value,
                        currency = currency,
                        transactions = transactions,
                        onAddClick = { activeTab = "explore" },
                        onAssetClick = { selectedAsset = it }
                    )
                    "ideal" -> IdealPortfolioScreen(
                        profile = profile,
                        state = portfolioState.value,
                        currency = currency,
                        customIdealDist = customIdealDist,
                        marketHistories = historicalPricesCache,
                        onApplyOptimalAllocation = { customIdealDist = it },
                        onTestClick = { activeTab = "test" }
                    )
                    "explore" -> ExploreScreen(
                        currency = currency,
                        customAssets = customAssets,
                        realTimePrices = realTimePrices,
                        state = portfolioState.value,
                        watchlist = watchlist,
                        onToggleWatchlist = { assetId ->
                            watchlist = if (assetId in watchlist) watchlist - assetId else watchlist + assetId
                        },
                        onAddCustomAsset = { newAsset ->
                            customAssets = customAssets + newAsset
                        },
                        onAssetClick = { selectedAsset = it }
                    )
                    "test" -> RiskTestScreen(
                        currentProfile = profile,
                        onComplete = { calculatedProfile, answers ->
                            profile = calculatedProfile
                            testAnswers = answers
                            activeTab = "ideal"
                        },
                        onReset = {
                            profile = null
                            testAnswers = emptyMap()
                        }
                    )
                    "plan" -> PlanningScreen(
                        state = portfolioState.value,
                        currency = currency,
                        plans = plans,
                        alerts = priceAlerts,
                        goals = goals,
                        dividends = dividends,
                        customAssets = customAssets,
                        fearGreedIndex = fetchedFearGreedIndex,
                        onAddGoal = { goals = goals + it },
                        onDeleteGoal = { goal -> goals = goals.filterNot { it.id == goal.id } },
                        onAddDividend = { dividends = dividends + it },
                        onDeleteDividend = { dividend -> dividends = dividends.filterNot { it.id == dividend.id } },
                        onImportTransactions = { imported ->
                            val existingKeys = transactions.map { "${it.assetId}|${it.type}|${it.date}|${it.units}|${it.price}" }.toSet()
                            transactions = transactions + imported.filterNot {
                                "${it.assetId}|${it.type}|${it.date}|${it.units}|${it.price}" in existingKeys
                            }
                        }
                    )
                    "mas" -> MasScreen(
                        state = portfolioState.value,
                        currency = currency,
                        transactions = transactions,
                        plans = plans,
                        customAssets = customAssets,
                        priceAlerts = priceAlerts,
                        newsList = newsList,
                        isRefreshingNews = isRefreshingNews,
                        onRefreshNews = {
                            if (!isRefreshingNews) {
                                isRefreshingNews = true
                                coroutineScope.launch {
                                    try {
                                        val news = fetchNewsFeed(ASSETS_DB + customAssets)
                                        if (news.isNotEmpty()) {
                                            newsList = news
                                        }
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    } finally {
                                        isRefreshingNews = false
                                    }
                                }
                            }
                        },
                        onAddAlert = { alert ->
                            priceAlerts = priceAlerts + alert
                        },
                        onDeleteAlert = { alert ->
                            priceAlerts = priceAlerts.filter { it.id != alert.id }
                        },
                        onResetAlert = { alert ->
                            priceAlerts = priceAlerts.map {
                                if (it.id == alert.id) it.copy(triggered = false) else it
                            }
                        },
                        onAddTransaction = { tx ->
                            transactions = transactions + tx
                        },
                        onImportState = { imported ->
                            profile = imported.profile
                            testAnswers = imported.testAnswers
                            transactions = imported.transactions
                            plans = imported.plans
                            currency = imported.currency
                            customAssets = imported.customAssets
                            priceAlerts = imported.priceAlerts
                            goals = imported.goals
                            dividends = imported.dividends
                            watchlist = imported.watchlist
                            customIdealDist = imported.customIdealDist
                            monthlyExpenses = imported.monthlyExpenses
                        },
                        onExportState = {
                            val root = JSONObject()
                            root.put("profile", profile ?: JSONObject.NULL)
                            root.put("currency", currency)

                            val ansObj = JSONObject()
                            testAnswers.forEach { (k, v) -> ansObj.put(k.toString(), v) }
                            root.put("testAnswers", ansObj)

                            val txArr = JSONArray()
                            transactions.forEach { tx ->
                                val o = JSONObject()
                                o.put("id", tx.id)
                                o.put("assetId", tx.assetId)
                                o.put("type", tx.type)
                                o.put("amount", tx.amount)
                                o.put("units", tx.units)
                                o.put("price", tx.price)
                                o.put("source", tx.source)
                                o.put("broker", tx.broker)
                                o.put("date", tx.date)
                                o.put("fees", tx.fees)
                                o.put("taxes", tx.taxes)
                                txArr.put(o)
                            }
                            root.put("transactions", txArr)

                            val pArr = JSONArray()
                            plans.forEach { p ->
                                val o = JSONObject()
                                o.put("id", p.id)
                                o.put("assetId", p.assetId)
                                o.put("amount", p.amount)
                                o.put("frequency", p.frequency)
                                o.put("source", p.source)
                                o.put("startDate", p.startDate)
                                pArr.put(o)
                            }
                            root.put("plans", pArr)

                            val customArr = JSONArray()
                            customAssets.forEach { a ->
                                val o = JSONObject()
                                o.put("id", a.id)
                                o.put("name", a.name)
                                o.put("ticker", a.ticker)
                                o.put("category", a.category)
                                o.put("type", a.type)
                                o.put("price", a.price)
                                o.put("annualReturn", a.annualReturn)
                                o.put("description", a.description)
                                o.put("yahooSymbol", a.yahooSymbol)
                                customArr.put(o)
                            }
                            root.put("customAssets", customArr)

                            val alertsArr = JSONArray()
                            priceAlerts.forEach { alert ->
                                val o = JSONObject()
                                o.put("id", alert.id)
                                o.put("assetId", alert.assetId)
                                o.put("condition", alert.condition)
                                o.put("targetPrice", alert.targetPrice)
                                o.put("triggered", alert.triggered)
                                o.put("createdAt", alert.createdAt)
                                alertsArr.put(o)
                            }
                            root.put("priceAlerts", alertsArr)

                            val goalsArr = JSONArray()
                            goals.forEach { goal ->
                                goalsArr.put(JSONObject().apply {
                                    put("id", goal.id); put("name", goal.name); put("targetAmount", goal.targetAmount)
                                    put("targetDate", goal.targetDate); put("monthlyContribution", goal.monthlyContribution)
                                    put("linkedCategory", goal.linkedCategory ?: JSONObject.NULL); put("createdAt", goal.createdAt)
                                })
                            }
                            root.put("goals", goalsArr)

                            val dividendsArr = JSONArray()
                            dividends.forEach { dividend ->
                                dividendsArr.put(JSONObject().apply {
                                    put("id", dividend.id); put("assetId", dividend.assetId); put("grossAmount", dividend.grossAmount)
                                    put("withholdingTax", dividend.withholdingTax); put("currency", dividend.currency)
                                    put("date", dividend.date); put("reinvested", dividend.reinvested)
                                })
                            }
                            root.put("dividends", dividendsArr)
                            root.put("watchlist", JSONArray(watchlist.toList()))
                            customIdealDist?.let { distribution ->
                                root.put("customIdealDist", JSONObject().apply { distribution.forEach { (key, value) -> put(key, value) } })
                            }
                            root.put("monthlyExpenses", monthlyExpenses)
                            root.put("schemaVersion", 4)

                            root.toString(2)
                        }
                    )
                }
            }
        }
    }

    // Interactive details Modal Bottom Sheet / Dialog
    if (selectedAsset != null) {
        AssetDetailSheet(
            asset = selectedAsset!!,
            currency = currency,
            currentPositions = portfolioState.value.positions,
            realTimePrices = realTimePrices,
            transactions = transactions,
            plans = plans,
            onClose = { selectedAsset = null },
            onBuy = { txAmount, units, pricePerUnit, dateStr, source, fees, taxes ->
                transactions = transactions + Transaction(
                    id = System.currentTimeMillis().toString(),
                    assetId = selectedAsset!!.id,
                    type = "buy",
                    amount = txAmount,
                    units = units,
                    price = pricePerUnit,
                    source = source,
                    broker = source, // Mapped to broker
                    date = dateStr,
                    fees = fees,
                    taxes = taxes
                )
                selectedAsset = null
                Toast.makeText(context, "Compra completada con éxito", Toast.LENGTH_SHORT).show()
            },
            onSell = { txAmount, units, pricePerUnit, dateStr, source, fees, taxes ->
                transactions = transactions + Transaction(
                    id = System.currentTimeMillis().toString(),
                    assetId = selectedAsset!!.id,
                    type = "sell",
                    amount = txAmount,
                    units = units,
                    price = pricePerUnit,
                    source = source,
                    broker = source, // Mapped to broker
                    date = dateStr,
                    fees = fees,
                    taxes = taxes
                )
                selectedAsset = null
                Toast.makeText(context, "Venta completada con éxito", Toast.LENGTH_SHORT).show()
            },
            onAddPlan = { amount, frequency, source, startDate ->
                plans = plans + DcaPlan(
                    id = System.currentTimeMillis().toString(),
                    assetId = selectedAsset!!.id,
                    amount = amount,
                    frequency = frequency,
                    source = source,
                    startDate = startDate
                )
                selectedAsset = null
                Toast.makeText(context, "Plan automático programado", Toast.LENGTH_SHORT).show()
            },
            onDeletePlan = { plan ->
                plans = plans.filter { it.id != plan.id }
                Toast.makeText(context, "Plan automático eliminado", Toast.LENGTH_SHORT).show()
            },
            onDeleteTransaction = { tx ->
                transactions = transactions.filter { it.id != tx.id }
            },
            onUpdateTransaction = { updatedTx ->
                transactions = transactions.map { if (it.id == updatedTx.id) updatedTx else it }
            },
            onUpdateAsset = { updatedAsset ->
                customAssets = customAssets.map { if (it.id == updatedAsset.id) updatedAsset else it }
                selectedAsset = updatedAsset
                Toast.makeText(context, "Activo actualizado con éxito", Toast.LENGTH_SHORT).show()
            },
            onDeleteAsset = { assetToDelete ->
                customAssets = customAssets.filter { it.id != assetToDelete.id }
                transactions = transactions.filter { it.assetId != assetToDelete.id }
                plans = plans.filter { it.assetId != assetToDelete.id }
                selectedAsset = null
                Toast.makeText(context, "Activo y sus transacciones eliminados", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // Settings & Data Modal
    if (showDataDialog) {
        DataManagementDialog(
            profile = profile,
            testAnswers = testAnswers,
            transactions = transactions,
            plans = plans,
            currency = currency,
            customAssets = customAssets,
            onDismiss = { showDataDialog = false },
            onImport = { state ->
                profile = state.profile
                testAnswers = state.testAnswers
                transactions = state.transactions
                plans = state.plans
                currency = state.currency
                customAssets = state.customAssets
                showDataDialog = false
                Toast.makeText(context, "Datos importados correctamente", Toast.LENGTH_SHORT).show()
            },
            onClear = {
                profile = null
                testAnswers = emptyMap()
                transactions = emptyList()
                plans = emptyList()
                currency = "USD"
                customAssets = emptyList()
                priceAlerts = emptyList()
                goals = emptyList()
                dividends = emptyList()
                watchlist = emptySet()
                customIdealDist = null
                monthlyExpenses = 1200.0
                showDataDialog = false
                repository.clear()
                Toast.makeText(context, "Todos los datos se han eliminado", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

// ==========================================
// --- PORTFOLIO SCREEN ---
// ==========================================
@Composable
fun PortfolioScreen(
    state: PortfolioState,
    netWorthHistory: List<PricePoint>,
    netWorthHistoryByTimeframe: Map<String, List<PricePoint>> = emptyMap(),
    plans: List<DcaPlan>,
    currency: String,
    transactions: List<Transaction>,
    lastPriceUpdateMillis: Long? = null,
    monthlyExpenses: Double = 1200.0,
    onMonthlyExpensesChange: (Double) -> Unit = {},
    onAddClick: () -> Unit,
    onAssetClick: (Asset) -> Unit,
    initialFearGreedIndex: Int = 50
) {
    // Sort & Filter state
    var selectedCategoryFilter by remember { mutableStateOf("Todos") }
    var sortBy by remember { mutableStateOf("valor") } // valor, pl, nombre
    var showSortingDialog by remember { mutableStateOf(false) }

    // Fear & Greed / Smart DCA state
    var fearGreedIndex by remember(initialFearGreedIndex) { mutableStateOf(initialFearGreedIndex) }

    val filteredPositions = remember(state.positions, selectedCategoryFilter, sortBy) {
        state.positions.filter { pos ->
            selectedCategoryFilter == "Todos" || pos.asset.category == selectedCategoryFilter
        }.sortedWith { a, b ->
            when (sortBy) {
                "pl" -> b.pl.compareTo(a.pl)
                "nombre" -> a.asset.name.compareTo(b.asset.name)
                else -> b.currentValue.compareTo(a.currentValue)
            }
        }
    }

    val weightedReturn = remember(state.positions, state.totalCurrentValue) {
        if (state.totalCurrentValue > 0.0) {
            state.positions.sumOf { pos ->
                (pos.currentValue / state.totalCurrentValue) * pos.asset.annualReturn
            }
        } else {
            0.08 // default fallback 8%
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                "Mi Cartera",
                style = Typography.titleLarge,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimary
            )
            Text(
                "Visión general de tus inversiones y tu patrimonio",
                style = Typography.bodyLarge,
                color = TextSecondary,
                fontSize = 13.sp
            )
            val pricesAreStale = lastPriceUpdateMillis == null || System.currentTimeMillis() - lastPriceUpdateMillis > 15 * 60 * 1000L
            Text(
                text = lastPriceUpdateMillis?.let {
                    "Cotizaciones ${if (pricesAreStale) "desactualizadas" else "actualizadas"} · ${java.text.SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(java.util.Date(it))}"
                } ?: "Sin cotizaciones en vivo; se muestran valores de referencia",
                color = if (pricesAreStale) ColorWarning else TextMuted,
                fontSize = 10.sp
            )
        }

        // Summary Metric Cards with gradient fill
        item {
            val plPositive = state.totalPL >= 0.0
            val plColor = if (plPositive) ColorProfit else ColorLoss
            val sign = if (plPositive) "+" else ""

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Main Balance Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    border = BorderStroke(1.dp, Brush.linearGradient(listOf(PrimaryBlue, PrimaryIndigo)))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    ) {
                        Text(
                            "VALOR TOTAL DE LA CARTERA",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = formatCurrency(state.totalCurrentValue, currency),
                            color = TextPrimary,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Black
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Invertido", color = TextSecondary, fontSize = 11.sp)
                                Text(
                                    formatCurrency(state.totalInvested, currency),
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(28.dp)
                                    .background(DarkBorder)
                            )
                            Column {
                                Text("Resultado total", color = TextSecondary, fontSize = 11.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "$sign${formatCurrency(state.totalPL, currency)}",
                                        color = plColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = " ($sign${formatPercent(state.totalPLPercent)})",
                                        color = plColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                // Sub Metrics Row
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkSurface)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("Rentabilidad anual (XIRR)", color = TextSecondary, fontSize = 11.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (state.annualReturnAvailable) {
                                    "${if (state.annualReturn >= 0) "+" else ""}${formatPercent(state.annualReturn)}"
                                } else "N/D",
                                color = if (state.annualReturn >= 0) ColorProfit else ColorLoss,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkSurface)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("Retorno Estimado", color = TextSecondary, fontSize = 11.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = formatPercent(weightedReturn),
                                color = PrimaryBlue,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }
        }

        // Section Title & Positions Filter Toolbar
        item {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Mis Activos",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Sort Button
                        IconButton(
                            onClick = { showSortingDialog = true },
                            modifier = Modifier
                                .size(32.dp)
                                .background(DarkSurface, CircleShape)
                        ) {
                            Icon(Icons.Default.Sort, contentDescription = "Ordenar", tint = TextPrimary, modifier = Modifier.size(16.dp))
                        }
                        // Add Button
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(PrimaryBlue.copy(alpha = 0.15f))
                                .clickable { onAddClick() }
                                .border(1.dp, PrimaryBlue, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null,
                                tint = PrimaryBlue,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                "Añadir compra",
                                color = PrimaryBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))

                // Grid of categories (3 columns, 2 rows) instead of horizontal scroll
                val categories = listOf("Todos") + ASSET_CATEGORIES.map { it.id }
                val shortLabels = mapOf(
                    "Todos" to "Todos",
                    "global" to "RV Global",
                    "us" to "RV EE.UU.",
                    "fija" to "Renta Fija",
                    "metales" to "Metales",
                    "cripto" to "Cripto"
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (row in 0 until 2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (col in 0 until 3) {
                                val idx = row * 3 + col
                                if (idx < categories.size) {
                                    val catId = categories[idx]
                                    val label = shortLabels[catId] ?: catId
                                    val isSelected = selectedCategoryFilter == catId
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) PrimaryBlue else DarkSurface)
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) PrimaryBlue else DarkBorder,
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .clickable { selectedCategoryFilter = catId }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (isSelected) TextPrimary else TextSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Positions List
        if (filteredPositions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(54.dp)
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            "Sin activos que mostrar",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            items(filteredPositions) { pos ->
                PositionRowItem(pos = pos, currency = currency, transactions = transactions, onClick = { onAssetClick(pos.asset) })
            }
        }

        // Net Worth Evolution Chart Card
        if (state.totalCurrentValue > 0.0) {
            item {
                var hoverPoint by remember { mutableStateOf<PricePoint?>(null) }
                var selectedTimeframe by remember { mutableStateOf("1A") }
                val filteredHistory = remember(netWorthHistoryByTimeframe, selectedTimeframe) {
                    netWorthHistoryByTimeframe[selectedTimeframe].orEmpty()
                }

                val firstPrice = filteredHistory.firstOrNull()?.price ?: 0.0
                val currentDisplayPrice = hoverPoint?.price ?: state.totalCurrentValue
                val diff = currentDisplayPrice - firstPrice
                val percent = if (firstPrice > 0.0) (diff / firstPrice) * 100.0 else 0.0

                val labelSuffix = when (selectedTimeframe) {
                    "1D" -> "hoy"
                    "1S" -> "esta semana"
                    "1M" -> "este mes"
                    "1A" -> "este año"
                    else -> "en total"
                }

                val isProfit = diff >= 0.0
                val changeColor = if (isProfit) ColorProfit else ColorLoss
                val sign = if (isProfit) "+" else ""
                val formattedDiff = formatCurrency(diff, currency)
                val formattedPercent = String.format("%.2f%%", percent)

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = if (hoverPoint != null) "Patrimonio en ${hoverPoint!!.date}" else "Evolución del Patrimonio",
                                    color = TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = formatCurrency(hoverPoint?.price ?: state.totalCurrentValue, currency),
                                    color = TextPrimary,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "$sign$formattedPercent ($formattedDiff) $labelSuffix",
                                        color = changeColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Default.TrendingUp,
                                contentDescription = null,
                                tint = if (isProfit) ColorProfit else ColorLoss
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(DarkSurfaceVariant, RoundedCornerShape(10.dp))
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val timeframes = listOf("1D" to "1D", "1S" to "1S", "1M" to "1M", "1A" to "1A")
                            timeframes.forEach { (tfId, label) ->
                                val isSelected = tfId == selectedTimeframe
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) PrimaryBlue else Color.Transparent)
                                        .clickable {
                                            selectedTimeframe = tfId
                                            hoverPoint = null
                                        }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = if (isSelected) Color.White else TextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        
                        if (filteredHistory.size >= 2) {
                            CustomAreaChart(
                                points = filteredHistory,
                                seriesKey = selectedTimeframe,
                                categoryColor = if (diff >= 0) ColorProfit else ColorLoss,
                                modifier = Modifier.fillMaxWidth().height(160.dp),
                                onHoverPoint = { hoverPoint = it }
                            )
                        } else {
                            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                                Text("Sin historial real disponible para esta temporalidad", color = TextMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }


        // Donut Chart Allocation Card
        if (state.totalCurrentValue > 0.0) {
            item {
                DonutAllocationChart(state = state, currency = currency)
            }
            item {
                FireMilestonesCard(
                    portfolioValue = state.totalCurrentValue,
                    currency = currency,
                    initialMonthlyExpenses = monthlyExpenses,
                    onMonthlyExpensesChange = onMonthlyExpensesChange
                )
            }
            item {
                FearGreedIndexCard(index = fearGreedIndex, onIndexChange = { fearGreedIndex = it })
            }
        }

        // Riesgo histórico Card
        if (state.totalCurrentValue > 0.0) {
            item {
                val riskStats = remember(state.positions, state.totalCurrentValue) {
                    calculatePortfolioRisk(state.positions, state.totalCurrentValue)
                }
                riskStats?.let { stats ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkSurface)
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text("Riesgo Histórico", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("Estimación basada en las series disponibles; puede incluir datos simulados", color = TextSecondary, fontSize = 11.sp)
                            Spacer(modifier = Modifier.height(14.dp))
                            
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(containerColor = DarkBackground)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text("Peor Caída Registrada", color = TextSecondary, fontSize = 10.sp)
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = formatPercent(stats.maxDrawdown),
                                                color = ColorLoss,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    
                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(containerColor = DarkBackground)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text("Volatilidad Anual", color = TextSecondary, fontSize = 10.sp)
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = formatPercent(stats.volatility),
                                                color = TextPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                                
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(containerColor = DarkBackground)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text("Peor Mes Registrado", color = TextSecondary, fontSize = 10.sp)
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = formatPercent(stats.worstMonth),
                                                color = ColorLoss,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    
                                    Card(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = CardDefaults.cardColors(containerColor = DarkBackground)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            Text("Impacto Peor Caída", color = TextSecondary, fontSize = 10.sp)
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = formatCurrency(stats.potentialDropValue, currency),
                                                color = ColorLoss,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(30.dp))
        }
    }

    // Sort order selection Dialog
    if (showSortingDialog) {
        Dialog(onDismissRequest = { showSortingDialog = false }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Ordenar por:", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Divider(color = DarkBorder)
                    
                    listOf(
                        "valor" to "Mayor Valor",
                        "pl" to "Mayor Rendimiento (Ganancias)",
                        "nombre" to "Nombre del Activo (A-Z)"
                    ).forEach { (sortId, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    sortBy = sortId
                                    showSortingDialog = false
                                }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(label, color = if (sortBy == sortId) PrimaryBlue else TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (sortBy == sortId) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PositionRowItem(
    pos: Position,
    currency: String,
    transactions: List<Transaction>,
    onClick: () -> Unit
) {
    val categoryColor = getCategoryColor(pos.asset.category)
    val plPositive = pos.pl >= 0.0
    val plColor = if (plPositive) ColorProfit else ColorLoss
    val sign = if (plPositive) "+" else ""

    // Find all distinct brokers for this asset
    val brokersForAsset = remember(transactions, pos.asset.id) {
        transactions.filter { it.assetId == pos.asset.id }
            .map { it.broker }
            .distinct()
            .filter { it.isNotEmpty() && it != "Efectivo (Banco)" && it != "Fondo Efectivo" }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Badge with ticker
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(categoryColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                    .border(1.5.dp, categoryColor, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = pos.asset.ticker.take(3),
                    color = categoryColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Details
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = pos.asset.name,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${String.format(Locale.GERMANY, "%,.4f", pos.units)} uds",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                    if (pos.plan != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .background(PrimaryIndigo.copy(alpha = 0.2f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Text("DCA", color = PrimaryIndigo, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if ((pos.asset.category == "fija" || pos.asset.type == "Efectivo") && pos.asset.annualReturn > 0.0) {
                    val dailyInterest = pos.currentValue * (pos.asset.annualReturn / 365.0)
                    if (dailyInterest > 0.0) {
                        Text(
                            text = "Interés: +${formatCurrency(dailyInterest, currency)}/día",
                            color = ColorProfit,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
                
                // Display Broker/Exchange Tags
                if (brokersForAsset.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        brokersForAsset.forEach { brokerName ->
                            Box(
                                modifier = Modifier
                                    .background(DarkBorder.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(brokerName, color = TextSecondary, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }

            // Financial stats
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatCurrency(pos.currentValue, currency),
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "$sign${formatCurrency(pos.pl, currency)}",
                        color = plColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = " (${formatPercent(pos.plPercent)})",
                        color = plColor,
                        fontSize = 10.sp
                    )
                }
            }
        }
    }
}

// ==========================================
// --- IDEAL vs ACTUAL PORTFOLIO SCREEN ---
// ==========================================
@Composable
fun ComparisonProgress(actualPercent: Double, idealPercent: Double, color: Color) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(14.dp)
            .clip(RoundedCornerShape(7.dp))
    ) {
        val width = size.width
        val height = size.height

        // Background Track
        drawRoundRect(
            color = Color(0xFF1F2937),
            size = size
        )

        // Actual Allocation fill
        val actualWidth = (actualPercent / 100.0).coerceIn(0.0, 1.0) * width
        drawRoundRect(
            color = color,
            size = Size(actualWidth.toFloat(), height)
        )

        // Ideal Allocation target marker
        val idealX = (idealPercent / 100.0).coerceIn(0.0, 1.0) * width
        drawLine(
            color = Color.White,
            start = Offset(idealX.toFloat(), 0f),
            end = Offset(idealX.toFloat(), height),
            strokeWidth = 2.5.dp.toPx()
        )
    }
}

@Composable
fun IdealPortfolioScreen(
    profile: String?,
    state: PortfolioState,
    currency: String,
    customIdealDist: Map<String, Double>?,
    marketHistories: Map<String, List<PricePoint>> = emptyMap(),
    onApplyOptimalAllocation: (Map<String, Double>) -> Unit,
    onTestClick: () -> Unit
) {
    if (profile == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.Adjust,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier.size(72.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                "Determina tu cartera ideal",
                style = Typography.titleMedium,
                fontSize = 20.sp,
                color = TextPrimary
            )
            Text(
                "Completa el test de idoneidad financiera (MIFID) para que nuestro asesor inteligente calcule la proporción de activos ideal para ti.",
                color = TextSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp, bottom = 24.dp)
            )
            Button(
                onClick = onTestClick,
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Realizar test ahora →", fontWeight = FontWeight.Bold)
            }
        }
        return
    }

    val idealDist = customIdealDist ?: (IDEAL_PORTFOLIOS[profile] ?: emptyMap())

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                "Mi Cartera Ideal",
                style = Typography.titleLarge,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimary
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Perfil asignado: ", color = TextSecondary, fontSize = 13.sp)
                Text(
                    text = profile.uppercase(),
                    color = PrimaryBlue,
                    fontWeight = FontWeight.Black,
                    fontSize = 13.sp
                )
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        "ASIGNACIÓN ACTUAL VS ASIGNACIÓN OBJETIVO",
                        color = TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(20.dp))

                    ASSET_CATEGORIES.forEachIndexed { index, cat ->
                        val currentP = state.categoriesPercent[cat.id] ?: 0.0
                        val idealP = idealDist[cat.id] ?: 0.0
                        val categoryColor = getCategoryColor(cat.id)

                        val diff = currentP - idealP
                        val toBalance = (idealP / 100.0) * state.totalCurrentValue - (state.rawCategories[cat.id] ?: 0.0)

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(categoryColor, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(cat.name, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Row {
                                    Text("${String.format(Locale.GERMANY, "%,.1f", currentP)}%", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Text(" / Objetivo: ${idealP.roundToInt()}%", color = TextSecondary, fontSize = 11.sp)
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            ComparisonProgress(actualPercent = currentP, idealPercent = idealP, color = categoryColor)

                            if (state.totalCurrentValue > 0.0 && abs(diff) > 1.5) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Desviación: ${if (diff > 0) "+" else ""}${String.format(Locale.GERMANY, "%,.1f", diff)}%",
                                        color = TextSecondary,
                                        fontSize = 10.sp
                                    )
                                    Text(
                                        text = if (toBalance > 0) "Falta comprar ${formatCurrency(toBalance, currency)}"
                                        else "Sobra vender ${formatCurrency(abs(toBalance), currency)}",
                                        color = if (toBalance > 0) ColorProfit else ColorWarning,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(18.dp))
                        }
                    }
                }
            }
        }

        if (state.totalCurrentValue > 0.0) {
            item {
                MarkowitzOptimizerSection(
                    state = state,
                    currency = currency,
                    currentIdealDist = idealDist,
                    marketHistories = marketHistories,
                    onApplyOptimalAllocation = onApplyOptimalAllocation
                )
            }
            item {
                SmartRebalancerSection(
                    state = state,
                    currency = currency,
                    idealDist = idealDist
                )
            }
        }

        // Retake test footer
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PrimaryBlue.copy(alpha = 0.1f)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, PrimaryBlue.copy(alpha = 0.2f), RoundedCornerShape(16.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Revisa tu perfil si cambian tus metas.",
                        color = TextPrimary,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = onTestClick,
                        colors = ButtonDefaults.buttonColors(containerColor = DarkSurface),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Rehacer test", color = TextPrimary, fontSize = 11.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

// ==========================================
// --- EXPLORE SCREEN ---
// ==========================================
@Composable
fun ExploreScreen(
    currency: String,
    customAssets: List<Asset>,
    realTimePrices: Map<String, Double> = emptyMap(),
    state: PortfolioState,
    watchlist: Set<String> = emptySet(),
    onToggleWatchlist: (String) -> Unit = {},
    onAddCustomAsset: (Asset) -> Unit,
    onAssetClick: (Asset) -> Unit
) {
    var activeExploreTab by remember { mutableStateOf("Activos") }
    var selectedFilter by remember { mutableStateOf("Todos") }
    var searchQuery by remember { mutableStateOf("") }
    var showAddCustomDialog by remember { mutableStateOf(false) }
    val filters = listOf("Todos", "Favoritos", "Acciones", "ETFs", "Cripto", "Derivados", "Efectivo")

    val filteredAssets = remember(selectedFilter, searchQuery, customAssets, watchlist) {
        (ASSETS_DB + customAssets).filter { asset ->
            val matchesFilter = selectedFilter == "Todos" ||
                (selectedFilter == "Favoritos" && asset.id in watchlist) || asset.type == selectedFilter
            val matchesSearch = asset.name.contains(searchQuery, ignoreCase = true) ||
                    asset.ticker.contains(searchQuery, ignoreCase = true) ||
                    asset.id.contains(searchQuery, ignoreCase = true) ||
                    asset.description.contains(searchQuery, ignoreCase = true)
            matchesFilter && matchesSearch
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // Tab Selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkSurface, RoundedCornerShape(12.dp))
                .padding(4.dp)
        ) {
            listOf(
                Triple("Activos", "Activos", Modifier.weight(1f)),
                Triple("Oportunidades", "Escáner", Modifier.weight(1f)),
                Triple("Crisis", "Simulador de Crisis", Modifier.weight(1.3f))
            ).forEach { (tab, label, weightModifier) ->
                val isSelected = activeExploreTab == tab
                Box(
                    modifier = weightModifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) DarkSurfaceVariant else Color.Transparent)
                        .clickable { activeExploreTab = tab }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) TextPrimary else TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (activeExploreTab == "Activos") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Explorar Activos",
                        style = Typography.titleLarge,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimary
                    )
                    Text(
                        "Simula transacciones o programa planes en activos",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
                Button(
                    onClick = { showAddCustomDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Crear activo", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            // Search Input
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Buscar activos (ej. AAPL, S&P 500)", fontSize = 12.sp, color = TextMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                textStyle = TextStyle(fontSize = 13.sp, color = TextPrimary),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = DarkSurface,
                    unfocusedContainerColor = DarkSurface,
                    focusedBorderColor = PrimaryBlue,
                    unfocusedBorderColor = DarkBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))

            // Grid of filters (3 columns, 2 rows) instead of horizontal scroll
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                for (row in 0 until ((filters.size + 2) / 3)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (col in 0 until 3) {
                            val idx = row * 3 + col
                            if (idx < filters.size) {
                                val filter = filters[idx]
                                val isSelected = selectedFilter == filter
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSelected) PrimaryBlue else DarkSurface)
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) PrimaryBlue else DarkBorder,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { selectedFilter = filter }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = filter,
                                        color = if (isSelected) TextPrimary else TextSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            // Asset Cards Grid
            LazyVerticalGrid(
                columns = GridCells.Fixed(1),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filteredAssets) { asset ->
                    val catColor = getCategoryColor(asset.category)
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAssetClick(asset) },
                        colors = CardDefaults.cardColors(containerColor = DarkSurface),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        asset.name,
                                        color = TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            asset.ticker,
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .background(DarkSurfaceVariant, RoundedCornerShape(4.dp))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(asset.type, color = TextMuted, fontSize = 11.sp)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onToggleWatchlist(asset.id) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            if (asset.id in watchlist) Icons.Default.Star else Icons.Default.StarBorder,
                                            contentDescription = if (asset.id in watchlist) "Quitar de favoritos" else "Añadir a favoritos",
                                            tint = if (asset.id in watchlist) ColorWarning else TextMuted
                                        )
                                    }
                                    Box(modifier = Modifier.size(10.dp).background(catColor, CircleShape))
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                asset.description,
                                color = TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 16.sp
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider(color = DarkBorder, thickness = 0.5.dp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text(
                                    formatCurrency(assetPriceInUsd(asset, realTimePrices[asset.yahooSymbol] ?: asset.price, FxRateStore.current), currency),
                                    color = TextPrimary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Black
                                )
                                Box(
                                    modifier = Modifier
                                        .background(ColorProfit.copy(alpha = 0.1f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        "Supuesto ${formatPercent(asset.annualReturn)}/año",
                                        color = ColorProfit,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (activeExploreTab == "Oportunidades") {
            EmaOpportunityScanner(
                currency = currency,
                customAssets = customAssets,
                onAssetClick = onAssetClick
            )
        } else {
            CrisisSimulatorTab(
                state = state,
                currency = currency
            )
        }

        if (showAddCustomDialog) {
            AddCustomAssetDialog(
                onDismiss = { showAddCustomDialog = false },
                onSave = { newAsset ->
                    onAddCustomAsset(newAsset)
                    showAddCustomDialog = false
                }
            )
        }
    }
}

// ==========================================
// --- RISK TEST SCREEN ---
// ==========================================
@Composable
fun RiskTestScreen(
    currentProfile: String?,
    onComplete: (String, Map<Int, Int>) -> Unit,
    onReset: () -> Unit
) {
    var step by remember { mutableStateOf(0) }
    val answers = remember { mutableStateMapOf<Int, Int>() }

    if (currentProfile != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = ColorProfit,
                modifier = Modifier.size(80.dp)
            )
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                "Test de Idoneidad Completado",
                style = Typography.titleMedium,
                fontSize = 20.sp,
                color = TextPrimary
            )
            Text(
                "Tu perfil regulatorio de inversión asignado es:",
                color = TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
            )
            Box(
                modifier = Modifier
                    .background(PrimaryBlue.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 24.dp, vertical = 10.dp)
            ) {
                Text(
                    text = currentProfile.uppercase(),
                    color = PrimaryBlue,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black
                )
            }
            Spacer(modifier = Modifier.height(30.dp))
            TextButton(onClick = {
                step = 0
                answers.clear()
                onReset()
            }) {
                Text(
                    "Volver a responder el test",
                    color = TextSecondary,
                    fontWeight = FontWeight.Bold,
                    style = Typography.labelLarge
                )
            }
        }
        return
    }

    val q = QUESTIONS[step]
    val progress = step.toFloat() / QUESTIONS.size.toFloat()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            "Test de Perfil",
            style = Typography.titleLarge,
            fontSize = 24.sp,
            fontWeight = FontWeight.ExtraBold,
            color = TextPrimary
        )
        Text(
            "15 preguntas MIFID/ESMA para analizar tu tolerancia al riesgo.",
            style = Typography.bodyLarge,
            color = TextSecondary,
            fontSize = 13.sp
        )
        Spacer(modifier = Modifier.height(16.dp))

        // Progress Bar
        Column(modifier = Modifier.fillMaxWidth()) {
            LinearProgressIndicator(
                progress = progress,
                color = PrimaryBlue,
                trackColor = DarkSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Pregunta ${step + 1} de ${QUESTIONS.size}",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${(progress * 100).roundToInt()}% completado",
                    color = TextMuted,
                    fontSize = 11.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))

        // Question Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = DarkSurface),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "${q.id}. ${q.question}",
                    color = TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 24.sp
                )
                Spacer(modifier = Modifier.height(24.dp))

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    q.options.forEach { opt ->
                        val parts = opt.text.split("(")
                        val title = parts[0].trim()
                        val desc = if (parts.size > 1) parts[1].replace(")", "") else ""

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    answers[q.id] = opt.points
                                    if (step < QUESTIONS.size - 1) {
                                        step++
                                    } else {
                                        // Final calculations
                                        val totalPoints = answers.values.sum()
                                        val finalProfile = when {
                                            totalPoints > 42 -> "agresivo"
                                            totalPoints > 28 -> "equilibrado"
                                            else -> "conservador"
                                        }
                                        onComplete(finalProfile, answers.toMap())
                                    }
                                },
                            colors = CardDefaults.cardColors(containerColor = DarkSurfaceVariant),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    if (desc.isNotEmpty()) {
                                        Text(desc, color = TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                                    }
                                }
                                Icon(
                                    Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

// ==========================================
// --- AI ADVISOR SCREEN ---
// ==========================================
@Composable
fun AiAdvisorScreen(
    state: PortfolioState,
    currency: String,
    fearGreedIndex: Int
) {
    val heldPositions = remember(state.positions) {
        state.positions.filter { it.units > 0.0001 }
    }

    var worstPosition by remember(heldPositions) {
        mutableStateOf<Position?>(null)
    }
    var worstPnlPct = 0.0

    LaunchedEffect(heldPositions) {
        var tempWorst: Position? = null
        var tempMinPct = 0.0
        heldPositions.forEach { pos ->
            val pnlPct = pos.plPercent
            if (pnlPct < tempMinPct) {
                tempMinPct = pnlPct
                tempWorst = pos
            }
        }
        worstPosition = tempWorst
        worstPnlPct = tempMinPct
    }
    val worstPnlPercentage = worstPnlPct * 100.0

    val fngValue = fearGreedIndex
    val fngLabel = when {
        fngValue <= 25 -> "Miedo Extremo 😨"
        fngValue <= 45 -> "Miedo 😟"
        fngValue <= 55 -> "Neutral 😐"
        fngValue <= 75 -> "Codicia 😏"
        else -> "Codicia Extrema 🤑"
    }

    val (adviceTitle, adviceMsg, themeColor) = when {
        fngValue <= 25 -> {
            val coinName = worstPosition?.asset?.name
            val msg = if (coinName != null && worstPnlPercentage < -10.0) {
                "El índice de sentimiento cripto está en Miedo Extremo ($fngValue/100) y tu posición en $coinName acumula una variación de ${String.format(Locale.GERMANY, "%,.1f", worstPnlPercentage)}%. Revisa si una aportación encaja con tu objetivo, liquidez y límite de riesgo antes de actuar."
            } else {
                "El índice de sentimiento cripto está en Miedo Extremo ($fngValue/100). Es una observación de mercado, no una señal de compra; conserva tu disciplina y revisa tu plan."
            }
            Triple("Sentimiento cripto: miedo extremo", msg, ColorProfit)
        }
        fngValue <= 45 -> {
            val coinName = worstPosition?.asset?.name
            val msg = if (coinName != null && worstPnlPercentage < -5.0) {
                "Hay cautela en el mercado cripto ($fngValue/100). Tu posición en $coinName varía ${String.format(Locale.GERMANY, "%,.1f", worstPnlPercentage)}%. Contrasta este dato con tu distribución objetivo y horizonte."
            } else {
                "El mercado cripto refleja miedo moderado ($fngValue/100). Si tienes un DCA, revisa que el importe siga dentro de tu presupuesto y plan."
            }
            Triple("Sentimiento cripto: miedo", msg, PrimaryBlue)
        }
        fngValue <= 55 -> {
            Triple(
                "⚖️ Mantener y Observar (Neutral)",
                "El índice cripto es neutral ($fngValue/100). No existe una señal clara; revisa tu plan sin tomar este indicador como recomendación.",
                TextSecondary
            )
        }
        fngValue <= 75 -> {
            Triple(
                "⚠️ Cautela en Compras (Codicia)",
                "El mercado cripto muestra optimismo elevado ($fngValue/100). Comprueba que cualquier decisión respete tu distribución y tolerancia al riesgo.",
                ColorWarning
            )
        }
        else -> {
            Triple(
                "Sentimiento cripto: codicia extrema",
                "El índice cripto está en Codicia Extrema ($fngValue/100). Esto no predice una corrección; úsalo únicamente como contexto y revisa tu exposición.",
                ColorLoss
            )
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                "Asistente Smart DCA ⚡",
                style = Typography.titleLarge,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimary
            )
            Text(
                "Observaciones explicables basadas en un indicador externo de sentimiento cripto",
                style = Typography.bodyLarge,
                color = TextSecondary,
                fontSize = 13.sp
            )
        }

        // Card 1: Fear & Greed status
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("SENTIMIENTO GLOBAL DE MERCADO", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$fngValue/100",
                            color = themeColor,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Black
                        )
                        Box(
                            modifier = Modifier
                                .border(1.dp, themeColor, RoundedCornerShape(20.dp))
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = fngLabel,
                                color = themeColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Progress bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(DarkBackground)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fngValue / 100f)
                                .clip(RoundedCornerShape(4.dp))
                                .background(themeColor)
                        )
                    }
                }
            }
        }

        // Card 2: Smart DCA Advice
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, themeColor)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = adviceTitle,
                        color = themeColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = adviceMsg,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }

        // Card 3: Portfolio Worst Performer Detail (if any)
        if (worstPosition != null && worstPnlPct < 0.0) {
            val asset = worstPosition!!.asset
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("ACTIVO MÁS DESCONTADO EN CARTERA", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(asset.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text("${worstPosition!!.units} ${asset.ticker}", color = TextSecondary, fontSize = 12.sp)
                            }
                            Text(
                                text = "${String.format(Locale.GERMANY, "%,.1f", worstPnlPercentage)}%",
                                color = ColorLoss,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(color = DarkBorder, thickness = 0.5.dp)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "💡 Sugerencia: Promediar este activo con DCA te permitirá bajar significativamente el breakeven de $${String.format(Locale.GERMANY, "%,.2f", worstPosition!!.avgPrice)} a un nivel más cercano al precio actual de $${String.format(Locale.GERMANY, "%,.2f", asset.price)}.",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }

        // Card 4: General Tips
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("REGLAS CLAVE PARA DCA", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)

                    listOf(
                        "1. Compra consistentemente sin importar la dirección diaria del precio.",
                        "2. Incrementa el monto del DCA en zonas de Miedo Extremo (ofertas).",
                        "3. Evita comprar de golpe (All-In) durante fases de euforia o máximos históricos.",
                        "4. Conserva liquidez (estable en fiat/USDT) para aprovechar caídas imprevistas."
                    ).forEach { rule ->
                        Text(rule, color = TextPrimary, fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(30.dp))
        }
    }
}

// ==========================================
// --- CUSTOM CANVAS CHART ---
// ==========================================
@Composable
fun CustomAreaChart(
    points: List<PricePoint>,
    categoryColor: Color,
    modifier: Modifier = Modifier,
    seriesKey: Any? = points,
    onHoverPoint: (PricePoint?) -> Unit
) {
    var touchX by remember(seriesKey) { mutableStateOf<Float?>(null) }
    var canvasWidth by remember { mutableStateOf(0f) }

    LaunchedEffect(touchX, points, canvasWidth) {
        val tx = touchX
        if (tx == null || points.size < 2 || canvasWidth <= 0f) {
            onHoverPoint(null)
        } else {
            val hoverIdx = ((tx / canvasWidth) * (points.size - 1)).roundToInt().coerceIn(0, points.size - 1)
            onHoverPoint(points[hoverIdx])
        }
    }

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(seriesKey, points.size) {
                    detectDragGestures(
                        onDragStart = { offset -> touchX = offset.x },
                        onDrag = { change, _ -> touchX = change.position.x },
                        onDragEnd = {
                            touchX = null
                            onHoverPoint(null)
                        },
                        onDragCancel = {
                            touchX = null
                            onHoverPoint(null)
                        }
                    )
                }
        ) {
            val width = size.width
            val height = size.height
            canvasWidth = width
            val minPrice = points.minOfOrNull { it.price } ?: 0.0
            val maxPrice = points.maxOfOrNull { it.price } ?: 1.0
            val isFlat = maxPrice <= minPrice
            val priceRange = if (!isFlat) maxPrice - minPrice else 1.0

            val count = points.size
            if (count < 2) return@Canvas

            // Calculate scaled coordinates (center flat lines vertically)
            val scaledPoints = points.mapIndexed { idx, point ->
                val px = idx * (width / (count - 1))
                val py = if (isFlat) {
                    height / 2f
                } else {
                    (height - 20f - ((point.price - minPrice) / priceRange) * (height - 40f)).toFloat()
                }
                Offset(px, py)
            }

            // Draw background horizontal grid lines
            for (i in 1..3) {
                val gridY = i * (height / 4f)
                drawLine(
                    color = Color(0xFF1F2937),
                    start = Offset(0f, gridY),
                    end = Offset(width, gridY),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // Draw Area Gradient path
            val fillPath = Path().apply {
                moveTo(scaledPoints[0].x, scaledPoints[0].y)
                for (i in 1 until scaledPoints.size) {
                    lineTo(scaledPoints[i].x, scaledPoints[i].y)
                }
                lineTo(width, height)
                lineTo(0f, height)
                close()
            }

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(categoryColor.copy(alpha = 0.35f), Color.Transparent),
                    startY = 0f,
                    endY = height
                )
            )

            // Draw main curve stroke path
            val strokePath = Path().apply {
                moveTo(scaledPoints[0].x, scaledPoints[0].y)
                for (i in 1 until scaledPoints.size) {
                    lineTo(scaledPoints[i].x, scaledPoints[i].y)
                }
            }

            drawPath(
                path = strokePath,
                color = categoryColor,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )

            // Handle touch interactions
            touchX?.let { tx ->
                val hoverIdx = ((tx / width) * (count - 1)).roundToInt().coerceIn(0, count - 1)
                val hoverOffset = scaledPoints[hoverIdx]

                drawLine(
                    color = Color.White.copy(alpha = 0.4f),
                    start = Offset(hoverOffset.x, 0f),
                    end = Offset(hoverOffset.x, height),
                    strokeWidth = 1.5.dp.toPx()
                )

                drawCircle(
                    color = Color.White,
                    radius = 6.dp.toPx(),
                    center = hoverOffset
                )
                drawCircle(
                    color = categoryColor,
                    radius = 3.dp.toPx(),
                    center = hoverOffset
                )
            }
        }
    }
}

// ==========================================
// --- PROJECTION CHART ---
// ==========================================
@Composable
fun ProjectionChart(
    points: List<ProjectionPoint>,
    currency: String,
    modifier: Modifier = Modifier
) {
    var touchX by remember { mutableStateOf<Float?>(null) }
    var hoverPoint by remember { mutableStateOf<ProjectionPoint?>(null) }

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset -> touchX = offset.x },
                        onDrag = { change, _ -> touchX = change.position.x },
                        onDragEnd = {
                            touchX = null
                            hoverPoint = null
                        },
                        onDragCancel = {
                            touchX = null
                            hoverPoint = null
                        }
                    )
                }
        ) {
            val width = size.width
            val height = size.height
            val size = points.size
            if (size < 2) return@Canvas

            val maxVal = points.maxOf { it.projectedValue }.coerceAtLeast(1.0)
            val minVal = 0.0
            val valRange = maxVal - minVal

            val scaledProjected = points.mapIndexed { idx, point ->
                val px = idx * (width / (size - 1))
                val py = height - 20f - (point.projectedValue / valRange) * (height - 40f)
                Offset(px, py.toFloat())
            }

            val scaledInvested = points.mapIndexed { idx, point ->
                val px = idx * (width / (size - 1))
                val py = height - 20f - (point.investedValue / valRange) * (height - 40f)
                Offset(px, py.toFloat())
            }

            // Draw grid lines
            for (i in 1..3) {
                val gridY = i * (height / 4f)
                drawLine(
                    color = Color(0xFF1F2937),
                    start = Offset(0f, gridY),
                    end = Offset(width, gridY),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // Draw Projected line
            val projPath = Path().apply {
                moveTo(scaledProjected[0].x, scaledProjected[0].y)
                for (i in 1 until size) {
                    lineTo(scaledProjected[i].x, scaledProjected[i].y)
                }
            }
            drawPath(projPath, ColorProfit, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))

            // Draw Invested line
            val invPath = Path().apply {
                moveTo(scaledInvested[0].x, scaledInvested[0].y)
                for (i in 1 until size) {
                    lineTo(scaledInvested[i].x, scaledInvested[i].y)
                }
            }
            drawPath(invPath, TextSecondary, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))

            // Hover indicator
            touchX?.let { tx ->
                val hoverIdx = ((tx / width) * (size - 1)).roundToInt().coerceIn(0, size - 1)
                hoverPoint = points[hoverIdx]
                val projOffset = scaledProjected[hoverIdx]
                
                drawLine(
                    color = Color.White.copy(alpha = 0.4f),
                    start = Offset(projOffset.x, 0f),
                    end = Offset(projOffset.x, height),
                    strokeWidth = 1.5.dp.toPx()
                )
                
                drawCircle(color = Color.White, radius = 5.dp.toPx(), center = projOffset)
                drawCircle(color = ColorProfit, radius = 3.dp.toPx(), center = projOffset)
            }
        }

        // Overlay Tooltip
        hoverPoint?.let { hp ->
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .background(DarkSurfaceVariant.copy(alpha = 0.9f), RoundedCornerShape(8.dp))
                    .padding(8.dp)
                    .border(1.dp, DarkBorder, RoundedCornerShape(8.dp))
            ) {
                Text(hp.year, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Proyectado: ${formatCurrency(hp.projectedValue, currency)}", color = ColorProfit, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Invertido: ${formatCurrency(hp.investedValue, currency)}", color = TextSecondary, fontSize = 10.sp)
            }
        }
    }
}

// ==========================================
// --- ASSET DETAIL SHEET ---
// ==========================================
@Composable
fun AssetDetailSheet(
    asset: Asset,
    currency: String,
    currentPositions: List<Position>,
    realTimePrices: Map<String, Double> = emptyMap(),
    transactions: List<Transaction>,
    plans: List<DcaPlan> = emptyList(),
    onClose: () -> Unit,
    onBuy: (txAmount: Double, units: Double, pricePerUnit: Double, dateStr: String, source: String, fees: Double, taxes: Double) -> Unit,
    onSell: (txAmount: Double, units: Double, pricePerUnit: Double, dateStr: String, source: String, fees: Double, taxes: Double) -> Unit,
    onAddPlan: (amount: Double, frequency: String, source: String, startDate: String) -> Unit,
    onDeletePlan: (DcaPlan) -> Unit = {},
    onDeleteTransaction: (Transaction) -> Unit,
    onUpdateTransaction: (Transaction) -> Unit,
    onUpdateAsset: ((Asset) -> Unit)? = null,
    onDeleteAsset: ((Asset) -> Unit)? = null
) {
    val categoryColor = getCategoryColor(asset.category)
    val ownedPosition = currentPositions.find { it.asset.id == asset.id }

    var actionTab by remember { mutableStateOf("comprar") } // comprar, vender, plan, simular
    var hoverPoint by remember { mutableStateOf<PricePoint?>(null) }
    var txToEdit by remember { mutableStateOf<Transaction?>(null) }
    var txToDelete by remember { mutableStateOf<Transaction?>(null) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }

    val isFixedOrCash = asset.category == "fija" || asset.type == "Efectivo"
    val isNonYahooAsset = asset.id.startsWith("custom_") || asset.yahooSymbol == "CASH" || asset.yahooSymbol == "DEP"
    var selectedTimeframe by remember { mutableStateOf("5A") }
    var chartPoints by remember(asset) { mutableStateOf(asset.history) }
    var isLoadingChart by remember { mutableStateOf(false) }
    val currentPrice = assetPriceInUsd(asset, realTimePrices[asset.yahooSymbol] ?: asset.price, FxRateStore.current)
    val displayedDefaultValue = if (isFixedOrCash && isNonYahooAsset && ownedPosition != null) {
        ownedPosition.currentValue
    } else {
        currentPrice
    }

    LaunchedEffect(asset, selectedTimeframe, realTimePrices, transactions, plans) {
        isLoadingChart = true
        if (isNonYahooAsset && isFixedOrCash) {
            chartPoints = buildFixedIncomeChartPoints(asset, selectedTimeframe, transactions, plans, FxRateStore.current)
        } else if (selectedTimeframe == "5A") {
            var fetched: List<PricePoint>? = null
            if (!isNonYahooAsset) {
                fetched = fetchYahooHistory(asset.yahooSymbol, "5A")
            }
            chartPoints = (fetched ?: asset.history).map { point ->
                point.copy(price = assetPriceInUsd(asset, point.price, FxRateStore.current))
            }
        } else {
            if (!isNonYahooAsset) {
                val fetched = fetchYahooHistory(asset.yahooSymbol, selectedTimeframe)?.map { point ->
                    point.copy(price = assetPriceInUsd(asset, point.price, FxRateStore.current))
                }
                chartPoints = fetched ?: simulateTimeframeHistory(asset, selectedTimeframe, currentPrice)
            } else {
                chartPoints = simulateTimeframeHistory(asset, selectedTimeframe, currentPrice)
            }
        }
        isLoadingChart = false
    }

    LaunchedEffect(asset, selectedTimeframe) {
        hoverPoint = null
    }

    Dialog(onDismissRequest = onClose) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = asset.name,
                            style = Typography.titleLarge,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                            color = TextPrimary
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = asset.ticker,
                                color = categoryColor,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .background(categoryColor.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(asset.type, color = TextMuted, fontSize = 11.sp)
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (asset.id.startsWith("custom_")) {
                            IconButton(
                                onClick = { showEditDialog = true },
                                modifier = Modifier.background(DarkSurfaceVariant, CircleShape)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "Editar Activo", tint = TextPrimary)
                            }
                            IconButton(
                                onClick = { showDeleteConfirmDialog = true },
                                modifier = Modifier.background(DarkSurfaceVariant, CircleShape)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Eliminar Activo", tint = ColorLoss)
                            }
                        }
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.background(DarkSurfaceVariant, CircleShape)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cerrar", tint = TextPrimary)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable container for charts and interactive forms
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    // Price / Chart Card
                    Card(
                        colors = CardDefaults.cardColors(containerColor = DarkBackground),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = when {
                                            hoverPoint != null -> hoverPoint!!.date
                                            isFixedOrCash && isNonYahooAsset && ownedPosition != null -> "Saldo total (con intereses)"
                                            else -> "Precio actual"
                                        },
                                        color = TextSecondary,
                                        fontSize = 11.sp
                                    )
                                    Text(
                                        text = formatCurrency(
                                            hoverPoint?.price ?: displayedDefaultValue,
                                            currency
                                        ),
                                        color = TextPrimary,
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .background(ColorProfit.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        "Supuesto ${formatPercent(asset.annualReturn)}/año",
                                        color = ColorProfit,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            // Chart Canvas
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CustomAreaChart(
                                    points = chartPoints,
                                    seriesKey = selectedTimeframe,
                                    categoryColor = categoryColor,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer(alpha = if (isLoadingChart) 0.3f else 1.0f),
                                    onHoverPoint = { hoverPoint = it }
                                )
                                if (isLoadingChart) {
                                    CircularProgressIndicator(
                                        color = categoryColor,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(DarkBackground, RoundedCornerShape(10.dp))
                            .padding(2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(
                            "4h" to "4H",
                            "1d" to "1D",
                            "1s" to "1S",
                            "5A" to "5A"
                        ).forEach { (tfKey, tfLabel) ->
                            val isSelected = selectedTimeframe == tfKey
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) DarkSurface else Color.Transparent)
                                    .clickable { selectedTimeframe = tfKey }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tfLabel,
                                    color = if (isSelected) TextPrimary else TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    if (ownedPosition != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Card(
                            colors = CardDefaults.cardColors(containerColor = DarkSurfaceVariant),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text("Posees actualmente", color = TextSecondary, fontSize = 10.sp)
                                        Text(
                                            "${String.format(Locale.GERMANY, "%,.4f", ownedPosition.units)} uds",
                                            color = TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("Valor actual / Coste", color = TextSecondary, fontSize = 10.sp)
                                        Text(
                                            "${formatCurrency(ownedPosition.currentValue, currency)} (Coste: ${
                                                formatCurrency(ownedPosition.totalCost, currency)
                                            })",
                                            color = TextPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                if ((asset.category == "fija" || asset.type == "Efectivo") && (asset.annualReturn > 0.0 || asset.rateHistory.any { it.rate > 0.0 })) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = DarkBorder, thickness = 0.5.dp)
                                    Spacer(modifier = Modifier.height(10.dp))

                                    val effectiveRate = asset.rateHistory
                                        .sortedBy { parseTransactionDate(it.startDate) ?: 0L }
                                        .lastOrNull()?.rate ?: asset.annualReturn
                                    val dailyInterest = ownedPosition.currentValue * (effectiveRate / 365.0)
                                    val accruedInterest = calculateAccruedInterest(asset, transactions, plans = plans)

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column {
                                            Text("Ganancia diaria estimada", color = TextSecondary, fontSize = 10.sp)
                                            Text(
                                                "+${formatCurrency(dailyInterest, currency)}/día",
                                                color = ColorProfit,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text("Interés devengado total", color = TextSecondary, fontSize = 10.sp)
                                            Text(
                                                "+${formatCurrency(accruedInterest, currency)}",
                                                color = ColorProfit,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                val assetPlans = plans.filter { it.assetId == asset.id }
                                if (assetPlans.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = DarkBorder, thickness = 0.5.dp)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Aportaciones automáticas activas", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    Spacer(modifier = Modifier.height(4.dp))
                                    assetPlans.forEach { plan ->
                                        val virtualCount = if (isFixedOrCash) expandVirtualPlanTransactions(plan, asset).size else 0
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    "${formatCurrency(plan.amount, currency)} · ${plan.frequency} (desde ${plan.startDate})",
                                                    color = TextPrimary,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                if (isFixedOrCash && virtualCount > 0) {
                                                    Text(
                                                        "$virtualCount aportaciones calculadas (${formatCurrency(virtualCount * plan.amount, currency)}) sin saturar el historial",
                                                        color = ColorProfit,
                                                        fontSize = 9.sp
                                                    )
                                                }
                                            }
                                            IconButton(onClick = { onDeletePlan(plan) }, modifier = Modifier.size(28.dp)) {
                                                Icon(Icons.Default.Delete, contentDescription = "Eliminar plan", tint = ColorLoss, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        asset.description,
                        color = TextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier
                            .background(DarkSurfaceVariant, RoundedCornerShape(12.dp))
                            .padding(12.dp)
                    )

                    // Rentabilidad y Riesgo del Activo
                    val assetStats = remember(asset) {
                        calculateAssetRiskStats(chartPoints, asset.annualReturn)
                    }
                    assetStats?.let { stats ->
                        Spacer(modifier = Modifier.height(14.dp))
                        Card(
                            colors = CardDefaults.cardColors(containerColor = DarkSurfaceVariant),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text("Rentabilidad y Riesgo Histórico", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text("Calculado sobre los últimos 5 años de histórico", color = TextSecondary, fontSize = 10.sp)
                                Spacer(modifier = Modifier.height(10.dp))
                                
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Card(
                                            modifier = Modifier.weight(1f),
                                            colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Rentab. Anualizada", color = TextSecondary, fontSize = 9.sp)
                                                Text(formatPercent(stats.cagr), color = if (stats.cagr >= 0.0) ColorProfit else ColorLoss, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        Card(
                                            modifier = Modifier.weight(1f),
                                            colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Volatilidad Anual", color = TextSecondary, fontSize = 9.sp)
                                                Text(formatPercent(stats.volatility), color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                    
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Card(
                                            modifier = Modifier.weight(1f),
                                            colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Máxima Caída", color = TextSecondary, fontSize = 9.sp)
                                                Text(formatPercent(stats.maxDrawdown), color = ColorLoss, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        Card(
                                            modifier = Modifier.weight(1f),
                                            colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Peor Mes Registrado", color = TextSecondary, fontSize = 9.sp)
                                                Text(formatPercent(stats.worstMonth), color = ColorLoss, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                    
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Card(
                                            modifier = Modifier.weight(1f),
                                            colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Ratio Rentab./Riesgo", color = TextSecondary, fontSize = 9.sp)
                                                Text(String.format(Locale.US, "%.2f", stats.ratio), color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        Card(
                                            modifier = Modifier.weight(1f),
                                            colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Meses en Positivo", color = TextSecondary, fontSize = 9.sp)
                                                Text(formatPercent(stats.posMonthsPercent), color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                    
                                    if (stats.bestYear != null || stats.worstYear != null) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            stats.bestYear?.let { (yr, ret) ->
                                                Card(
                                                    modifier = Modifier.weight(1f),
                                                    colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp)) {
                                                        Text("Mejor Año", color = TextSecondary, fontSize = 9.sp)
                                                        Text("$yr: ${formatPercent(ret)}", color = ColorProfit, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                            stats.worstYear?.let { (yr, ret) ->
                                                Card(
                                                    modifier = Modifier.weight(1f),
                                                    colors = CardDefaults.cardColors(containerColor = DarkBackground),
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Column(modifier = Modifier.padding(8.dp)) {
                                                        Text("Peor Año", color = TextSecondary, fontSize = 9.sp)
                                                        Text("$yr: ${formatPercent(ret)}", color = ColorLoss, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Operation Sub-navigation
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(DarkBackground, RoundedCornerShape(10.dp))
                            .padding(2.dp)
                    ) {
                        listOf(
                            "comprar" to "Compra",
                            "vender" to "Venta",
                            "plan" to "Plan DCA",
                            "simular" to "Simulador"
                        ).forEach { (actionId, label) ->
                            val isSelected = actionTab == actionId
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) DarkSurface else Color.Transparent)
                                    .clickable { actionTab = actionId }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (isSelected) TextPrimary else TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Form renderer
                    when (actionTab) {
                        "comprar" -> TransactionForm(
                            asset = asset,
                            currency = currency,
                            isBuy = true,
                            realTimePrices = realTimePrices,
                            onExecute = onBuy
                        )
                        "vender" -> TransactionForm(
                            asset = asset,
                            currency = currency,
                            isBuy = false,
                            ownedUnits = ownedPosition?.units ?: 0.0,
                            realTimePrices = realTimePrices,
                            onExecute = onSell
                        )
                        "plan" -> DcaPlanForm(
                            asset = asset,
                            currency = currency,
                            onExecute = onAddPlan
                        )
                        "simular" -> DcaSimulatorForm(
                            asset = asset,
                            currency = currency
                        )
                    }

                    // Transaction history section for this asset
                    val assetTransactions = remember(transactions, asset.id) {
                        transactions.filter { it.assetId == asset.id }
                    }

                    if (assetTransactions.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(24.dp))
                        Text(
                            text = "Historial de Transacciones",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            assetTransactions.forEach { tx ->
                                TransactionHistoryItem(
                                    tx = tx,
                                    currency = currency,
                                    onEdit = { txToEdit = tx },
                                    onDelete = { txToDelete = tx }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (txToEdit != null) {
        EditTransactionDialog(
            transaction = txToEdit!!,
            currency = currency,
            onDismiss = { txToEdit = null },
            onSave = { updated ->
                onUpdateTransaction(updated)
                txToEdit = null
            }
        )
    }

    if (txToDelete != null) {
        AlertDialog(
            onDismissRequest = { txToDelete = null },
            title = { Text("Eliminar Transacción", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("¿Estás seguro de que deseas eliminar esta transacción? Esta acción no se puede deshacer y recalculará todo tu portafolio.", color = TextSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteTransaction(txToDelete!!)
                        txToDelete = null
                    }
                ) {
                    Text("Eliminar", color = ColorLoss, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { txToDelete = null }) {
                    Text("Cancelar", color = TextSecondary)
                }
            },
            containerColor = DarkSurface
        )
    }

    if (showEditDialog) {
        EditCustomAssetDialog(
            asset = asset,
            onDismiss = { showEditDialog = false },
            onSave = { updated ->
                onUpdateAsset?.invoke(updated)
                showEditDialog = false
            }
        )
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text("Eliminar Activo", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text("¿Estás seguro de que deseas eliminar el activo '${asset.name}'? Se eliminarán todas sus transacciones y planes DCA asociados permanentemente.", color = TextSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteAsset?.invoke(asset)
                        showDeleteConfirmDialog = false
                    }
                ) {
                    Text("Eliminar", color = ColorLoss, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Cancelar", color = TextSecondary)
                }
            },
            containerColor = DarkSurface
        )
    }
}

@Composable
fun TransactionHistoryItem(
    tx: Transaction,
    currency: String,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val isBuy = tx.type == "buy"
    val typeColor = if (isBuy) ColorProfit else ColorLoss
    val typeLabel = if (isBuy) "Compra" else "Venta"
    
    Card(
        colors = CardDefaults.cardColors(containerColor = DarkBackground),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, DarkBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .background(typeColor.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = typeLabel,
                            color = typeColor,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = tx.date,
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${String.format(Locale.GERMANY, "%,.4f", tx.units)} uds @ ${formatCurrency(tx.price, currency)}",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                if (tx.broker.isNotEmpty()) {
                    Text(
                        text = tx.broker,
                        color = TextMuted,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = formatCurrency(tx.amount, currency),
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(end = 6.dp)
                )
                IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Editar",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Eliminar",
                        tint = ColorLoss.copy(alpha = 0.8f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTransactionDialog(
    transaction: Transaction,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (Transaction) -> Unit
) {
    val priceInActiveCurrency = if (currency == "EUR") FxRateStore.current.fromUsd(transaction.price, "EUR") else transaction.price

    var unitsStr by remember { mutableStateOf(String.format(Locale.US, "%.4f", transaction.units)) }
    var priceStr by remember { mutableStateOf(String.format(Locale.US, "%.2f", priceInActiveCurrency)) }
    var dateStr by remember { mutableStateOf(transaction.date) }
    var brokerStr by remember { mutableStateOf(transaction.broker) }
    var showDatePicker by remember { mutableStateOf(false) }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = System.currentTimeMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val selectedDate = datePickerState.selectedDateMillis
                    if (selectedDate != null) {
                        val sdf = java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US)
                        dateStr = sdf.format(java.util.Date(selectedDate))
                    }
                    showDatePicker = false
                }) {
                    Text("Aceptar", color = PrimaryBlue)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancelar", color = TextSecondary)
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface),
            modifier = Modifier.padding(16.dp).fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Editar Transacción",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
                Divider(color = DarkBorder)

                // Input: Price
                Text("Precio por unidad (${if (currency == "EUR") "€" else "$"})", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = priceStr,
                    onValueChange = { priceStr = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Input: Units
                Text("Cantidad (Unidades)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = unitsStr,
                    onValueChange = { unitsStr = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                // Input: Date
                Text("Fecha (DD-MM-AAAA)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = dateStr,
                        onValueChange = { },
                        readOnly = true,
                        trailingIcon = {
                            Icon(Icons.Default.DateRange, contentDescription = null, tint = PrimaryBlue)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = DarkBackground,
                            unfocusedContainerColor = DarkBackground,
                            focusedBorderColor = PrimaryBlue,
                            unfocusedBorderColor = DarkBorder,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(modifier = Modifier.matchParentSize().clickable { showDatePicker = true })
                }

                // Input: Broker
                Text("Broker / Custodio", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = brokerStr,
                    onValueChange = { brokerStr = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancelar", color = TextSecondary, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val units = unitsStr.toDoubleOrNull() ?: transaction.units
                            val priceActive = priceStr.toDoubleOrNull() ?: priceInActiveCurrency
                            val priceUSD = FxRateStore.current.toUsd(priceActive, currency)
                            val grossUSD = units * priceUSD
                            val amountUSD = if (transaction.type == "buy") {
                                grossUSD + transaction.fees + transaction.taxes
                            } else {
                                (grossUSD - transaction.fees - transaction.taxes).coerceAtLeast(0.0)
                            }
                            
                            val updated = transaction.copy(
                                units = units,
                                price = priceUSD,
                                amount = amountUSD,
                                date = dateStr,
                                broker = brokerStr
                            )
                            onSave(updated)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Guardar", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// ==========================================
// --- BUY / SELL TRANSACTION FORM ---
// ==========================================
private class TransactionFormState(initialPrice: Double) {
    var showDatePicker by mutableStateOf(false)
    var pricePerUnit by mutableStateOf(String.format(Locale.US, "%.2f", initialPrice))
    var units by mutableStateOf("")
    var date by mutableStateOf(
        java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US).format(java.util.Date())
    )
    var broker by mutableStateOf("Interactive Brokers")
    var customBroker by mutableStateOf("")
    var fees by mutableStateOf("0")
    var taxes by mutableStateOf("0")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionForm(
    asset: Asset,
    currency: String,
    isBuy: Boolean,
    ownedUnits: Double = 0.0,
    realTimePrices: Map<String, Double> = emptyMap(),
    onExecute: (amount: Double, units: Double, pricePerUnit: Double, dateStr: String, source: String, fees: Double, taxes: Double) -> Unit
) {
    val rawPrice = realTimePrices[asset.yahooSymbol] ?: asset.price
    val basePrice = assetPriceInUsd(asset, rawPrice, FxRateStore.current)
    val currentPriceInActiveCurrency = if (currency == "EUR") FxRateStore.current.fromUsd(basePrice, "EUR") else basePrice
    val brokers = listOf("Binance", "Kraken", "Interactive Brokers", "MyInvestor", "Trade Republic", "Coinbase", "Otro")
    val form = remember(asset.id, currency) { TransactionFormState(currentPriceInActiveCurrency) }

    if (form.showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = System.currentTimeMillis()
        )
        DatePickerDialog(
            onDismissRequest = { form.showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    val selectedDate = datePickerState.selectedDateMillis
                    if (selectedDate != null) {
                        val sdf = java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US)
                        form.date = sdf.format(java.util.Date(selectedDate))
                    }
                    form.showDatePicker = false
                }) {
                    Text("Aceptar", color = PrimaryBlue)
                }
            },
            dismissButton = {
                TextButton(onClick = { form.showDatePicker = false }) {
                    Text("Cancelar", color = TextSecondary)
                }
            }
        ) {
            DatePicker(
                state = datePickerState
            )
        }
    }

    val units = form.units.toDoubleOrNull() ?: 0.0
    val pricePerUnitInActiveCurrency = form.pricePerUnit.toDoubleOrNull() ?: 0.0
    val feesInActiveCurrency = form.fees.toDoubleOrNull() ?: 0.0
    val taxesInActiveCurrency = form.taxes.toDoubleOrNull() ?: 0.0
    val grossAmountInActiveCurrency = units * pricePerUnitInActiveCurrency
    val totalAmountInActiveCurrency = if (isBuy) grossAmountInActiveCurrency + feesInActiveCurrency + taxesInActiveCurrency
        else (grossAmountInActiveCurrency - feesInActiveCurrency - taxesInActiveCurrency).coerceAtLeast(0.0)

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Current quote informational display
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Cotización actual en vivo:", color = TextSecondary, fontSize = 11.sp)
            Text(
                text = formatCurrency(basePrice, currency),
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }

        // Input: Price Per Unit
        Text(
            text = "Precio por unidad (${if (currency == "EUR") "€" else "$"})",
            color = TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        OutlinedTextField(
            value = form.pricePerUnit,
            onValueChange = { form.pricePerUnit = it },
            placeholder = { Text("0.00") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = DarkBackground,
                unfocusedContainerColor = DarkBackground,
                focusedBorderColor = PrimaryBlue,
                unfocusedBorderColor = DarkBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )

        // Input: Units
        Text(
            text = "Cantidad (Unidades)",
            color = TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        OutlinedTextField(
            value = form.units,
            onValueChange = { form.units = it },
            placeholder = { Text("0.0000") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = DarkBackground,
                unfocusedContainerColor = DarkBackground,
                focusedBorderColor = PrimaryBlue,
                unfocusedBorderColor = DarkBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )

        // Input: Date
        Text(
            text = "Fecha de transacción (DD-MM-AAAA)",
            color = TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = form.date,
                onValueChange = { },
                readOnly = true,
                placeholder = { Text("DD-MM-AAAA") },
                singleLine = true,
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Default.DateRange,
                        contentDescription = "Seleccionar fecha",
                        tint = PrimaryBlue
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = DarkBackground,
                    unfocusedContainerColor = DarkBackground,
                    focusedBorderColor = PrimaryBlue,
                    unfocusedBorderColor = DarkBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable { form.showDatePicker = true }
            )
        }

        // Calculated Total Cost display
        if (totalAmountInActiveCurrency > 0.0) {
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurfaceVariant),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Total estimado:", color = TextSecondary, fontSize = 12.sp)
                    Text(
                        text = String.format(Locale.GERMANY, "%,.2f %s", totalAmountInActiveCurrency, if (currency == "EUR") "€" else "$"),
                        color = ColorProfit,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }

        // Broker / Exchange Input
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = form.fees,
                onValueChange = { form.fees = it },
                label = { Text("Comisiones") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = form.taxes,
                onValueChange = { form.taxes = it },
                label = { Text("Impuestos") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }

        // Broker / Exchange Input
        Text(
            text = "Broker o Exchange de compra",
            color = TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            brokers.forEach { b ->
                val isSelected = form.broker == b
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) PrimaryBlue.copy(alpha = 0.2f) else DarkBackground)
                        .border(1.dp, if (isSelected) PrimaryBlue else DarkBorder, RoundedCornerShape(8.dp))
                        .clickable {
                            form.broker = b
                            if (b != "Otro") form.customBroker = ""
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(b, color = if (isSelected) TextPrimary else TextSecondary, fontSize = 11.sp)
                }
            }
        }
        if (form.broker == "Otro") {
            OutlinedTextField(
                value = form.customBroker,
                onValueChange = { form.customBroker = it },
                placeholder = { Text("Escribe el nombre del custodio...") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = DarkBackground,
                    unfocusedContainerColor = DarkBackground,
                    focusedBorderColor = PrimaryBlue,
                    unfocusedBorderColor = DarkBorder,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        val isEnabled = units > 0.0 && pricePerUnitInActiveCurrency > 0.0 && (isBuy || units <= ownedUnits + 0.0001)
        val finalBrokerName = if (form.broker == "Otro") form.customBroker else form.broker

        Button(
            onClick = {
                // Convert price and total amount to base USD values
                val priceInBaseUSD = FxRateStore.current.toUsd(pricePerUnitInActiveCurrency, currency)
                val feesUsd = FxRateStore.current.toUsd(feesInActiveCurrency, currency)
                val taxesUsd = FxRateStore.current.toUsd(taxesInActiveCurrency, currency)
                val grossAmountUsd = units * priceInBaseUSD
                val totalAmountInBaseUSD = if (isBuy) grossAmountUsd + feesUsd + taxesUsd else (grossAmountUsd - feesUsd - taxesUsd).coerceAtLeast(0.0)

                onExecute(totalAmountInBaseUSD, units, priceInBaseUSD, form.date, finalBrokerName.ifEmpty { "Autogestionado" }, feesUsd, taxesUsd)
            },
            enabled = isEnabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isBuy) ColorProfit else ColorLoss,
                disabledContainerColor = DarkBorder
            ),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                text = if (isBuy) "Confirmar Compra" else "Confirmar Venta",
                fontWeight = FontWeight.Bold,
                color = if (isEnabled) Color.White else TextMuted
            )
        }

        if (!isBuy && units > ownedUnits) {
            Text(
                "No tienes suficientes unidades para realizar esta venta (disponibles: ${
                    String.format(Locale.GERMANY, "%,.4f", ownedUnits)
                })",
                color = ColorLoss,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            )
        }
    }
}

// ==========================================
// --- DCA PLAN CREATION FORM ---
// ==========================================
@Composable
fun DcaPlanForm(
    asset: Asset,
    currency: String,
    onExecute: (amount: Double, frequency: String, source: String, startDate: String) -> Unit
) {
    val isFixedOrCash = asset.category == "fija" || asset.type == "Efectivo"
    val todayStr = remember { java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US).format(java.util.Date()) }
    var amountStr by remember { mutableStateOf("") }
    var frequency by remember { mutableStateOf(if (isFixedOrCash) "Diario" else "Mensual") }
    var startDateStr by remember { mutableStateOf(todayStr) }
    var sourceStr by remember { mutableStateOf("Efectivo (Banco)") }
    val amount = amountStr.toDoubleOrNull() ?: 0.0
    val isValidDate = parseTransactionDate(startDateStr) != null

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("Importe por aportación", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = amountStr,
            onValueChange = { amountStr = it },
            placeholder = { Text("0.00") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            leadingIcon = {
                Text(
                    text = if (currency == "EUR") "€" else "$",
                    color = TextMuted,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(start = 10.dp)
                )
            },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = DarkBackground,
                unfocusedContainerColor = DarkBackground,
                focusedBorderColor = PrimaryBlue,
                unfocusedBorderColor = DarkBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))

        Text("Frecuencia de aportación", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Diario", "Semanal", "Quincenal", "Mensual").forEach { freq ->
                val isSelected = frequency == freq
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) PrimaryBlue.copy(alpha = 0.15f) else DarkBackground)
                        .border(1.dp, if (isSelected) PrimaryBlue else DarkBorder, RoundedCornerShape(8.dp))
                        .clickable { frequency = freq }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        freq,
                        color = if (isSelected) TextPrimary else TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        Text("Fecha de inicio (dd-MM-yyyy)", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = startDateStr,
            onValueChange = { startDateStr = it },
            placeholder = { Text(todayStr) },
            isError = !isValidDate,
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = DarkBackground,
                unfocusedContainerColor = DarkBackground,
                focusedBorderColor = PrimaryBlue,
                unfocusedBorderColor = DarkBorder,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))

        Text("Origen de fondos", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedCard(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = DarkBackground),
            border = BorderStroke(1.dp, DarkBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Info, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    if (isFixedOrCash) {
                        "Se calcula automáticamente desde la fecha de inicio junto con sus intereses diarios, sin saturar tu lista de transacciones."
                    } else {
                        "Las compras automáticas se realizarán desde tu cuenta de efectivo vinculada: $sourceStr."
                    },
                    color = TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(18.dp))

        Button(
            onClick = { onExecute(amount, frequency, sourceStr, startDateStr.trim()) },
            enabled = amount > 0.0 && isValidDate,
            colors = ButtonDefaults.buttonColors(
                containerColor = PrimaryIndigo,
                disabledContainerColor = DarkBorder
            ),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(
                if (isFixedOrCash) "Activar Ahorro Automático" else "Activar Plan DCA",
                fontWeight = FontWeight.Bold,
                color = if (amount > 0.0 && isValidDate) Color.White else TextMuted
            )
        }
    }
}

// ==========================================
// --- DCA SAVINGS SIMULATOR FORM ---
// ==========================================
@Composable
fun DcaSimulatorForm(
    asset: Asset,
    currency: String
) {
    var simInitial by remember { mutableStateOf(1000f) }
    var simMonthly by remember { mutableStateOf(300f) }
    var simYears by remember { mutableStateOf(10f) }

    val simResult = calculateSimulator(
        simInitial.toDouble(),
        simMonthly.toDouble(),
        simYears.toInt(),
        asset.annualReturn
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("PROYECCIÓN DCA CON INTERÉS COMPUESTO", color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(16.dp))

        // Initial Contribution Slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Inversión Inicial", color = TextSecondary, fontSize = 12.sp)
            Text(
                formatCurrency(simInitial.toDouble(), currency),
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Slider(
            value = simInitial,
            onValueChange = { simInitial = it },
            valueRange = 0f..50000f,
            steps = 50,
            colors = SliderDefaults.colors(
                thumbColor = PrimaryBlue,
                activeTrackColor = PrimaryBlue,
                inactiveTrackColor = DarkBorder
            )
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Monthly Contribution Slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Aportación Mensual (DCA)", color = TextSecondary, fontSize = 12.sp)
            Text(
                formatCurrency(simMonthly.toDouble(), currency),
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Slider(
            value = simMonthly,
            onValueChange = { simMonthly = it },
            valueRange = 0f..2000f,
            steps = 40,
            colors = SliderDefaults.colors(
                thumbColor = PrimaryBlue,
                activeTrackColor = PrimaryBlue,
                inactiveTrackColor = DarkBorder
            )
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Years Slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Plazo", color = TextSecondary, fontSize = 12.sp)
            Text("${simYears.toInt()} años", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = simYears,
            onValueChange = { simYears = it },
            valueRange = 1f..20f,
            steps = 19,
            colors = SliderDefaults.colors(
                thumbColor = PrimaryBlue,
                activeTrackColor = PrimaryBlue,
                inactiveTrackColor = DarkBorder
            )
        )
        Spacer(modifier = Modifier.height(16.dp))

        // Compounded results card
        Card(
            colors = CardDefaults.cardColors(containerColor = DarkBackground),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("TOTAL ACUMULADO (CON DCA)", color = TextSecondary, fontSize = 10.sp)
                        Text(
                            formatCurrency(simResult.dcaTotal, currency),
                            color = ColorProfit,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Capital aportado", color = TextSecondary, fontSize = 10.sp)
                        Text(
                            formatCurrency(simResult.totalInvested, currency),
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Divider(color = DarkBorder, thickness = 0.5.dp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Si inviertes todo de golpe el día 1", color = TextSecondary, fontSize = 11.sp)
                    Text(
                        formatCurrency(simResult.lumpSumTotal, currency),
                        color = TextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

// ==========================================
// --- SETTINGS / DATA DIALOG ---
// ==========================================
@Composable
fun DataManagementDialog(
    profile: String?,
    testAnswers: Map<Int, Int>,
    transactions: List<Transaction>,
    plans: List<DcaPlan>,
    currency: String,
    customAssets: List<Asset>,
    onDismiss: () -> Unit,
    onImport: (AppState) -> Unit,
    onClear: () -> Unit
) {
    var rawJson by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("export") } // export, import, reset
    val context = LocalContext.current
    val clipboard = remember(context) {
        context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    }

    val jsonStateString = remember(profile, testAnswers, transactions, plans, currency, customAssets) {
        val root = org.json.JSONObject()
        root.put("profile", profile ?: org.json.JSONObject.NULL)
        root.put("currency", currency)

        val ansObj = org.json.JSONObject()
        testAnswers.forEach { (k, v) -> ansObj.put(k.toString(), v) }
        root.put("testAnswers", ansObj)

        val txArr = org.json.JSONArray()
        transactions.forEach { tx ->
            val o = org.json.JSONObject()
            o.put("id", tx.id)
            o.put("assetId", tx.assetId)
            o.put("type", tx.type)
            o.put("amount", tx.amount)
            o.put("units", tx.units)
            o.put("price", tx.price)
            o.put("source", tx.source)
            o.put("broker", tx.broker)
            o.put("date", tx.date)
            o.put("fees", tx.fees)
            o.put("taxes", tx.taxes)
            txArr.put(o)
        }
        root.put("transactions", txArr)

        val pArr = org.json.JSONArray()
        plans.forEach { p ->
            val o = org.json.JSONObject()
            o.put("id", p.id)
            o.put("assetId", p.assetId)
            o.put("amount", p.amount)
            o.put("frequency", p.frequency)
            o.put("source", p.source)
            o.put("startDate", p.startDate)
            pArr.put(o)
        }
        root.put("plans", pArr)

        val customArr = org.json.JSONArray()
        customAssets.forEach { a ->
            val o = org.json.JSONObject()
            o.put("id", a.id)
            o.put("name", a.name)
            o.put("ticker", a.ticker)
            o.put("category", a.category)
            o.put("type", a.type)
            o.put("price", a.price)
            o.put("annualReturn", a.annualReturn)
            o.put("description", a.description)
            o.put("yahooSymbol", a.yahooSymbol)
            if (a.rateHistory.isNotEmpty()) {
                val rhArr = org.json.JSONArray()
                a.rateHistory.forEach { rc ->
                    rhArr.put(org.json.JSONObject().apply {
                        put("rate", rc.rate)
                        put("startDate", rc.startDate)
                    })
                }
                o.put("rateHistory", rhArr)
            }
            customArr.put(o)
        }
        root.put("customAssets", customArr)

        root.toString(2)
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.8f),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Mis Datos", style = Typography.titleMedium, color = TextPrimary)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = TextPrimary)
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))

                // Inner subtabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DarkBackground, RoundedCornerShape(10.dp))
                        .padding(2.dp)
                ) {
                    listOf("export" to "Exportar", "import" to "Importar", "reset" to "Limpiar").forEach { (mId, label) ->
                        val isSel = mode == mId
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSel) DarkSurface else Color.Transparent)
                                .clickable { mode = mId }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (isSel) TextPrimary else TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                // Content
                Column(modifier = Modifier.weight(1f)) {
                    when (mode) {
                        "export" -> {
                            Text("Copia este JSON para guardar tus transacciones y tu perfil:", color = TextSecondary, fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    val clip = android.content.ClipData.newPlainText("ZenVest Backup", jsonStateString)
                                    clipboard.setPrimaryClip(clip)
                                    Toast.makeText(context, "JSON copiado al portapapeles", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = PrimaryIndigo),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Copiar JSON al portapapeles", fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = jsonStateString,
                                onValueChange = {},
                                readOnly = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground,
                                    focusedBorderColor = DarkBorder,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedTextColor = TextSecondary,
                                    unfocusedTextColor = TextSecondary
                                ),
                                modifier = Modifier.fillMaxSize(),
                                textStyle = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            )
                        }
                        "import" -> {
                            Text("Pega el JSON exportado previamente para restaurar tu estado:", color = TextSecondary, fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    val pasted = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                    if (pasted.isNotBlank()) {
                                        rawJson = pasted
                                        Toast.makeText(context, "JSON pegado (${pasted.length} caracteres)", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "El portapapeles está vacío", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = DarkSurfaceVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Pegar desde portapapeles", color = TextPrimary, fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = rawJson,
                                onValueChange = { rawJson = it },
                                placeholder = { Text("Pega el código JSON aquí...") },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground,
                                    focusedBorderColor = PrimaryBlue,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                ),
                                modifier = Modifier.fillMaxSize(),
                                textStyle = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            )
                        }
                        "reset" -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null, tint = ColorLoss, modifier = Modifier.size(54.dp))
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    "¿Eliminar todos tus datos?",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    "Esta acción es irreversible. Se borrarán todas las compras, ventas, planes de inversión y respuestas del test de perfil.",
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp)
                                )
                                Button(
                                    onClick = onClear,
                                    colors = ButtonDefaults.buttonColors(containerColor = ColorLoss)
                                ) {
                                    Text("Eliminar de forma permanente", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                if (mode == "import") {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            try {
                                val cleanedJson = rawJson.trim().removePrefix("\uFEFF")
                                if (cleanedJson.isEmpty()) {
                                    Toast.makeText(context, "Pega primero el JSON de respaldo", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                val root = org.json.JSONObject(cleanedJson)
                                val prof = if (root.isNull("profile")) null else root.optString("profile", null)
                                val curr = root.optString("currency", "USD")

                                val answersMap = mutableMapOf<Int, Int>()
                                if (root.has("testAnswers")) {
                                    val ansObj = root.getJSONObject("testAnswers")
                                    val keys = ansObj.keys()
                                    while (keys.hasNext()) {
                                        val k = keys.next()
                                        answersMap[k.toInt()] = ansObj.getInt(k)
                                    }
                                }

                                val txList = mutableListOf<Transaction>()
                                if (root.has("transactions")) {
                                    val txArray = root.getJSONArray("transactions")
                                    for (i in 0 until txArray.length()) {
                                        val o = txArray.getJSONObject(i)
                                        txList.add(
                                            Transaction(
                                                id = o.getString("id"),
                                                assetId = o.getString("assetId"),
                                                type = o.getString("type"),
                                                amount = o.getDouble("amount"),
                                                units = o.getDouble("units"),
                                                price = o.getDouble("price"),
                                                source = o.getString("source"),
                                                broker = o.optString("broker", "Efectivo (Banco)"),
                                                date = o.getString("date"),
                                                fees = o.optDouble("fees", 0.0),
                                                taxes = o.optDouble("taxes", 0.0)
                                            )
                                        )
                                    }
                                }

                                val plansList = mutableListOf<DcaPlan>()
                                if (root.has("plans")) {
                                    val plansArray = root.getJSONArray("plans")
                                    for (i in 0 until plansArray.length()) {
                                        val o = plansArray.getJSONObject(i)
                                        plansList.add(
                                            DcaPlan(
                                                id = o.getString("id"),
                                                assetId = o.getString("assetId"),
                                                amount = o.getDouble("amount"),
                                                frequency = o.getString("frequency"),
                                                source = o.getString("source"),
                                                startDate = o.getString("startDate")
                                            )
                                        )
                                    }
                                }

                                val customList = mutableListOf<Asset>()
                                if (root.has("customAssets")) {
                                    val customArray = root.getJSONArray("customAssets")
                                    for (i in 0 until customArray.length()) {
                                        val o = customArray.getJSONObject(i)
                                        val price = o.getDouble("price")
                                        val annReturn = o.getDouble("annualReturn")
                                        val cat = o.getString("category")
                                        val rateHistory = mutableListOf<RateChange>()
                                        if (o.has("rateHistory")) {
                                            val rhArray = o.getJSONArray("rateHistory")
                                            for (j in 0 until rhArray.length()) {
                                                val rObj = rhArray.getJSONObject(j)
                                                rateHistory.add(RateChange(rObj.getDouble("rate"), rObj.getString("startDate")))
                                            }
                                        }
                                        val vol = when (cat) {
                                            "cripto" -> 0.15
                                            "global", "us" -> 0.06
                                            "metales" -> 0.05
                                            else -> 0.01
                                        }
                                        customList.add(
                                            Asset(
                                                id = o.getString("id"),
                                                name = o.getString("name"),
                                                ticker = o.getString("ticker"),
                                                category = cat,
                                                type = o.getString("type"),
                                                price = price,
                                                annualReturn = annReturn,
                                                description = o.getString("description"),
                                                history = generateHistory(price, annReturn, vol),
                                                yahooSymbol = o.optString("yahooSymbol", o.getString("ticker")),
                                                rateHistory = rateHistory
                                            )
                                        )
                                    }
                                }

                                onImport(AppState(prof, answersMap, txList, plansList, curr, customList))
                                Toast.makeText(context, "Importación exitosa (${txList.size} transacciones)", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                e.printStackTrace()
                                Toast.makeText(context, "Error al importar JSON: ${e.message ?: "formato inválido"}", Toast.LENGTH_LONG).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Confirmar Importación", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun EditCustomAssetDialog(
    asset: Asset,
    onDismiss: () -> Unit,
    onSave: (Asset) -> Unit
) {
    var name by remember { mutableStateOf(asset.name) }
    var ticker by remember { mutableStateOf(asset.ticker) }
    var yahooSymbol by remember { mutableStateOf(asset.yahooSymbol) }
    var type by remember { mutableStateOf(asset.type) }
    var category by remember { mutableStateOf(asset.category) }
    var priceStr by remember { mutableStateOf(asset.price.toString()) }
    var annualReturnStr by remember { mutableStateOf((asset.annualReturn * 100.0).toString()) }
    var description by remember { mutableStateOf(asset.description) }

    val todayStr: String = remember { SimpleDateFormat("dd-MM-yyyy", Locale.US).format(java.util.Date()) }
    var applyFromDate by remember { mutableStateOf<String>(todayStr) }
    var applyRetroactively by remember { mutableStateOf(false) }

    var rateHistoryList by remember {
        mutableStateOf<List<RateChange>>(
            if (asset.rateHistory.isNotEmpty()) asset.rateHistory
            else if (asset.annualReturn > 0.0 && (asset.category == "fija" || asset.type == "Efectivo")) {
                listOf(RateChange(asset.annualReturn, "01-01-2024"))
            } else {
                emptyList()
            }
        )
    }

    var newTierRateStr by remember { mutableStateOf<String>("") }
    var newTierDateStr by remember { mutableStateOf<String>(todayStr) }
    var showAddTierSection by remember { mutableStateOf(false) }

    val categoriesMap = listOf(
        Pair("global", "Global"),
        Pair("us", "EE.UU."),
        Pair("fija", "Fija"),
        Pair("metales", "Metales"),
        Pair("cripto", "Cripto")
    )
    val typesList = listOf("Acciones", "ETFs", "Cripto", "Derivados", "Efectivo")

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Editar Activo", style = Typography.titleMedium, color = TextPrimary)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = TextPrimary)
                    }
                }

                Text("Nombre del activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Símbolo / Ticker", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = ticker,
                    onValueChange = { ticker = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Símbolo de Yahoo Finance (Opcional)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = yahooSymbol,
                    onValueChange = { yahooSymbol = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Precio ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = priceStr,
                            onValueChange = { priceStr = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = DarkBackground,
                                unfocusedContainerColor = DarkBackground,
                                focusedBorderColor = PrimaryBlue,
                                unfocusedBorderColor = DarkBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Rentabilidad Anual (%)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = annualReturnStr,
                            onValueChange = { annualReturnStr = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = DarkBackground,
                                unfocusedContainerColor = DarkBackground,
                                focusedBorderColor = PrimaryBlue,
                                unfocusedBorderColor = DarkBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                val isFixedOrCash = category == "fija" || type == "Efectivo"
                val rateVal = (annualReturnStr.toDoubleOrNull() ?: 0.0) / 100.0
                val initialRate = asset.annualReturn
                val hasRateChanged = abs(rateVal - initialRate) > 0.00001

                // Selector de aplicación de nueva tasa para renta fija / efectivo
                if (isFixedOrCash && hasRateChanged) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkBackground),
                        border = BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.5f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Cambio de tasa detectado:",
                                color = PrimaryBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Elige cómo aplicar el nuevo ${(rateVal * 100.0)}%:",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (!applyRetroactively) PrimaryBlue.copy(alpha = 0.2f) else DarkSurface)
                                        .border(1.dp, if (!applyRetroactively) PrimaryBlue else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable { applyRetroactively = false }
                                        .padding(vertical = 8.dp, horizontal = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Desde fecha indicada",
                                        color = if (!applyRetroactively) TextPrimary else TextSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (applyRetroactively) PrimaryBlue.copy(alpha = 0.2f) else DarkSurface)
                                        .border(1.dp, if (applyRetroactively) PrimaryBlue else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable { applyRetroactively = true }
                                        .padding(vertical = 8.dp, horizontal = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Todo el historial (Retroactivo)",
                                        color = if (applyRetroactively) TextPrimary else TextSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }

                            if (!applyRetroactively) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "Vigente desde (dd-MM-yyyy):",
                                        color = TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    OutlinedTextField(
                                        value = applyFromDate,
                                        onValueChange = { applyFromDate = it },
                                        singleLine = true,
                                        placeholder = { Text("dd-MM-yyyy", color = TextMuted) },
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedContainerColor = DarkSurface,
                                            unfocusedContainerColor = DarkSurface,
                                            focusedBorderColor = PrimaryBlue,
                                            unfocusedBorderColor = DarkBorder,
                                            focusedTextColor = TextPrimary,
                                            unfocusedTextColor = TextPrimary
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(
                                        "Los días anteriores a esta fecha se calcularán con la tasa previa (${(initialRate * 100.0)}%).",
                                        color = TextMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }

                // Sección para ver y gestionar tramos de tasas históricas
                if (isFixedOrCash) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkBackground),
                        border = BorderStroke(1.dp, DarkBorder)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Historial de Tasas por Periodo",
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                TextButton(onClick = { showAddTierSection = !showAddTierSection }) {
                                    Text(
                                        if (showAddTierSection) "Cerrar" else "+ Añadir tramo",
                                        color = PrimaryBlue,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (rateHistoryList.isEmpty()) {
                                Text(
                                    "Tasa única actual: ${(asset.annualReturn * 100.0)}%",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            } else {
                                val sortedDisplay = rateHistoryList.sortedBy { parseTransactionDate(it.startDate) ?: 0L }
                                sortedDisplay.forEachIndexed { idx, rc ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(DarkSurface)
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(
                                                "${String.format(Locale.US, "%.2f", rc.rate * 100.0)}% anual",
                                                color = ColorProfit,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                "Desde: ${rc.startDate}",
                                                color = TextMuted,
                                                fontSize = 10.sp
                                            )
                                        }
                                        if (rateHistoryList.size > 1) {
                                            IconButton(
                                                onClick = {
                                                    rateHistoryList = rateHistoryList.filterIndexed { i, _ -> i != idx }
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Delete,
                                                    contentDescription = "Eliminar tramo",
                                                    tint = ColorLoss,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (showAddTierSection) {
                                HorizontalDivider(color = DarkBorder, thickness = 0.5.dp)
                                Text(
                                    "Añadir nuevo tramo de tasa:",
                                    color = TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = newTierRateStr,
                                        onValueChange = { newTierRateStr = it },
                                        placeholder = { Text("Tasa %", color = TextMuted, fontSize = 11.sp) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedContainerColor = DarkSurface,
                                            unfocusedContainerColor = DarkSurface,
                                            focusedBorderColor = PrimaryBlue,
                                            unfocusedBorderColor = DarkBorder,
                                            focusedTextColor = TextPrimary,
                                            unfocusedTextColor = TextPrimary
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = newTierDateStr,
                                        onValueChange = { newTierDateStr = it },
                                        placeholder = { Text("dd-MM-yyyy", color = TextMuted, fontSize = 11.sp) },
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedContainerColor = DarkSurface,
                                            unfocusedContainerColor = DarkSurface,
                                            focusedBorderColor = PrimaryBlue,
                                            unfocusedBorderColor = DarkBorder,
                                            focusedTextColor = TextPrimary,
                                            unfocusedTextColor = TextPrimary
                                        ),
                                        modifier = Modifier.weight(1.2f)
                                    )
                                }
                                Button(
                                    onClick = {
                                        val newRateVal = (newTierRateStr.toDoubleOrNull() ?: 0.0) / 100.0
                                        if (newRateVal > 0.0 && parseTransactionDate(newTierDateStr) != null) {
                                            val currentList = rateHistoryList.toMutableList()
                                            if (currentList.isEmpty() && asset.annualReturn > 0.0) {
                                                currentList.add(RateChange(asset.annualReturn, "01-01-2024"))
                                            }
                                            currentList.removeAll { it.startDate == newTierDateStr }
                                            currentList.add(RateChange(newRateVal, newTierDateStr))
                                            rateHistoryList = currentList.sortedBy { parseTransactionDate(it.startDate) ?: 0L }
                                            annualReturnStr = String.format(Locale.US, "%.2f", rateHistoryList.last().rate * 100.0)
                                            newTierRateStr = ""
                                            showAddTierSection = false
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text("Guardar Tramo", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                Text("Categoría", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categoriesMap.forEach { (catId, label) ->
                        val isSelected = category == catId
                        val color = getCategoryColor(catId)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) color.copy(alpha = 0.2f) else DarkBackground)
                                .border(1.dp, if (isSelected) color else DarkBorder, RoundedCornerShape(8.dp))
                                .clickable { category = catId }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(label, color = if (isSelected) TextPrimary else TextSecondary, fontSize = 11.sp)
                        }
                    }
                }

                Text("Tipo de activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    typesList.forEach { t ->
                        val isSelected = type == t
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) PrimaryBlue.copy(alpha = 0.2f) else DarkBackground)
                                .border(1.dp, if (isSelected) PrimaryBlue else DarkBorder, RoundedCornerShape(8.dp))
                                .clickable { type = t }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(t, color = if (isSelected) TextPrimary else TextSecondary, fontSize = 11.sp)
                        }
                    }
                }

                Text("Descripción", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                val priceVal = priceStr.toDoubleOrNull() ?: 0.0
                val isValid = name.isNotEmpty() && ticker.isNotEmpty() && priceVal > 0.0

                Button(
                    onClick = {
                        val finalRateVal = (annualReturnStr.toDoubleOrNull() ?: 0.0) / 100.0
                        var finalRateHistory = rateHistoryList.toMutableList()

                        if (isFixedOrCash) {
                            if (hasRateChanged) {
                                if (applyRetroactively) {
                                    finalRateHistory = mutableListOf(RateChange(finalRateVal, "01-01-2000"))
                                } else {
                                    val validDate = if (parseTransactionDate(applyFromDate) != null) applyFromDate else todayStr
                                    if (finalRateHistory.isEmpty() && initialRate > 0.0) {
                                        finalRateHistory.add(RateChange(initialRate, "01-01-2020"))
                                    }
                                    finalRateHistory.removeAll { it.startDate == validDate }
                                    finalRateHistory.add(RateChange(finalRateVal, validDate))
                                }
                            }
                        }

                        val sortedRates = finalRateHistory.sortedBy { parseTransactionDate(it.startDate) ?: 0L }
                        val effectiveAnnualReturn = if (sortedRates.isNotEmpty()) sortedRates.last().rate else finalRateVal

                        val vol = when (category) {
                            "cripto" -> 0.15
                            "global", "us" -> 0.06
                            "metales" -> 0.05
                            else -> 0.01
                        }
                        val updated = asset.copy(
                            name = name,
                            ticker = ticker.uppercase(),
                            category = category,
                            type = type,
                            price = priceVal,
                            annualReturn = effectiveAnnualReturn,
                            description = description.ifEmpty { "Activo personalizado creado por el usuario." },
                            history = generateHistory(priceVal, effectiveAnnualReturn, vol),
                            yahooSymbol = yahooSymbol.ifEmpty { ticker }.uppercase(),
                            rateHistory = sortedRates
                        )
                        onSave(updated)
                    },
                    enabled = isValid,
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue, disabledContainerColor = DarkBorder),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Guardar Cambios", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ==========================================
// --- ADD CUSTOM ASSET DIALOG ---
// ==========================================
@Composable
fun AddCustomAssetDialog(
    onDismiss: () -> Unit,
    onSave: (Asset) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var ticker by remember { mutableStateOf("") }
    var yahooSymbol by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("Acciones") }
    var category by remember { mutableStateOf("global") }
    var priceStr by remember { mutableStateOf("") }
    var annualReturnStr by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }

    val categoriesMap = listOf(
        Pair("global", "Global"),
        Pair("us", "EE.UU."),
        Pair("fija", "Fija"),
        Pair("metales", "Metales"),
        Pair("cripto", "Cripto")
    )
    val typesList = listOf("Acciones", "ETFs", "Cripto", "Derivados", "Efectivo")

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Añadir Activo", style = Typography.titleMedium, color = TextPrimary)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = TextPrimary)
                    }
                }

                Text("Nombre del activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("Ej. Amazon Inc.") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Símbolo / Ticker", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = ticker,
                    onValueChange = { ticker = it },
                    placeholder = { Text("Ej. AMZN") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Símbolo de Yahoo Finance (Opcional)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = yahooSymbol,
                    onValueChange = { yahooSymbol = it },
                    placeholder = { Text("Ej. AAPL, BTC-USD (Vacío usa Ticker)") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Precio ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = priceStr,
                            onValueChange = { priceStr = it },
                            placeholder = { Text("150.00") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = DarkBackground,
                                unfocusedContainerColor = DarkBackground,
                                focusedBorderColor = PrimaryBlue,
                                unfocusedBorderColor = DarkBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Rentabilidad Anual (%)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = annualReturnStr,
                            onValueChange = { annualReturnStr = it },
                            placeholder = { Text("8.5") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = DarkBackground,
                                unfocusedContainerColor = DarkBackground,
                                focusedBorderColor = PrimaryBlue,
                                unfocusedBorderColor = DarkBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Text("Categoría", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categoriesMap.forEach { (catId, label) ->
                        val isSelected = category == catId
                        val color = getCategoryColor(catId)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) color.copy(alpha = 0.2f) else DarkBackground)
                                .border(1.dp, if (isSelected) color else DarkBorder, RoundedCornerShape(8.dp))
                                .clickable { category = catId }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(label, color = if (isSelected) TextPrimary else TextSecondary, fontSize = 11.sp)
                        }
                    }
                }

                Text("Tipo de activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    typesList.forEach { t ->
                        val isSelected = type == t
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) PrimaryBlue.copy(alpha = 0.2f) else DarkBackground)
                                .border(1.dp, if (isSelected) PrimaryBlue else DarkBorder, RoundedCornerShape(8.dp))
                                .clickable { type = t }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(t, color = if (isSelected) TextPrimary else TextSecondary, fontSize = 11.sp)
                        }
                    }
                }

                Text("Descripción", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    placeholder = { Text("Breve descripción del activo...") },
                    maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                val priceVal = priceStr.toDoubleOrNull() ?: 0.0
                val isValid = name.isNotEmpty() && ticker.isNotEmpty() && priceVal > 0.0

                Button(
                    onClick = {
                        val rate = (annualReturnStr.toDoubleOrNull() ?: 0.0) / 100.0
                        val todayStr = SimpleDateFormat("dd-MM-yyyy", Locale.US).format(java.util.Date())
                        val initialRates = if (rate > 0.0 && (category == "fija" || type == "Efectivo")) {
                            listOf(RateChange(rate, todayStr))
                        } else emptyList()

                        val vol = when (category) {
                            "cripto" -> 0.15
                            "global", "us" -> 0.06
                            "metales" -> 0.05
                            else -> 0.01
                        }
                        val asset = Asset(
                            id = "custom_" + System.currentTimeMillis().toString(),
                            name = name,
                            ticker = ticker.uppercase(),
                            category = category,
                            type = type,
                            price = priceVal,
                            annualReturn = rate,
                            description = description.ifEmpty { "Activo personalizado creado por el usuario." },
                            history = generateHistory(priceVal, rate, vol),
                            yahooSymbol = yahooSymbol.ifEmpty { ticker }.uppercase(),
                            rateHistory = initialRates
                        )
                        onSave(asset)
                    },
                    enabled = isValid,
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue, disabledContainerColor = DarkBorder),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Guardar Activo", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ==========================================
// --- DETAILED POSITIONS & FILTERS SCREEN ---
// ==========================================
@Composable
fun PositionsScreen(
    state: PortfolioState,
    currency: String,
    transactions: List<Transaction>,
    onAddClick: () -> Unit,
    onAssetClick: (Asset) -> Unit
) {
    var activeSubTab by remember { mutableStateOf("Activas") }
    var selectedCategoryFilter by remember { mutableStateOf("Todos") }
    var sortBy by remember { mutableStateOf("valor") } // valor, pl, nombre
    var showSortingDialog by remember { mutableStateOf(false) }

    val filteredPositions = remember(state.positions, selectedCategoryFilter, sortBy) {
        state.positions.filter { pos ->
            selectedCategoryFilter == "Todos" || pos.asset.category == selectedCategoryFilter
        }.sortedWith { a, b ->
            when (sortBy) {
                "pl" -> b.pl.compareTo(a.pl)
                "nombre" -> a.asset.name.compareTo(b.asset.name)
                else -> b.currentValue.compareTo(a.currentValue)
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Mis Posiciones",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Sort Button
                    if (activeSubTab == "Activas") {
                        IconButton(
                            onClick = { showSortingDialog = true },
                            modifier = Modifier
                                .size(32.dp)
                                .background(DarkSurface, CircleShape)
                        ) {
                            Icon(
                                Icons.Default.Sort,
                                contentDescription = "Ordenar",
                                tint = TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    
                    // Add Button
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(PrimaryBlue.copy(alpha = 0.15f))
                            .clickable { onAddClick() }
                            .border(1.dp, PrimaryBlue, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = null,
                            tint = PrimaryBlue,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            "Añadir",
                            color = PrimaryBlue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            // Sub-tabs (Activas vs Ventas Realizadas)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DarkSurface, RoundedCornerShape(12.dp))
                    .padding(4.dp)
            ) {
                listOf("Activas", "Ventas Realizadas").forEach { tab ->
                    val isSelected = activeSubTab == tab
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) DarkSurfaceVariant else Color.Transparent)
                            .clickable { activeSubTab = tab }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab,
                            color = if (isSelected) TextPrimary else TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (activeSubTab == "Activas") {
                // Grid of categories (3 columns, 2 rows)
                val categories = listOf("Todos") + ASSET_CATEGORIES.map { it.id }
                val shortLabels = mapOf(
                    "Todos" to "Todos",
                    "global" to "RV Global",
                    "us" to "RV EE.UU.",
                    "fija" to "Renta Fija",
                    "metales" to "Metales",
                    "cripto" to "Cripto"
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Filtrar por categoría:",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    for (row in 0 until 2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (col in 0 until 3) {
                                val idx = row * 3 + col
                                if (idx < categories.size) {
                                    val catId = categories[idx]
                                    val label = shortLabels[catId] ?: catId
                                    val isSelected = selectedCategoryFilter == catId
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) PrimaryBlue else DarkSurface)
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) PrimaryBlue else DarkBorder,
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .clickable { selectedCategoryFilter = catId }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (isSelected) TextPrimary else TextSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            } else {
                // Realized P/L Summary Card
                val plPositive = state.totalRealizedPL >= 0.0
                val plColor = if (plPositive) ColorProfit else ColorLoss
                val sign = if (plPositive) "+" else ""

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "GANANCIA / PÉRDIDA REALIZADA TOTAL",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "$sign${formatCurrency(state.totalRealizedPL, currency)}",
                            color = plColor,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }
        }

        if (activeSubTab == "Activas") {
            // Positions List
            if (filteredPositions.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkSurface),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = TextMuted,
                                modifier = Modifier.size(54.dp)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                "Sin activos que mostrar",
                                color = TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            } else {
                items(filteredPositions) { pos ->
                    PositionRowItem(pos = pos, currency = currency, transactions = transactions, onClick = { onAssetClick(pos.asset) })
                }
            }
        } else {
            // Realized Sales List
            val sales = state.realizedSales
            if (sales.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkSurface),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = TextMuted,
                                modifier = Modifier.size(54.dp)
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                "Sin ventas registradas",
                                color = TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            } else {
                items(sales) { sale ->
                    RealizedSaleRowItem(sale = sale, currency = currency)
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(30.dp))
        }
    }

    // Sort order selection Dialog
    if (showSortingDialog && activeSubTab == "Activas") {
        Dialog(onDismissRequest = { showSortingDialog = false }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Ordenar por:", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    HorizontalDivider(color = DarkBorder)
                    
                    listOf(
                        "valor" to "Mayor Valor",
                        "pl" to "Mayor Rendimiento (Ganancias)",
                        "nombre" to "Nombre del Activo (A-Z)"
                    ).forEach { (sortId, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    sortBy = sortId
                                    showSortingDialog = false
                                }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(label, color = if (sortBy == sortId) PrimaryBlue else TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (sortBy == sortId) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// --- REALIZED SALE ROW ITEM ---
// ==========================================
@Composable
fun RealizedSaleRowItem(
    sale: RealizedSale,
    currency: String
) {
    val plPositive = sale.realizedPL >= 0.0
    val plColor = if (plPositive) ColorProfit else ColorLoss
    val sign = if (plPositive) "+" else ""
    val categoryColor = getCategoryColor(sale.asset.category)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Badge with ticker
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(categoryColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = sale.asset.ticker,
                    color = categoryColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(modifier = Modifier.width(12.dp))

            // Details
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = sale.asset.name,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${String.format(Locale.GERMANY, "%,.4f", sale.units)} uds @ ${formatCurrency(sale.sellPrice, currency)}",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }

            // Realized Profit/Loss
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "$sign${formatCurrency(sale.realizedPL, currency)}",
                    color = plColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = sale.date,
                    color = TextSecondary,
                    fontSize = 10.sp
                )
            }
        }
    }
}

// ==========================================
// --- DONUT ALLOCATION CHART ---
// ==========================================
@Composable
fun DonutAllocationChart(
    state: PortfolioState,
    currency: String
) {
    if (state.totalCurrentValue <= 0.0) return

    val categories = ASSET_CATEGORIES.map { cat ->
        val pct = state.categoriesPercent[cat.id] ?: 0.0
        val value = state.rawCategories[cat.id] ?: 0.0
        Triple(cat.name, pct, getCategoryColor(cat.id))
    }.filter { it.second > 0.0 }

    if (categories.isEmpty()) return

    Card(
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "DISTRIBUCIÓN DEL PORTAFOLIO",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                modifier = Modifier.align(Alignment.Start)
            )
            Spacer(modifier = Modifier.height(20.dp))

            // Donut chart drawing
            Box(
                modifier = Modifier.size(160.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    var startAngle = -90f
                    val strokeWidth = 20.dp.toPx()
                    
                    categories.forEach { (_, pct, color) ->
                        val sweepAngle = (pct / 100.0 * 360.0).toFloat()
                        drawArc(
                            color = color,
                            startAngle = startAngle,
                            sweepAngle = sweepAngle,
                            useCenter = false,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                        )
                        startAngle += sweepAngle
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Total", color = TextSecondary, fontSize = 11.sp)
                    Text(
                        text = formatCurrency(state.totalCurrentValue, currency),
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Legend
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        rowItems.forEach { (name, pct, color) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .background(color, CircleShape)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = name,
                                        color = TextPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = String.format(Locale.GERMANY, "%,.1f%%", pct),
                                        color = TextSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                        if (rowItems.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// --- EMA OPPORTUNITY SCANNER ---
// ==========================================
@Composable
fun EmaOpportunityScanner(
    currency: String,
    customAssets: List<Asset>,
    onAssetClick: (Asset) -> Unit
) {
    val context = LocalContext.current
    var isScanning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var currentScanSymbol by remember { mutableStateOf("") }
    var opportunities by remember { mutableStateOf<List<Opportunity>>(emptyList()) }
    var failedSymbols by remember { mutableStateOf<List<String>>(emptyList()) }
    val coroutineScope = rememberCoroutineScope()
    var selectedTimeframeFilter by remember { mutableStateOf("Todos") }
    var selectedScannerType by remember { mutableStateOf("confluence") }
    var showInfoDialog by remember { mutableStateOf(false) }

    val filteredOpportunities = remember(opportunities, selectedTimeframeFilter, selectedScannerType) {
        val base = opportunities.filter { it.type == selectedScannerType }
        val timeframeFiltered = if (selectedTimeframeFilter == "Todos") {
            base
        } else {
            base.filter { it.timeframe.equals(selectedTimeframeFilter, ignoreCase = true) }
        }
        timeframeFiltered.sortedBy { it.daysAgo }
    }

    // Dynamically compile the list of all assets to scan (ASSETS_DB + customAssets with valid symbols)
    val assetsToScan = remember(customAssets) {
        val dbSymbols = ASSETS_DB.map { it.yahooSymbol }
        val customSymbols = customAssets.map { it.yahooSymbol }
        (dbSymbols + customSymbols)
            .filter { it.isNotBlank() && it != "CASH" && it != "DEP" }
            .distinct()
    }

    val headerTitle = when (selectedScannerType) {
        "confluence" -> "ESCÁNER CONFLUENCIA 360°"
        "rsi" -> "ESCÁNER RSI DESCUENTO (< 30)"
        "goldencross" -> "ESCÁNER CRUCE DORADO 50/200"
        "ema" -> "ESCÁNER CRUCE EMA 200"
        else -> "ESCÁNER G-CHANNEL (G-STRAT)"
    }

    val scannerTabs = listOf(
        "confluence" to "⭐ Confluencia 360°",
        "rsi" to "🎯 RSI Descuento",
        "goldencross" to "🏆 Cruce Dorado 50/200",
        "ema" to "Cruce EMA 200",
        "gchannel" to "G-Channel"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Compact Header with Selector and Info Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = headerTitle,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
            IconButton(
                onClick = { showInfoDialog = true },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "Información del indicador",
                    tint = PrimaryBlue,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Selector Tabs (Horizontal Scrollable)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            scannerTabs.forEach { (typeId, label) ->
                val isSelected = selectedScannerType == typeId
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) PrimaryBlue else DarkSurface)
                        .border(1.dp, if (isSelected) PrimaryBlue else DarkBorder, RoundedCornerShape(10.dp))
                        .clickable { selectedScannerType = typeId }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) TextPrimary else TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        // Action Scan Button
        Button(
            onClick = {
                if (!isScanning) {
                    val scannerType = selectedScannerType
                    isScanning = true
                    progress = 0f
                    opportunities = emptyList()
                    failedSymbols = emptyList()
                    
                    coroutineScope.launch {
                        val scanTasks = assetsToScan.flatMap { symbol ->
                            listOf("4h", "1d", "1s").map { tf -> symbol to tf }
                        }
                        val total = scanTasks.size
                        val detected = java.util.Collections.synchronizedList(mutableListOf<Opportunity>())
                        val failed = java.util.Collections.synchronizedList(mutableListOf<String>())
                        var completedCount = 0
                        val semaphore = Semaphore(15) // Limit concurrent requests to be polite to Yahoo Finance
                        
                        val deferreds = scanTasks.map { (symbol, tf) ->
                            async(Dispatchers.IO) {
                                semaphore.withPermit {
                                    val (opp, failSym) = fetchHistoricalPricesAndSignals(symbol, tf, scannerType, ASSETS_DB + customAssets)
                                    if (opp != null) {
                                        detected.add(opp)
                                    }
                                    if (failSym != null) {
                                        failed.add("$symbol ($tf)")
                                    }
                                    withContext(Dispatchers.Main) {
                                        completedCount++
                                        progress = completedCount.toFloat() / total.toFloat()
                                        currentScanSymbol = "$symbol ($tf)"
                                    }
                                }
                            }
                        }
                        deferreds.awaitAll()
                        
                        opportunities = detected.toList().sortedBy { it.daysAgo }
                        failedSymbols = failed.toList()
                        isScanning = false
                        Toast.makeText(context, "Escaneo de $total consultas completado", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            enabled = !isScanning
        ) {
            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isScanning) "Escaneando..." else "🔍 Escanear Mercado en Vivo",
                fontWeight = FontWeight.Bold
            )
        }

        // Progress bar when scanning
        if (isScanning) {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Escaneando activo: $currentScanSymbol",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    LinearProgressIndicator(
                        progress = { progress },
                        color = PrimaryBlue,
                        trackColor = DarkBorder,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
                    )
                    Text(
                        text = "${(progress * 100).toInt()}% completado",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Results Section
        if (!isScanning) {
            if (opportunities.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when (selectedScannerType) {
                            "confluence" -> "No se han detectado señales de Confluencia 360°. Haz clic en Escanear para analizar el mercado en vivo."
                            "rsi" -> "No se han detectado activos en zona de sobreventa o rebote de RSI. Haz clic en Escanear para buscar oportunidades."
                            "goldencross" -> "No se han detectado Cruces Dorados recientes de 50/200 EMA. Haz clic en Escanear para analizar."
                            "ema" -> "No se han detectado cruces recientes de la EMA 200 en los últimos 5 días. Haz clic en Escanear para analizar los datos en vivo."
                            else -> "No se han detectado señales recientes de G-Channel (LONG/SHORT) en los últimos 5 días. Haz clic en Escanear para analizar los datos en vivo."
                        },
                        color = TextSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(28.dp)
                    )
                }
            } else {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Timeframe filter chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Todos", "4h", "1d", "1s").forEach { tf ->
                            val isSelected = selectedTimeframeFilter == tf
                            val label = when (tf) {
                                "4h" -> "4 Horas"
                                "1d" -> "Diario"
                                "1s" -> "Semanal"
                                else -> "Todos"
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) PrimaryBlue else DarkSurface)
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) PrimaryBlue else DarkBorder,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .clickable { selectedTimeframeFilter = tf }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    color = if (isSelected) TextPrimary else TextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (filteredOpportunities.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No se detectaron oportunidades en la temporalidad seleccionada ($selectedTimeframeFilter).",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Text(
                                    text = "Oportunidades Detectadas (${filteredOpportunities.size}):",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                            items(filteredOpportunities) { opp ->
                                val isUp = opp.direction == "up" || opp.direction == "buy"
                                val signalColor = if (isUp) ColorProfit else ColorLoss
                                val signalText = when (opp.type) {
                                    "confluence" -> if (isUp) "Compra Fuerte (Score ${opp.score}/100) ⭐" else "Debilidad (Score ${opp.score}/100) ⚠️"
                                    "rsi" -> if (isUp) "RSI Sobrevendido / Rebote 🎯" else "RSI Sobrecompra / Techo ⚠️"
                                    "goldencross" -> if (isUp) "Golden Cross (EMA 50 > 200) 🏆" else "Death Cross (EMA 50 < 200) 💀"
                                    "gchannel" -> if (isUp) "G-Channel LONG (Compra) 🟢" else "G-Channel SHORT (Venta) 🔴"
                                    else -> if (isUp) "Cruce Alcista (Compra) 📈" else "Cruce Bajista (Venta) 📉"
                                }
                                val detailText = when (opp.type) {
                                    "confluence" -> "RSI: ${String.format(Locale.US, "%.1f", opp.rsiValue)} | Precio: ${formatCurrency(opp.currentPrice, currency)}"
                                    "rsi" -> "Nivel RSI: ${String.format(Locale.US, "%.1f", opp.rsiValue)} | Precio: ${formatCurrency(opp.currentPrice, currency)}"
                                    "goldencross" -> "EMA 50: ${formatCurrency(opp.ema50, currency)} vs EMA 200: ${formatCurrency(opp.ema200, currency)}"
                                    "gchannel" -> "Precio: ${formatCurrency(opp.currentPrice, currency)} vs Canal: ${formatCurrency(opp.gchannelAvg, currency)}"
                                    else -> "Precio: ${formatCurrency(opp.currentPrice, currency)} vs EMA 200: ${formatCurrency(opp.ema200, currency)}"
                                }
                                val timeText = when (opp.timeframe) {
                                    "1d" -> if (opp.daysAgo == 0) "Hoy" else "Hace ${opp.daysAgo} días"
                                    "1s" -> if (opp.daysAgo == 0) "Esta semana" else "Hace ${opp.daysAgo} semanas"
                                    "4h" -> if (opp.daysAgo == 0) "Últimas 4h" else "Hace ${opp.daysAgo * 4} horas"
                                    else -> if (opp.daysAgo == 0) "Hoy" else "Hace ${opp.daysAgo} períodos"
                                }
                                val tfLabel = when (opp.timeframe) {
                                    "4h" -> "4 Horas"
                                    "1d" -> "Diario"
                                    "1s" -> "Semanal"
                                    else -> opp.timeframe
                                }

                                Card(
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val categoryColor = getCategoryColor(opp.asset.category)
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(categoryColor.copy(alpha = 0.15f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = opp.asset.ticker,
                                                color = categoryColor,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                        
                                        Spacer(modifier = Modifier.width(12.dp))
                                        
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = opp.asset.name,
                                                color = TextPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = signalText,
                                                    color = signalColor,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .background(PrimaryBlue.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = tfLabel,
                                                        color = PrimaryBlue,
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = detailText,
                                                color = TextSecondary,
                                                fontSize = 10.sp
                                            )
                                        }

                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                text = timeText,
                                                color = TextSecondary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Button(
                                                onClick = { onAssetClick(opp.asset) },
                                                colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                shape = RoundedCornerShape(8.dp),
                                                modifier = Modifier.height(26.dp)
                                            ) {
                                                Text("Operar", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Informational dialog
    if (showInfoDialog) {
        Dialog(onDismissRequest = { showInfoDialog = false }) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                modifier = Modifier.padding(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Estrategias del Escáner ZenVest",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    HorizontalDivider(color = DarkBorder)
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "⭐ Confluencia 360°:",
                            color = PrimaryBlue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "Analiza simultáneamente la tendencia macro (EMA 200), la estructura institucional (EMA 50 vs 200) y la zona de descuento (RSI). Asigna un puntaje de 0 a 100. Puntuaciones >= 70 representan alta probabilidad alcista.",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )

                        Text(
                            text = "🎯 RSI Descuento (< 30):",
                            color = PrimaryBlue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "Detecta cuando un activo cae a sobreventa extrema (RSI < 30) y comienza su giro al alza. Ideal para compras periódicas y 'Buy the Dip' en precios castigados.",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )

                        Text(
                            text = "🏆 Cruce Dorado 50/200:",
                            color = PrimaryBlue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "La señal institucional clásica: EMA 50 cruzando al alza sobre la EMA 200 confirma el inicio de un gran mercado alcista a largo plazo.",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )

                        Text(
                            text = "📈 Cruce EMA 200:",
                            color = PrimaryBlue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "Alerta del momento en que el precio rompe por encima de su media de 200 periodos, marcando cambio de tendencia.",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )

                        Text(
                            text = "🟢 G-Channel (G-Strat):",
                            color = PrimaryBlue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        Text(
                            text = "Canales recursivos dinámicos que detectan transiciones limpias de volatilidad hacia LONG o SHORT.",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = { showInfoDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                        modifier = Modifier.align(Alignment.End),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Entendido", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

// ==========================================
// --- NEW PREMIUM FEATURES ---
// ==========================================

data class SimulatedPortfolio(
    val weights: DoubleArray,
    val expectedReturn: Double,
    val volatility: Double,
    val sharpeRatio: Double
)

@Composable
fun FireMilestonesCard(
    portfolioValue: Double,
    currency: String,
    initialMonthlyExpenses: Double = 1200.0,
    onMonthlyExpensesChange: (Double) -> Unit = {}
) {
    var monthlyExpensesStr by remember(initialMonthlyExpenses) { mutableStateOf(initialMonthlyExpenses.toString()) }
    var isEditing by remember { mutableStateOf(false) }
    val monthlyExpenses = monthlyExpensesStr.toDoubleOrNull() ?: 1200.0
    val annualExpenses = monthlyExpenses * 12.0
    
    // FIRE target is 25x annual expenses (4% safe withdrawal rule)
    val fireTarget = annualExpenses * 25.0
    val firePercent = if (fireTarget > 0.0) (portfolioValue / fireTarget) * 100.0 else 0.0
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        border = BorderStroke(1.dp, Brush.linearGradient(listOf(PrimaryBlue.copy(alpha = 0.5f), PrimaryIndigo.copy(alpha = 0.5f))))
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "METAS DE LIBERTAD FINANCIERA (FIRE)",
                        color = TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "Progreso hacia tu jubilación anticipada",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
                
                IconButton(
                    onClick = { isEditing = !isEditing },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (isEditing) Icons.Default.Check else Icons.Default.Edit,
                        contentDescription = "Configurar gastos",
                        tint = PrimaryBlue,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            
            if (isEditing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Gastos mensuales estimados:", color = TextPrimary, fontSize = 12.sp)
                    androidx.compose.foundation.text.BasicTextField(
                        value = monthlyExpensesStr,
                        onValueChange = { newVal ->
                            monthlyExpensesStr = newVal
                            newVal.toDoubleOrNull()?.takeIf { it >= 0.0 }?.let(onMonthlyExpensesChange)
                        },
                        textStyle = TextStyle(color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        modifier = Modifier
                            .width(80.dp)
                            .background(DarkSurfaceVariant, RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Text(currency, color = TextSecondary, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            
            val hitos = listOf(
                "Fondo de Emergencia (3 meses)" to monthlyExpenses * 3.0,
                "Seguridad Básica (1 año)" to annualExpenses,
                "Media Libertad (10 años)" to annualExpenses * 10.0,
                "Independencia Financiera FIRE (25 años)" to fireTarget
            )
            
            var currentMilestoneName = "Acumulando"
            var nextMilestoneName = hitos[0].first
            var nextMilestoneTarget = hitos[0].second
            
            for (i in hitos.indices) {
                if (portfolioValue >= hitos[i].second) {
                    currentMilestoneName = hitos[i].first
                    if (i < hitos.size - 1) {
                        nextMilestoneName = hitos[i+1].first
                        nextMilestoneTarget = hitos[i+1].second
                    } else {
                        nextMilestoneName = "¡Meta FIRE Alcanzada!"
                        nextMilestoneTarget = fireTarget
                    }
                }
            }
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text("Nivel Actual", color = TextSecondary, fontSize = 11.sp)
                    Text(currentMilestoneName, color = PrimaryBlue, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Objetivo FIRE", color = TextSecondary, fontSize = 11.sp)
                    Text(formatCurrency(fireTarget, currency), color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            
            Spacer(modifier = Modifier.height(10.dp))
            
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(DarkSurfaceVariant)
            ) {
                val progressFraction = (portfolioValue / fireTarget).coerceIn(0.0, 1.0).toFloat()
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progressFraction)
                        .background(Brush.horizontalGradient(listOf(PrimaryBlue, PrimaryIndigo)))
                )
            }
            
            Spacer(modifier = Modifier.height(6.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${String.format(Locale.GERMANY, "%,.1f", firePercent)}% completado",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                if (portfolioValue < fireTarget) {
                    val remaining = nextMilestoneTarget - portfolioValue
                    Text(
                        text = "Faltan ${formatCurrency(remaining, currency)} para $nextMilestoneName",
                        color = ColorWarning,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text(
                        text = "¡Eres financieramente libre! 🚀",
                        color = ColorProfit,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun DividendCalendarCard(
    positions: List<Position>,
    currency: String
) {
    var selectedMonthIdx by remember { mutableStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.MONTH)) }
    val months = listOf(
        "Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio",
        "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"
    )
    
    val monthlyDividends = DoubleArray(12)
    positions.forEach { pos ->
        val cat = pos.asset.category
        val value = pos.currentValue
        if (value > 0.0) {
            when (cat) {
                "cripto" -> {
                    val annualReward = value * 0.015
                    for (m in 0..11) {
                        monthlyDividends[m] += annualReward / 12.0
                    }
                }
                "us" -> {
                    val annualDiv = value * 0.02
                    monthlyDividends[0] += annualDiv / 4.0
                    monthlyDividends[3] += annualDiv / 4.0
                    monthlyDividends[6] += annualDiv / 4.0
                    monthlyDividends[9] += annualDiv / 4.0
                }
                "global" -> {
                    val annualDiv = value * 0.02
                    monthlyDividends[2] += annualDiv / 4.0
                    monthlyDividends[5] += annualDiv / 4.0
                    monthlyDividends[8] += annualDiv / 4.0
                    monthlyDividends[11] += annualDiv / 4.0
                }
                "fija" -> {
                    val annualInt = value * 0.04
                    for (m in 0..11) {
                        monthlyDividends[m] += annualInt / 12.0
                    }
                }
                else -> {
                    if (pos.asset.type == "Efectivo") {
                        val annualInt = value * 0.025
                        for (m in 0..11) {
                            monthlyDividends[m] += annualInt / 12.0
                        }
                    }
                }
            }
        }
    }
    
    val totalAnnualCashFlow = monthlyDividends.sum()
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "CALENDARIO DE INGRESOS PASIVOS",
                        color = TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "Proyección de dividendos e intereses",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
                Text(
                    text = "+${formatCurrency(totalAnnualCashFlow, currency)}/año",
                    color = ColorProfit,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black
                )
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            val maxFlow = monthlyDividends.maxOrNull() ?: 1.0
            val maxFlowToUse = if (maxFlow > 0.0) maxFlow else 1.0
            
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                monthlyDividends.forEachIndexed { mIdx, flow ->
                    val heightFraction = (flow / maxFlowToUse).toFloat().coerceIn(0.01f, 1.0f)
                    val isSelected = mIdx == selectedMonthIdx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 2.dp)
                            .fillMaxHeight(heightFraction)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(if (isSelected) PrimaryBlue else PrimaryBlue.copy(alpha = 0.4f))
                            .clickable { selectedMonthIdx = mIdx }
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(6.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                months.forEachIndexed { mIdx, name ->
                    Text(
                        text = name.take(3),
                        color = if (mIdx == selectedMonthIdx) TextPrimary else TextMuted,
                        fontSize = 9.sp,
                        fontWeight = if (mIdx == selectedMonthIdx) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = DarkBorder)
            Spacer(modifier = Modifier.height(12.dp))
            
            val monthFlow = monthlyDividends[selectedMonthIdx]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Estimado en ${months[selectedMonthIdx]}:",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = formatCurrency(monthFlow, currency),
                    color = ColorProfit,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun FearGreedIndexCard(
    index: Int,
    onIndexChange: (Int) -> Unit
) {
    val label = when {
        index < 25 -> "Miedo Extremo 😨"
        index < 45 -> "Miedo 😟"
        index < 55 -> "Neutral 😐"
        index < 75 -> "Codicia 😏"
        else -> "Codicia Extrema 🤑"
    }
    
    val color = when {
        index < 25 -> Color(0xFFEF4444)
        index < 45 -> Color(0xFFF97316)
        index < 55 -> Color(0xFFFBBF24)
        index < 75 -> Color(0xFF10B981)
        else -> Color(0xFF047857)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                "ÍNDICE DE MIEDO Y CODICIA (FEAR & GREED)",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                "Sentimiento del mercado global para ajustar tus compras",
                color = TextMuted,
                fontSize = 11.sp
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Sentimiento Actual", color = TextSecondary, fontSize = 11.sp)
                    Text(label, color = color, fontSize = 18.sp, fontWeight = FontWeight.Black)
                }
                
                Box(
                    modifier = Modifier
                        .background(color.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = index.toString(),
                        color = color,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(14.dp))
            
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                // Background gradient track
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFFEF4444),
                                    Color(0xFFF97316),
                                    Color(0xFFFBBF24),
                                    Color(0xFF10B981),
                                    Color(0xFF047857)
                                )
                            )
                        )
                )
                // Indicator needle/circle
                Box(
                    modifier = Modifier
                        .fillMaxWidth((index.toFloat() / 100f).coerceIn(0.0f, 1.0f))
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .border(3.dp, color, CircleShape)
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(8.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Miedo Extremo", color = TextMuted, fontSize = 9.sp)
                Text("Neutral", color = TextMuted, fontSize = 9.sp)
                Text("Codicia Extrema", color = TextMuted, fontSize = 9.sp)
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = DarkBorder, thickness = 0.5.dp)
            Spacer(modifier = Modifier.height(12.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Ayer", color = TextMuted, fontSize = 10.sp)
                    Text("40 (Miedo)", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Semana pasada", color = TextMuted, fontSize = 10.sp)
                    Text("35 (Miedo)", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Mes pasado", color = TextMuted, fontSize = 10.sp)
                    Text("52 (Neutral)", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun SmartDcaAssistantCard(
    plans: List<DcaPlan>,
    index: Int,
    currency: String,
    state: PortfolioState
) {
    val multiplier = when {
        index < 25 -> 1.5
        index < 45 -> 1.25
        index < 55 -> 1.0
        index < 75 -> 0.75
        else -> 0.5
    }

    val strategyText = when {
        index < 25 -> "Oportunidad histórica: Compras agresivas recomendadas (+50% sobre la base)."
        index < 45 -> "Mercado con descuento: Compras incrementales recomendadas (+25% sobre la base)."
        index < 55 -> "Mercado equilibrado: Aportación estándar sin cambios (1.0x)."
        index < 75 -> "Mercado alcista / Codicia: Reducción preventiva de compras (-25%). Reserva efectivo."
        else -> "Sobrecalentamiento / Codicia Extrema: Reducción agresiva (-50%). Mejor acumular efectivo."
    }

    val badgeColor = when {
        multiplier > 1.0 -> ColorProfit
        multiplier < 1.0 -> ColorWarning
        else -> TextSecondary
    }

    val heldPositions = remember(state.positions) {
        state.positions.filter { it.units > 0.0001 }
    }
    var worstPosition by remember(heldPositions) {
        mutableStateOf<Position?>(null)
    }
    var worstPnlPct = 0.0
    LaunchedEffect(heldPositions) {
        var tempWorst: Position? = null
        var tempMinPct = 0.0
        heldPositions.forEach { pos ->
            val pnlPct = pos.plPercent
            if (pnlPct < tempMinPct) {
                tempMinPct = pnlPct
                tempWorst = pos
            }
        }
        worstPosition = tempWorst
        worstPnlPct = tempMinPct
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "ASISTENTE SMART DCA ⚡",
                        color = badgeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "Optimización dinámica y sugerencias de compra",
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }

                Box(
                    modifier = Modifier
                        .background(badgeColor.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "${multiplier}x",
                        color = badgeColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = strategyText,
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )

            // Worst performing asset discount recommendation
            if (worstPosition != null && worstPnlPct < 0.0) {
                val asset = worstPosition!!.asset
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DarkBackground, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Activo en descuento: ${asset.name} (${asset.ticker})",
                                color = TextPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${String.format(Locale.GERMANY, "%,.1f", worstPnlPct)}%",
                                color = ColorLoss,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "💡 Sugerencia: Promediar este activo ahora bajará tu breakeven de $${String.format(Locale.GERMANY, "%,.2f", worstPosition!!.avgPrice)} hacia el precio actual de $${String.format(Locale.GERMANY, "%,.2f", asset.price)}.",
                            color = TextSecondary,
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (plans.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DarkBackground, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "No tienes planes DCA activos actualmente. Crea planes en la sección Explorar.",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    plans.forEach { plan ->
                        val pos = state.positions.find { it.asset.id == plan.assetId }
                        val name = pos?.asset?.name ?: plan.assetId
                        val ticker = pos?.asset?.ticker ?: plan.assetId
                        val smartAmount = plan.amount * multiplier

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(DarkBackground, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(name, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = ticker,
                                        color = TextSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .background(DarkSurfaceVariant, RoundedCornerShape(4.dp))
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Frecuencia: ${plan.frequency}", color = TextMuted, fontSize = 10.sp)
                                }
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = formatCurrency(plan.amount, currency),
                                        color = TextSecondary,
                                        fontSize = 11.sp,
                                        style = TextStyle(textDecoration = TextDecoration.LineThrough)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = formatCurrency(smartAmount, currency),
                                        color = badgeColor,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text("Aportación Inteligente", color = TextMuted, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MarkowitzOptimizerSection(
    state: PortfolioState,
    currency: String,
    currentIdealDist: Map<String, Double>,
    marketHistories: Map<String, List<PricePoint>> = emptyMap(),
    onApplyOptimalAllocation: (Map<String, Double>) -> Unit
) {
    var optimizationResult by remember { mutableStateOf<Pair<SimulatedPortfolio, SimulatedPortfolio>?>(null) }
    var allPortfolios by remember { mutableStateOf<List<SimulatedPortfolio>>(emptyList()) }
    var selectedOption by remember { mutableStateOf("none") }
    
    val activeCategories = remember { ASSET_CATEGORIES.map { it.id } }
    
    val assumptions = remember(state.positions, marketHistories) {
        estimateMarketAssumptions(activeCategories, state.positions.map { it.asset }, marketHistories)
    }
    val expectedReturns = assumptions.expectedReturns
    val volatilities = assumptions.volatilities
    val correlations = assumptions.correlations
    val rfRate = 0.025
    
    LaunchedEffect(state, assumptions) {
        val random = java.util.Random(1337)
        val numPortfolios = 800
        val simulated = mutableListOf<SimulatedPortfolio>()
        
        var maxSharpePort: SimulatedPortfolio? = null
        var minVarPort: SimulatedPortfolio? = null
        
        for (p in 0 until numPortfolios) {
            val rawWeights = DoubleArray(activeCategories.size) { random.nextDouble() }
            val sum = rawWeights.sum()
            val weights = rawWeights.map { it / sum }.toDoubleArray()
            
            var portReturn = 0.0
            for (i in activeCategories.indices) {
                portReturn += weights[i] * (expectedReturns[activeCategories[i]] ?: 0.05)
            }
            
            var portVar = 0.0
            for (i in activeCategories.indices) {
                for (j in activeCategories.indices) {
                    val volI = volatilities[activeCategories[i]] ?: 0.1
                    val volJ = volatilities[activeCategories[j]] ?: 0.1
                    val corr = correlations[i][j]
                    portVar += weights[i] * weights[j] * volI * volJ * corr
                }
            }
            val portVol = kotlin.math.sqrt(portVar)
            val sharpe = (portReturn - rfRate) / if (portVol > 0.0) portVol else 1.0
            
            val port = SimulatedPortfolio(weights, portReturn, portVol, sharpe)
            simulated.add(port)
            
            if (maxSharpePort == null || sharpe > maxSharpePort.sharpeRatio) {
                maxSharpePort = port
            }
            if (minVarPort == null || portVol < minVarPort.volatility) {
                minVarPort = port
            }
        }
        
        allPortfolios = simulated
        if (maxSharpePort != null && minVarPort != null) {
            optimizationResult = Pair(maxSharpePort, minVarPort)
        }
    }
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                "OPTIMIZACIÓN MATEMÁTICA DE CARTERA (FRONTERA EFICIENTE)",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                "Generada con 800 simulaciones de Monte Carlo y Sharpe Ratio",
                color = TextMuted,
                fontSize = 11.sp
            )
            if (assumptions.usesFallbacks) {
                Text("Algunas categorías usan supuestos por falta de historial suficiente.", color = ColorWarning, fontSize = 10.sp)
            } else {
                Text("Supuestos estimados desde las series disponibles de tu cartera.", color = TextMuted, fontSize = 10.sp)
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .background(DarkBackground, RoundedCornerShape(12.dp))
                    .padding(8.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    
                    val minVol = 0.02
                    val maxVol = 0.35
                    val minRet = 0.02
                    val maxRet = 0.16
                    
                    fun scaleX(vol: Double): Float = ((vol - minVol) / (maxVol - minVol) * w).toFloat().coerceIn(0f, w)
                    fun scaleY(ret: Double): Float = (h - (ret - minRet) / (maxRet - minRet) * h).toFloat().coerceIn(0f, h)
                    
                    for (i in 1..3) {
                        val gx = i * (w / 4f)
                        val gy = i * (h / 4f)
                        drawLine(Color(0xFF222933), Offset(gx, 0f), Offset(gx, h), 1.dp.toPx())
                        drawLine(Color(0xFF222933), Offset(0f, gy), Offset(w, gy), 1.dp.toPx())
                    }
                    
                    allPortfolios.forEach { port ->
                        drawCircle(
                            color = PrimaryBlue.copy(alpha = 0.18f),
                            radius = 2.dp.toPx(),
                            center = Offset(scaleX(port.volatility), scaleY(port.expectedReturn))
                        )
                    }
                    
                    optimizationResult?.first?.let { maxS ->
                        drawCircle(
                            color = ColorProfit,
                            radius = 6.dp.toPx(),
                            center = Offset(scaleX(maxS.volatility), scaleY(maxS.expectedReturn))
                        )
                    }
                    optimizationResult?.second?.let { minV ->
                        drawCircle(
                            color = PrimaryIndigo,
                            radius = 6.dp.toPx(),
                            center = Offset(scaleX(minV.volatility), scaleY(minV.expectedReturn))
                        )
                    }
                    
                    var currentRet = 0.0
                    var currentVar = 0.0
                    val currentWeights = activeCategories.map { catId ->
                        (state.categoriesPercent[catId] ?: 0.0) / 100.0
                    }
                    for (i in activeCategories.indices) {
                        currentRet += currentWeights[i] * (expectedReturns[activeCategories[i]] ?: 0.0)
                        for (j in activeCategories.indices) {
                            val volI = volatilities[activeCategories[i]] ?: 0.1
                            val volJ = volatilities[activeCategories[j]] ?: 0.1
                            val corr = correlations[i][j]
                            currentVar += currentWeights[i] * currentWeights[j] * volI * volJ * corr
                        }
                    }
                    val currentVol = kotlin.math.sqrt(currentVar)
                    drawCircle(
                        color = ColorWarning,
                        radius = 7.dp.toPx(),
                        center = Offset(scaleX(currentVol), scaleY(currentRet))
                    )
                }
            }
            
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(6.dp).background(ColorWarning, CircleShape))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Cartera Actual", color = TextSecondary, fontSize = 9.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(6.dp).background(ColorProfit, CircleShape))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Máx. Eficiencia (Sharpe)", color = TextSecondary, fontSize = 9.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(6.dp).background(PrimaryIndigo, CircleShape))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Mín. Riesgo (Varianza)", color = TextSecondary, fontSize = 9.sp)
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            optimizationResult?.let { (maxSharpe, minVar) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                width = 1.dp,
                                color = if (selectedOption == "max_sharpe") ColorProfit else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { selectedOption = "max_sharpe" },
                        colors = CardDefaults.cardColors(containerColor = DarkBackground),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Máx Sharpe (Eficiente)", color = ColorProfit, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("Retorno: ${String.format("%.1f%%", maxSharpe.expectedReturn * 100.0)}", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Riesgo: ${String.format("%.1f%%", maxSharpe.volatility * 100.0)}", color = TextSecondary, fontSize = 11.sp)
                        }
                    }
                    
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                width = 1.dp,
                                color = if (selectedOption == "min_var") PrimaryIndigo else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { selectedOption = "min_var" },
                        colors = CardDefaults.cardColors(containerColor = DarkBackground),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Mínimo Riesgo", color = PrimaryIndigo, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("Retorno: ${String.format("%.1f%%", minVar.expectedReturn * 100.0)}", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Riesgo: ${String.format("%.1f%%", minVar.volatility * 100.0)}", color = TextSecondary, fontSize = 11.sp)
                        }
                    }
                }
                
                if (selectedOption != "none") {
                    Spacer(modifier = Modifier.height(14.dp))
                    val selectedPort = if (selectedOption == "max_sharpe") maxSharpe else minVar
                    
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(DarkBackground, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Distribución propuesta:", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        activeCategories.forEachIndexed { index, catId ->
                            val weight = selectedPort.weights[index] * 100.0
                            val categoryName = ASSET_CATEGORIES.find { it.id == catId }?.name ?: catId
                            val categoryColor = getCategoryColor(catId)
                            
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(modifier = Modifier.size(6.dp).background(categoryColor, CircleShape))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(categoryName, color = TextSecondary, fontSize = 11.sp)
                                }
                                Text("${weight.roundToInt()}%", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val proposedMap = activeCategories.mapIndexed { idx, catId ->
                                    catId to Math.round(selectedPort.weights[idx] * 100.0).toDouble()
                                }.toMap()
                                onApplyOptimalAllocation(proposedMap)
                                selectedOption = "none"
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Aplicar como Cartera Objetivo", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SmartRebalancerSection(
    state: PortfolioState,
    currency: String,
    idealDist: Map<String, Double>
) {
    var depositStr by remember { mutableStateOf("") }
    var isBuyOnly by remember { mutableStateOf(true) }
    var rebalanceResults by remember { mutableStateOf<Map<String, Double>?>(null) }
    
    val totalCurrentValue = state.totalCurrentValue
    val activeCategories = remember { ASSET_CATEGORIES.map { it.id } }
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Text(
                "ASISTENTE DE REBALANCEO INTELIGENTE",
                color = TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                "Calcula tus compras óptimas con tus aportaciones",
                color = TextMuted,
                fontSize = 11.sp
            )
            
            Spacer(modifier = Modifier.height(14.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = depositStr,
                    onValueChange = { depositStr = it },
                    placeholder = { Text("Monto a aportar (ej. 1000)", fontSize = 12.sp, color = TextMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = TextStyle(fontSize = 13.sp, color = TextPrimary),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = PrimaryBlue,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.weight(1f).height(48.dp)
                )
                
                Button(
                    onClick = {
                        val deposit = depositStr.toDoubleOrNull() ?: 0.0
                        if (deposit > 0.0) {
                            if (isBuyOnly) {
                                val currentValues = activeCategories.associateWith { catId ->
                                    state.rawCategories[catId] ?: 0.0
                                }.toMutableMap()
                                
                                val targetPercents = activeCategories.associateWith { catId ->
                                    (idealDist[catId] ?: 0.0) / 100.0
                                }
                                
                                val allocation = activeCategories.associateWith { 0.0 }.toMutableMap()
                                var remainingDeposit = deposit
                                val step = deposit / 100.0
                                
                                while (remainingDeposit > 0.001) {
                                    val currentTotal = currentValues.values.sum()
                                    val mostUnderweight = activeCategories.minByOrNull { catId ->
                                        val actualWeight = if (currentTotal > 0.0) currentValues[catId]!! / currentTotal else 0.0
                                        val targetWeight = targetPercents[catId] ?: 0.0
                                        actualWeight - targetWeight
                                    }
                                    
                                    if (mostUnderweight != null) {
                                        currentValues[mostUnderweight] = currentValues[mostUnderweight]!! + step
                                        allocation[mostUnderweight] = allocation[mostUnderweight]!! + step
                                    }
                                    remainingDeposit -= step
                                }
                                rebalanceResults = allocation
                            } else {
                                val totalFuture = totalCurrentValue + deposit
                                val allocation = activeCategories.associateWith { catId ->
                                    val targetP = (idealDist[catId] ?: 0.0) / 100.0
                                    val targetValue = totalFuture * targetP
                                    val currentValue = state.rawCategories[catId] ?: 0.0
                                    targetValue - currentValue
                                }
                                rebalanceResults = allocation
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Calcular", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            
            Spacer(modifier = Modifier.height(10.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = isBuyOnly,
                    onCheckedChange = { isBuyOnly = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = PrimaryBlue,
                        checkmarkColor = Color.White
                    ),
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "Rebalanceo solo con compras (sin impacto fiscal / sin vender)",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }
            
            rebalanceResults?.let { results ->
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = DarkBorder)
                Spacer(modifier = Modifier.height(12.dp))
                
                Text("Órdenes sugeridas:", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    results.forEach { (catId, amount) ->
                        if (kotlin.math.abs(amount) > 1.0) {
                            val catName = ASSET_CATEGORIES.find { it.id == catId }?.name ?: catId
                            val isBuy = amount > 0.0
                            val badgeColor = if (isBuy) ColorProfit else ColorLoss
                            
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(DarkBackground, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .background(badgeColor.copy(alpha = 0.15f), RoundedCornerShape(4.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = if (isBuy) "COMPRA" else "VENTA",
                                            color = badgeColor,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(catName, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                
                                Text(
                                    text = formatCurrency(kotlin.math.abs(amount), currency),
                                    color = badgeColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CrisisSimulatorTab(
    state: PortfolioState,
    currency: String
) {
    var selectedCrisisIdx by remember { mutableStateOf(0) }
    val crises = listOf(
        Triple("Crash COVID-19 (2020)", "Caída del 35% y recuperación ultrarrápida impulsada por estímulos.", 24),
        Triple("Gran Recesión (2008)", "Caída prolongada de hasta el 50% con lenta recuperación de 3-4 años.", 24),
        Triple("Burbuja Dot-com (2000)", "Desplome severo del sector tecnológico con alta volatilidad.", 24),
        Triple("Crisis de Inflación (1970s)", "Estanflación, mercados planos en renta variable, pero subidas récord en metales/oro.", 24)
    )
    
    val selectedCrisis = crises[selectedCrisisIdx]
    
    val simulatedHistory = remember(state, selectedCrisisIdx) {
        val points = mutableListOf<PricePoint>()
        val random = java.util.Random((1337 + selectedCrisisIdx).toLong())
        
        val totalValue = state.totalCurrentValue
        val weights = ASSET_CATEGORIES.map { cat ->
            val catValue = state.rawCategories[cat.id] ?: 0.0
            if (totalValue > 0.0) catValue / totalValue else 0.2
        }
        
        var currentSimVal = totalValue
        if (currentSimVal <= 0.0) currentSimVal = 10000.0
        
        val months = 24
        var maxDrawdown = 0.0
        var peak = currentSimVal
        
        for (m in 0 until months) {
            val dateLabel = "Mes ${m + 1}"
            
            val returns = DoubleArray(ASSET_CATEGORIES.size)
            for (i in ASSET_CATEGORIES.indices) {
                val catId = ASSET_CATEGORIES[i].id
                val randNoise = (random.nextDouble() - 0.5) * 0.05
                returns[i] = when (selectedCrisisIdx) {
                    0 -> {
                        if (m < 3) {
                            when (catId) {
                                "cripto" -> -0.15 + randNoise
                                "global", "us" -> -0.10 + randNoise
                                "metales" -> +0.02 + randNoise
                                else -> +0.002
                            }
                        } else {
                            when (catId) {
                                "cripto" -> +0.12 + randNoise
                                "global", "us" -> +0.04 + randNoise
                                "metales" -> +0.005 + randNoise
                                else -> +0.002
                            }
                        }
                    }
                    1 -> {
                        if (m < 12) {
                            when (catId) {
                                "cripto" -> -0.12 + randNoise
                                "global", "us" -> -0.05 + randNoise
                                "metales" -> +0.01 + randNoise
                                else -> +0.003
                            }
                        } else {
                            when (catId) {
                                "cripto" -> +0.05 + randNoise
                                "global", "us" -> +0.015 + randNoise
                                "metales" -> +0.005 + randNoise
                                else -> +0.003
                            }
                        }
                    }
                    2 -> {
                        if (m < 15) {
                            when (catId) {
                                "us" -> -0.06 + randNoise
                                "global" -> -0.03 + randNoise
                                "cripto" -> -0.10 + randNoise
                                "metales" -> +0.008 + randNoise
                                else -> +0.004
                            }
                        } else {
                            when (catId) {
                                "us", "global" -> +0.015 + randNoise
                                "cripto" -> +0.04 + randNoise
                                "metales" -> +0.002 + randNoise
                                else -> +0.004
                            }
                        }
                    }
                    else -> {
                        when (catId) {
                            "metales" -> +0.06 + randNoise
                            "global", "us" -> -0.002 + randNoise
                            "cripto" -> +0.01 + randNoise
                            else -> +0.001
                        }
                    }
                }
            }
            
            var portReturn = 0.0
            for (i in ASSET_CATEGORIES.indices) {
                portReturn += weights[i] * returns[i]
            }
            
            currentSimVal *= (1.0 + portReturn)
            points.add(PricePoint(dateLabel, currentSimVal))
            
            if (currentSimVal > peak) {
                peak = currentSimVal
            }
            val dd = (currentSimVal - peak) / peak * 100.0
            if (dd < maxDrawdown) {
                maxDrawdown = dd
            }
        }
        Pair(points, maxDrawdown)
    }
    
    val historyPoints = simulatedHistory.first
    val maxDrawdown = simulatedHistory.second
    val startVal = if (state.totalCurrentValue > 0.0) state.totalCurrentValue else 10000.0
    val finalVal = historyPoints.lastOrNull()?.price ?: startVal
    val totalReturnPercent = (finalVal - startVal) / startVal * 100.0
    
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                "Simulador de Crisis",
                style = Typography.titleLarge,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimary
            )
            Text(
                "Pon a prueba tu cartera frente a colapsos históricos del mercado",
                color = TextSecondary,
                fontSize = 11.sp
            )
        }
        
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                crises.forEachIndexed { idx, crisis ->
                    val isSelected = idx == selectedCrisisIdx
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                color = if (isSelected) PrimaryBlue else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { selectedCrisisIdx = idx },
                        colors = CardDefaults.cardColors(containerColor = DarkSurface),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(crisis.first, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                if (isSelected) {
                                    Icon(Icons.Default.Check, contentDescription = null, tint = PrimaryBlue, modifier = Modifier.size(16.dp))
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(crisis.second, color = TextSecondary, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        "PROYECCIÓN A 24 MESES DE TU CARTERA EN LA CRISIS",
                        color = TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    
                    CustomAreaChart(
                        points = historyPoints,
                        categoryColor = if (totalReturnPercent >= 0.0) ColorProfit else ColorLoss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        onHoverPoint = {}
                    )
                    
                    Spacer(modifier = Modifier.height(14.dp))
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Card(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = DarkBackground)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Peor Caída (Max DD)", color = TextSecondary, fontSize = 10.sp)
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = String.format("%.2f%%", maxDrawdown),
                                    color = ColorLoss,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        
                        Card(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = DarkBackground)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Retorno Final Periodo", color = TextSecondary, fontSize = 10.sp)
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = String.format("%s%.2f%%", if (totalReturnPercent >= 0.0) "+" else "", totalReturnPercent),
                                    color = if (totalReturnPercent >= 0.0) ColorProfit else ColorLoss,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(10.dp))
                    
                    Text(
                        text = "Nota: La simulación se calcula utilizando la ponderación real de tus activos actuales y su sensibilidad histórica estimada frente a este choque macroeconómico.",
                        color = TextMuted,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }
        item {
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}
