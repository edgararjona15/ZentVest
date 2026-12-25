package com.skilio.invierte.domain

import com.skilio.invierte.data.Asset
import com.skilio.invierte.data.DcaPlan
import com.skilio.invierte.data.PricePoint
import com.skilio.invierte.data.RateChange
import com.skilio.invierte.data.Transaction
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.pow

enum class MarketDataQuality { LIVE, DELAYED, ESTIMATED, SIMULATED, UNAVAILABLE }

data class FxTable(
    val usdPerUnit: Map<String, Double>,
    val updatedAt: Long = System.currentTimeMillis(),
    val quality: MarketDataQuality = MarketDataQuality.DELAYED
) {
    fun toUsd(value: Double, currency: String): Double =
        value * (usdPerUnit[currency.uppercase(Locale.US)] ?: 1.0)

    fun fromUsd(value: Double, currency: String): Double {
        val rate = usdPerUnit[currency.uppercase(Locale.US)] ?: 1.0
        return if (rate > 0.0) value / rate else value
    }

    companion object {
        val FALLBACK = FxTable(
            usdPerUnit = mapOf("USD" to 1.0, "EUR" to 1.09, "GBP" to 1.28, "CHF" to 1.12),
            quality = MarketDataQuality.ESTIMATED
        )
    }
}

object FxRateStore {
    @Volatile var current: FxTable = FxTable.FALLBACK

    fun updateFromYahoo(quotes: Map<String, Double>, now: Long = System.currentTimeMillis()) {
        val rates = current.usdPerUnit.toMutableMap()
        quotes["EURUSD=X"]?.takeIf { it > 0.0 }?.let { rates["EUR"] = it }
        quotes["GBPUSD=X"]?.takeIf { it > 0.0 }?.let { rates["GBP"] = it }
        quotes["CHFUSD=X"]?.takeIf { it > 0.0 }?.let { rates["CHF"] = it }
        rates["USD"] = 1.0
        current = FxTable(
            rates,
            now,
            if (quotes.keys.any { it.endsWith("USD=X") }) MarketDataQuality.LIVE else MarketDataQuality.ESTIMATED
        )
    }
}

data class QuoteUnit(val currency: String, val priceMultiplier: Double = 1.0)

/** Yahoo's London feed is quoted in pence (GBp), not pounds. */
fun quoteUnitFor(asset: Asset): QuoteUnit = when {
    asset.yahooSymbol.endsWith(".L", ignoreCase = true) -> QuoteUnit("GBP", 0.01)
    asset.yahooSymbol.endsWith(".DE", ignoreCase = true) ||
        asset.yahooSymbol.endsWith(".PA", ignoreCase = true) ||
        asset.yahooSymbol.endsWith(".MC", ignoreCase = true) -> QuoteUnit("EUR")
    asset.yahooSymbol.endsWith(".SW", ignoreCase = true) -> QuoteUnit("CHF")
    else -> QuoteUnit("USD")
}

fun assetPriceInUsd(asset: Asset, rawPrice: Double, fx: FxTable): Double {
    val unit = quoteUnitFor(asset)
    return fx.toUsd(rawPrice * unit.priceMultiplier, unit.currency)
}

data class ReturnMetrics(
    val totalReturn: Double,
    val annualizedReturn: Double?,
    val yearsObserved: Double
)

fun calculateReturnMetrics(
    currentValue: Double,
    costBasis: Double,
    firstTransactionMillis: Long?,
    nowMillis: Long = System.currentTimeMillis()
): ReturnMetrics {
    val total = if (costBasis > 0.0) currentValue / costBasis - 1.0 else 0.0
    if (firstTransactionMillis == null || nowMillis <= firstTransactionMillis || costBasis <= 0.0) {
        return ReturnMetrics(total, null, 0.0)
    }
    val years = (nowMillis - firstTransactionMillis) / 31_556_952_000.0
    val annualized = if (years >= 1.0 / 365.0 && currentValue > 0.0) {
        (currentValue / costBasis).pow(1.0 / years) - 1.0
    } else null
    return ReturnMetrics(total, annualized, years)
}

data class CashFlow(val timestamp: Long, val amount: Double)

/** Money-weighted annual return (XIRR). Returns null when cash flows cannot define a solution. */
fun calculateXirr(cashFlows: List<CashFlow>): Double? {
    if (cashFlows.size < 2 || cashFlows.none { it.amount < 0.0 } || cashFlows.none { it.amount > 0.0 }) return null
    val sorted = cashFlows.sortedBy { it.timestamp }
    val origin = sorted.first().timestamp
    fun npv(rate: Double): Double = sorted.sumOf {
        val years = (it.timestamp - origin) / 31_556_952_000.0
        it.amount / (1.0 + rate).pow(years)
    }
    var low = -0.9999
    var high = 10.0
    var lowValue = npv(low)
    var highValue = npv(high)
    if (!lowValue.isFinite() || !highValue.isFinite() || lowValue * highValue > 0.0) return null
    repeat(160) {
        val mid = (low + high) / 2.0
        val value = npv(mid)
        if (kotlin.math.abs(value) < 1e-8) return mid
        if (lowValue * value <= 0.0) {
            high = mid
            highValue = value
        } else {
            low = mid
            lowValue = value
        }
    }
    return (low + high) / 2.0
}

fun portfolioXirr(transactions: List<Transaction>, terminalValue: Double, nowMillis: Long = System.currentTimeMillis()): Double? {
    val flows = transactions.mapNotNull { tx ->
        parseTransactionDate(tx.date)?.let { time ->
            CashFlow(time, if (tx.type == "buy") -tx.amount else tx.amount)
        }
    }.toMutableList()
    if (terminalValue > 0.0) flows.add(CashFlow(nowMillis, terminalValue))
    return calculateXirr(flows)
}

fun parseTransactionDate(date: String): Long? = try {
    SimpleDateFormat("dd-MM-yyyy", Locale.US).apply { isLenient = false }.parse(date)?.time
} catch (_: Exception) {
    null
}

fun filterHistoryByWindow(
    points: List<PricePoint>,
    windowMillis: Long,
    nowMillis: Long = System.currentTimeMillis()
): List<PricePoint> {
    if (points.isEmpty()) return emptyList()
    val timestamped = points.filter { it.timestamp > 0L }
    if (timestamped.isEmpty()) return points
    val cutoff = nowMillis - windowMillis
    return timestamped.filter { it.timestamp >= cutoff }.ifEmpty { listOf(timestamped.last()) }
}

fun formatHistoryLabel(timestampMillis: Long, timeframe: String): String {
    val locale = Locale("es", "ES")
    val pattern = when (timeframe) {
        "4h", "1D", "1d" -> "HH:mm"
        "1S", "1s" -> "dd MMM HH:mm"
        "1M", "1A" -> "dd MMM"
        else -> "MMM yy"
    }
    return SimpleDateFormat(pattern, locale).format(Date(timestampMillis))
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
}

/**
 * Expands a recurring [DcaPlan] into virtual buy transactions from [plan.startDate]
 * up to [untilMillis] (inclusive). Keeps the user's real transaction history clean
 * while allowing daily/weekly/biweekly/monthly auto-savings to accrue interest and
 * count toward total cost/value identically to manual deposits.
 */
fun expandVirtualPlanTransactions(
    plan: DcaPlan,
    asset: Asset,
    untilMillis: Long = System.currentTimeMillis()
): List<Transaction> {
    if (plan.amount <= 0.0) return emptyList()
    val unitPrice = asset.price.takeIf { it > 0.0 } ?: 1.0
    val startMillis = parseTransactionDate(plan.startDate) ?: return emptyList()
    if (startMillis > untilMillis) return emptyList()

    val stepDays = when (plan.frequency) {
        "Diario" -> 1
        "Semanal" -> 7
        "Quincenal" -> 15
        else -> null
    }
    val formatter = SimpleDateFormat("dd-MM-yyyy", Locale.US)
    val result = mutableListOf<Transaction>()
    val cal = Calendar.getInstance().apply { timeInMillis = startMillis }

    val maxEntries = 20_000
    var count = 0
    while (cal.timeInMillis <= untilMillis && count < maxEntries) {
        val currentMillis = cal.timeInMillis
        val units = plan.amount / unitPrice
        result.add(
            Transaction(
                id = "virtual_${plan.id}_$count",
                assetId = plan.assetId,
                type = "buy",
                amount = plan.amount,
                units = units,
                price = unitPrice,
                source = plan.source,
                broker = plan.source,
                date = formatter.format(Date(currentMillis))
            )
        )
        when {
            stepDays != null -> cal.add(Calendar.DAY_OF_YEAR, stepDays)
            plan.frequency == "Mensual" -> cal.add(Calendar.MONTH, 1)
            plan.frequency == "Cada 3 meses" -> cal.add(Calendar.MONTH, 3)
            else -> break
        }
        count++
    }
    return result
}

fun expandVirtualTransactionsForPlans(
    plans: List<DcaPlan>,
    assets: List<Asset>,
    untilMillis: Long = System.currentTimeMillis(),
    onlyFixedIncomeOrCash: Boolean = true
): List<Transaction> {
    if (plans.isEmpty()) return emptyList()
    val assetsById = assets.associateBy { it.id }
    return plans.flatMap { plan ->
        val asset = assetsById[plan.assetId] ?: return@flatMap emptyList()
        if (onlyFixedIncomeOrCash && asset.category != "fija" && asset.type != "Efectivo") {
            return@flatMap emptyList()
        }
        expandVirtualPlanTransactions(plan, asset, untilMillis)
    }
}

private fun calculateAssetInterestAt(
    asset: Asset,
    assetTransactions: List<Pair<Transaction, Long>>,
    priceInUsd: Double,
    untilMillis: Long
): Double {
    if (asset.category != "fija" && asset.type != "Efectivo") return 0.0
    if (asset.annualReturn <= 0.0 && asset.rateHistory.none { it.rate > 0.0 }) return 0.0

    val buyPiles = mutableListOf<Pair<Long, Double>>()
    assetTransactions
        .sortedWith(compareBy<Pair<Transaction, Long>> { it.second }.thenBy { it.first.id })
        .forEach { (tx, txTime) ->
            if (txTime > untilMillis) return@forEach
            if (tx.type == "buy") {
                buyPiles.add(txTime to tx.units)
            } else if (tx.type == "sell") {
                var unitsToDeduct = tx.units
                for (i in buyPiles.indices) {
                    val pile = buyPiles[i]
                    if (pile.second >= unitsToDeduct) {
                        buyPiles[i] = pile.first to (pile.second - unitsToDeduct)
                        break
                    } else {
                        unitsToDeduct -= pile.second
                        buyPiles[i] = pile.first to 0.0
                    }
                }
            }
        }

    var totalInterest = 0.0
    buyPiles.forEach { (txTime, units) ->
        if (units > 0.0) {
            totalInterest += calculateInterestForRange(asset, units, priceInUsd, txTime, untilMillis)
        }
    }
    return totalInterest
}

/**
 * Builds a real portfolio series from timestamped asset histories. Transactions only affect
 * points on or after their effective date, so deposits do not appear before they happened.
 */
fun aggregatePortfolioHistory(
    transactions: List<Transaction>,
    assets: List<Asset>,
    historiesByAssetId: Map<String, List<PricePoint>>,
    fx: FxTable = FxTable.FALLBACK,
    timeframe: String = "1M",
    includeAccruedInterest: Boolean = false
): List<PricePoint> {
    val timelines = historiesByAssetId.values.flatten().filter { it.timestamp > 0L }
    if (timelines.isEmpty()) return emptyList()

    val timestamps = timelines.map { it.timestamp }.distinct().sorted()
    val assetsById = assets.associateBy { it.id }
    val sortedHistories = historiesByAssetId.mapValues { (_, value) -> value.sortedBy { it.timestamp } }
    val datedTransactions = transactions.mapNotNull { tx -> parseTransactionDate(tx.date)?.let { tx to it } }
    val txsByAsset = datedTransactions.groupBy { it.first.assetId }
    val isIntraday = timeframe == "4h" || timeframe == "1D" || timeframe == "1d"
    val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    return timestamps.mapNotNull { timestamp ->
        var totalUsd = 0.0
        var hasValue = false
        val holdings = mutableMapOf<String, Double>()
        val tsDay = if (isIntraday) dayFmt.format(Date(timestamp)) else null
        datedTransactions.forEach { (tx, txTime) ->
            val includeTx = if (isIntraday && tsDay != null) {
                txTime <= timestamp || dayFmt.format(Date(txTime)) == tsDay
            } else {
                txTime <= timestamp
            }
            if (includeTx) {
                val previous = holdings[tx.assetId] ?: 0.0
                holdings[tx.assetId] = if (tx.type == "buy") previous + tx.units else (previous - tx.units).coerceAtLeast(0.0)
            }
        }

        holdings.forEach { (assetId, units) ->
            if (units <= 0.0) return@forEach
            val asset = assetsById[assetId] ?: return@forEach
            val history = sortedHistories[assetId].orEmpty()
            val quote = history.lastOrNull { it.timestamp <= timestamp }
                ?: history.firstOrNull()?.takeIf { isIntraday }
                ?: return@forEach
            val priceInUsd = assetPriceInUsd(asset, quote.price, fx)
            totalUsd += units * priceInUsd
            if (includeAccruedInterest) {
                val assetTxs = txsByAsset[assetId].orEmpty()
                totalUsd += calculateAssetInterestAt(asset, assetTxs, priceInUsd, timestamp)
            }
            hasValue = true
        }

        if (!hasValue) null else PricePoint(
            date = formatHistoryLabel(timestamp, timeframe),
            price = totalUsd,
            timestamp = timestamp
        )
    }
}

/**
 * Returns the chronological interest rate tiers for a fixed income / cash asset.
 */
fun getEffectiveRateTiers(asset: Asset): List<RateChange> {
    if (asset.rateHistory.isEmpty()) {
        return if (asset.annualReturn > 0.0) {
            listOf(RateChange(asset.annualReturn, "01-01-1970"))
        } else {
            emptyList()
        }
    }
    return asset.rateHistory.sortedBy { parseTransactionDate(it.startDate) ?: 0L }
}

/**
 * Calculates accrued interest for a given units pile between [startMillis] and [endMillis],
 * respecting the rate in effect during each period.
 */
fun calculateInterestForRange(
    asset: Asset,
    units: Double,
    priceInUsd: Double,
    startMillis: Long,
    endMillis: Long = System.currentTimeMillis()
): Double {
    if (endMillis <= startMillis || units <= 0.0 || priceInUsd <= 0.0) return 0.0
    val tiers = getEffectiveRateTiers(asset)
    if (tiers.isEmpty()) return 0.0

    var totalInterest = 0.0
    val millisPerDay = 1000L * 60L * 60L * 24L

    for (i in tiers.indices) {
        val tier = tiers[i]
        val tierRate = tier.rate
        if (tierRate <= 0.0) continue

        val tierStartMillis = if (i == 0) {
            0L
        } else {
            parseTransactionDate(tier.startDate) ?: 0L
        }

        val tierEndMillis = if (i < tiers.size - 1) {
            parseTransactionDate(tiers[i + 1].startDate) ?: Long.MAX_VALUE
        } else {
            Long.MAX_VALUE
        }

        val overlapStart = maxOf(startMillis, tierStartMillis)
        val overlapEnd = minOf(endMillis, tierEndMillis)

        if (overlapEnd > overlapStart) {
            val daysInTier = (overlapEnd - overlapStart) / millisPerDay
            if (daysInTier > 0) {
                totalInterest += units * priceInUsd * (tierRate / 365.0) * daysInTier
            }
        }
    }
    return totalInterest
}

/**
 * Calculates exponential moving average series for a given period.
 */
fun calculateEmaSeries(closes: List<Double>, period: Int): List<Double> {
    if (closes.size < period || period <= 0) return emptyList()
    val result = ArrayList<Double>(closes.size)
    for (i in 0 until period - 1) {
        result.add(0.0)
    }
    var sma = 0.0
    for (i in 0 until period) {
        sma += closes[i]
    }
    sma /= period.toDouble()
    result.add(sma)

    val multiplier = 2.0 / (period + 1.0)
    var currentEma = sma
    for (i in period until closes.size) {
        currentEma = (closes[i] - currentEma) * multiplier + currentEma
        result.add(currentEma)
    }
    return result
}

/**
 * Calculates Relative Strength Index (RSI) 14 series using Wilder smoothing.
 */
fun calculateRsiSeries(closes: List<Double>, period: Int = 14): List<Double> {
    if (closes.size <= period || period <= 0) return emptyList()
    val rsiList = ArrayList<Double>(closes.size)
    for (i in 0 until period) {
        rsiList.add(50.0)
    }

    var avgGain = 0.0
    var avgLoss = 0.0
    for (i in 1..period) {
        val change = closes[i] - closes[i - 1]
        if (change >= 0) avgGain += change else avgLoss += -change
    }
    avgGain /= period.toDouble()
    avgLoss /= period.toDouble()

    var rs = if (avgLoss <= 0.0000001) 100.0 else avgGain / avgLoss
    var rsi = if (avgLoss <= 0.0000001) 100.0 else 100.0 - (100.0 / (1.0 + rs))
    rsiList.add(rsi)

    for (i in (period + 1) until closes.size) {
        val change = closes[i] - closes[i - 1]
        val gain = if (change > 0) change else 0.0
        val loss = if (change < 0) -change else 0.0

        avgGain = (avgGain * (period - 1) + gain) / period.toDouble()
        avgLoss = (avgLoss * (period - 1) + loss) / period.toDouble()

        rs = if (avgLoss <= 0.0000001) 100.0 else avgGain / avgLoss
        rsi = if (avgLoss <= 0.0000001) 100.0 else 100.0 - (100.0 / (1.0 + rs))
        rsiList.add(rsi)
    }
    return rsiList
}

data class CompoundInterestYear(
    val year: Int,
    val totalContributed: Double,
    val totalInterest: Double,
    val totalBalance: Double
)

/**
 * Simulates compound interest growth year by year with monthly contributions.
 */
fun projectCompoundInterest(
    initial: Double,
    monthly: Double,
    annualRate: Double,
    years: Int
): List<CompoundInterestYear> {
    val result = mutableListOf<CompoundInterestYear>()
    val monthlyRate = annualRate / 12.0
    var balance = initial
    var contributed = initial

    for (y in 1..years) {
        for (m in 1..12) {
            balance = balance * (1.0 + monthlyRate) + monthly
            contributed += monthly
        }
        val interest = (balance - contributed).coerceAtLeast(0.0)
        result.add(CompoundInterestYear(y, contributed, interest, balance))
    }
    return result
}
