package com.skilio.invierte.domain

import com.skilio.invierte.data.Asset
import com.skilio.invierte.data.PricePoint
import com.skilio.invierte.data.Transaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

class FinanceEngineTest {
    private fun asset(symbol: String = "TEST"): Asset = Asset(
        id = "asset",
        name = "Asset",
        ticker = "AST",
        category = "us",
        type = "Acciones",
        price = 10.0,
        annualReturn = 0.08,
        description = "",
        history = emptyList(),
        yahooSymbol = symbol
    )

    @Test
    fun `annualized return is separated from total return`() {
        val year = 31_556_952_000L
        val metrics = calculateReturnMetrics(121.0, 100.0, 1_000L, 1_000L + year * 2)

        assertEquals(0.21, metrics.totalReturn, 0.000001)
        assertEquals(0.10, metrics.annualizedReturn!!, 0.000001)
    }

    @Test
    fun `annualized return is unavailable without an investment date`() {
        assertNull(calculateReturnMetrics(110.0, 100.0, null).annualizedReturn)
    }

    @Test
    fun `London quotes are converted from pence to pounds before FX`() {
        val fx = FxTable(mapOf("USD" to 1.0, "GBP" to 1.25))
        assertEquals(25.0, assetPriceInUsd(asset("SHEL.L"), 2_000.0, fx), 0.000001)
    }

    @Test
    fun `portfolio history starts only after the buy date`() {
        val parser = SimpleDateFormat("dd-MM-yyyy", Locale.US)
        val before = parser.parse("01-01-2025")!!.time
        val bought = parser.parse("15-01-2025")!!.time
        val after = parser.parse("01-02-2025")!!.time
        val tx = Transaction("1", "asset", "buy", 20.0, 2.0, 10.0, "cash", "broker", "15-01-2025")
        val history = listOf(
            PricePoint("before", 9.0, before),
            PricePoint("bought", 10.0, bought),
            PricePoint("after", 12.0, after)
        )

        val result = aggregatePortfolioHistory(listOf(tx), listOf(asset()), mapOf("asset" to history))

        assertEquals(2, result.size)
        assertEquals(20.0, result.first().price, 0.000001)
        assertEquals(24.0, result.last().price, 0.000001)
    }

    @Test
    fun `xirr annualizes dated cash flows`() {
        val year = 31_556_952_000L
        val result = calculateXirr(listOf(CashFlow(0L, -100.0), CashFlow(year, 110.0)))
        assertEquals(0.10, result!!, 0.00001)
    }

    @Test
    fun `csv importer validates and maps known tickers`() {
        val csv = "date,ticker,type,units,price,broker,fees\n01-01-2025,AST,compra,2,10,Demo,1"
        val result = parseBrokerCsv(csv, listOf(asset()), idSeed = 100L)
        assertEquals(0, result.issues.size)
        assertEquals(1, result.transactions.size)
        assertEquals(21.0, result.transactions.first().amount, 0.000001)
    }

    @Test
    fun `interest calculation respects historical rate changes across periods`() {
        val parser = SimpleDateFormat("dd-MM-yyyy", Locale.US)
        val startDate = parser.parse("01-01-2024")!!.time
        val endDate = parser.parse("01-10-2024")!!.time // 182 days at 4.5% + 92 days at 4.75%

        val fixedAsset = Asset(
            id = "custom_savings",
            name = "Cuenta Remunerada",
            ticker = "CASH",
            category = "fija",
            type = "Efectivo",
            price = 1.0,
            annualReturn = 0.0475,
            description = "",
            history = emptyList(),
            yahooSymbol = "CASH",
            rateHistory = listOf(
                com.skilio.invierte.data.RateChange(0.045, "01-01-2024"),
                com.skilio.invierte.data.RateChange(0.0475, "01-07-2024")
            )
        )

        // 10,000 units bought on 01-01-2024 evaluated on 01-10-2024
        // Period 1: 182 days at 4.5% = 10000 * 1.0 * (0.045 / 365.0) * 182 = 224.38356
        // Period 2: 92 days at 4.75% = 10000 * 1.0 * (0.0475 / 365.0) * 92 = 119.72602
        val expectedInterest = (10000.0 * (0.045 / 365.0) * 182) + (10000.0 * (0.0475 / 365.0) * 92)
        val actualInterest = calculateInterestForRange(fixedAsset, 10000.0, 1.0, startDate, endDate)

        assertEquals(expectedInterest, actualInterest, 0.0001)

        // Deposit made AFTER the rate change should only calculate with the new 4.75% rate
        val depositAfterChange = parser.parse("15-07-2024")!!.time // 78 days to endDate
        val expectedDepositInterest = 5000.0 * (0.0475 / 365.0) * 78
        val actualDepositInterest = calculateInterestForRange(fixedAsset, 5000.0, 1.0, depositAfterChange, endDate)

        assertEquals(expectedDepositInterest, actualDepositInterest, 0.0001)
    }

    @Test
    fun `ema calculation correctly computes moving average`() {
        val prices = List(100) { 10.0 }
        val ema = calculateEmaSeries(prices, 50)
        assertEquals(100, ema.size)
        assertEquals(10.0, ema.last(), 0.0001)
    }

    @Test
    fun `rsi calculation reflects overbought and oversold conditions`() {
        // Monotonically increasing prices -> RSI should be high (> 70)
        val bullPrices = (1..30).map { it * 2.0 }
        val bullRsi = calculateRsiSeries(bullPrices, 14)
        assert(bullRsi.last() > 70.0)

        // Monotonically falling prices -> RSI should be low (< 30)
        val bearPrices = (30 downTo 1).map { it * 2.0 }
        val bearRsi = calculateRsiSeries(bearPrices, 14)
        assert(bearRsi.last() < 30.0)
    }

    @Test
    fun `compound interest projection calculates correct cumulative contributions and interest`() {
        val projection = projectCompoundInterest(initial = 1000.0, monthly = 100.0, annualRate = 0.07, years = 5)
        assertEquals(5, projection.size)
        val year5 = projection.last()
        assertEquals(5, year5.year)
        // 1000 initial + 100 * 60 = 7000
        assertEquals(7000.0, year5.totalContributed, 0.0001)
        assert(year5.totalInterest > 1000.0)
        assertEquals(year5.totalContributed + year5.totalInterest, year5.totalBalance, 0.0001)
    }

    @Test
    fun `daily plan expands into virtual transactions without touching real history`() {
        val parser = SimpleDateFormat("dd-MM-yyyy", Locale.US)
        val endMillis = parser.parse("10-01-2025")!!.time
        val fixedAsset = Asset(
            id = "cuenta",
            name = "Cuenta Remunerada",
            ticker = "CASH",
            category = "fija",
            type = "Efectivo",
            price = 1.0,
            annualReturn = 0.0365,
            description = "",
            history = emptyList(),
            yahooSymbol = "CASH"
        )
        val plan = com.skilio.invierte.data.DcaPlan(
            id = "p1",
            assetId = "cuenta",
            amount = 10.0,
            frequency = "Diario",
            source = "Efectivo (Banco)",
            startDate = "01-01-2025"
        )

        val virtualTxs = expandVirtualPlanTransactions(plan, fixedAsset, untilMillis = endMillis)
        assertEquals(10, virtualTxs.size)
        assertEquals(100.0, virtualTxs.sumOf { it.amount }, 0.0001)
        assertEquals("01-01-2025", virtualTxs.first().date)
        assertEquals("10-01-2025", virtualTxs.last().date)
    }

    @Test
    fun `portfolio history preserves intraday hour labels and accrued interest`() {
        val parser = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.US)
        val t1 = parser.parse("10-01-2025 09:00")!!.time
        val t2 = parser.parse("10-01-2025 15:00")!!.time
        val fixedAsset = Asset(
            id = "cuenta",
            name = "Cuenta Remunerada",
            ticker = "CASH",
            category = "fija",
            type = "Efectivo",
            price = 1.0,
            annualReturn = 0.0365,
            description = "",
            history = emptyList(),
            yahooSymbol = "CASH"
        )
        val tx = Transaction("1", "cuenta", "buy", 1000.0, 1000.0, 1.0, "cash", "bank", "01-01-2025")
        val history = listOf(
            PricePoint("09:00", 1.0, t1),
            PricePoint("15:00", 1.0, t2)
        )

        val result = aggregatePortfolioHistory(
            transactions = listOf(tx),
            assets = listOf(fixedAsset),
            historiesByAssetId = mapOf("cuenta" to history),
            timeframe = "1D",
            includeAccruedInterest = true
        )

        assertEquals(2, result.size)
        assertEquals("09:00", result[0].date)
        assertEquals("15:00", result[1].date)
        // 1000 * (0.0365 / 365) * 9 days = 0.90 interest
        assertEquals(1000.9, result[0].price, 0.0001)
    }
}
