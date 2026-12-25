package com.skilio.invierte.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AppState(
    val profile: String?,
    val testAnswers: Map<Int, Int>,
    val transactions: List<Transaction>,
    val plans: List<DcaPlan>,
    val currency: String,
    val customAssets: List<Asset>,
    val priceAlerts: List<PriceAlert> = emptyList(),
    val goals: List<FinancialGoal> = emptyList(),
    val dividends: List<DividendEntry> = emptyList(),
    val watchlist: Set<String> = emptySet(),
    val customIdealDist: Map<String, Double>? = null,
    val monthlyExpenses: Double = 1200.0
)

object StorageHelper {
    private const val FILE_NAME = "skilio_data_v3.json"

    fun saveState(context: Context, state: AppState) {
        try {
            val root = JSONObject()
            root.put("profile", state.profile ?: JSONObject.NULL)
            root.put("currency", state.currency)

            // Save testAnswers
            val answersObj = JSONObject()
            state.testAnswers.forEach { (k, v) ->
                answersObj.put(k.toString(), v)
            }
            root.put("testAnswers", answersObj)

            // Save transactions
            val txArray = JSONArray()
            state.transactions.forEach { tx ->
                val txObj = JSONObject()
                txObj.put("id", tx.id)
                txObj.put("assetId", tx.assetId)
                txObj.put("type", tx.type)
                txObj.put("amount", tx.amount)
                txObj.put("units", tx.units)
                txObj.put("price", tx.price)
                txObj.put("source", tx.source)
                txObj.put("broker", tx.broker) // Saved!
                txObj.put("date", tx.date)
                txObj.put("fees", tx.fees)
                txObj.put("taxes", tx.taxes)
                txArray.put(txObj)
            }
            root.put("transactions", txArray)

            // Save plans
            val plansArray = JSONArray()
            state.plans.forEach { p ->
                val pObj = JSONObject()
                pObj.put("id", p.id)
                pObj.put("assetId", p.assetId)
                pObj.put("amount", p.amount)
                pObj.put("frequency", p.frequency)
                pObj.put("source", p.source)
                pObj.put("startDate", p.startDate)
                plansArray.put(pObj)
            }
            root.put("plans", plansArray)

            // Save customAssets
            val customArray = JSONArray()
            state.customAssets.forEach { a ->
                val aObj = JSONObject()
                aObj.put("id", a.id)
                aObj.put("name", a.name)
                aObj.put("ticker", a.ticker)
                aObj.put("category", a.category)
                aObj.put("type", a.type)
                aObj.put("price", a.price)
                aObj.put("annualReturn", a.annualReturn)
                aObj.put("description", a.description)
                aObj.put("yahooSymbol", a.yahooSymbol)
                if (a.rateHistory.isNotEmpty()) {
                    val rhArray = JSONArray()
                    a.rateHistory.forEach { rc ->
                        val rObj = JSONObject()
                        rObj.put("rate", rc.rate)
                        rObj.put("startDate", rc.startDate)
                        rhArray.put(rObj)
                    }
                    aObj.put("rateHistory", rhArray)
                }
                customArray.put(aObj)
            }
            root.put("customAssets", customArray)

            // Save priceAlerts
            val alertsArray = JSONArray()
            state.priceAlerts.forEach { alert ->
                val alertObj = JSONObject()
                alertObj.put("id", alert.id)
                alertObj.put("assetId", alert.assetId)
                alertObj.put("condition", alert.condition)
                alertObj.put("targetPrice", alert.targetPrice)
                alertObj.put("triggered", alert.triggered)
                alertObj.put("createdAt", alert.createdAt)
                alertsArray.put(alertObj)
            }
            root.put("priceAlerts", alertsArray)

            val goalsArray = JSONArray()
            state.goals.forEach { goal ->
                goalsArray.put(JSONObject().apply {
                    put("id", goal.id); put("name", goal.name); put("targetAmount", goal.targetAmount)
                    put("targetDate", goal.targetDate); put("monthlyContribution", goal.monthlyContribution)
                    put("linkedCategory", goal.linkedCategory ?: JSONObject.NULL); put("createdAt", goal.createdAt)
                })
            }
            root.put("goals", goalsArray)

            val dividendsArray = JSONArray()
            state.dividends.forEach { dividend ->
                dividendsArray.put(JSONObject().apply {
                    put("id", dividend.id); put("assetId", dividend.assetId); put("grossAmount", dividend.grossAmount)
                    put("withholdingTax", dividend.withholdingTax); put("currency", dividend.currency)
                    put("date", dividend.date); put("reinvested", dividend.reinvested)
                })
            }
            root.put("dividends", dividendsArray)
            root.put("watchlist", JSONArray(state.watchlist.toList()))
            state.customIdealDist?.let { distribution ->
                root.put("customIdealDist", JSONObject().apply { distribution.forEach { (key, value) -> put(key, value) } })
            }
            root.put("monthlyExpenses", state.monthlyExpenses)
            root.put("schemaVersion", 4)

            val file = File(context.filesDir, FILE_NAME)
            file.writeBytes(SecureLocalStorage.encrypt(root.toString()))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun loadState(context: Context): AppState {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) {
            return AppState(null, emptyMap(), emptyList(), emptyList(), "USD", emptyList(), emptyList())
        }

        return try {
            val jsonStr = SecureLocalStorage.decryptOrReadLegacy(file.readBytes())
            val root = JSONObject(jsonStr)

            val profile = if (root.isNull("profile")) null else root.getString("profile")
            val currency = root.optString("currency", "USD")

            val answersMap = mutableMapOf<Int, Int>()
            if (root.has("testAnswers")) {
                val answersObj = root.getJSONObject("testAnswers")
                val keys = answersObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    answersMap[key.toInt()] = answersObj.getInt(key)
                }
            }

            val txList = mutableListOf<Transaction>()
            if (root.has("transactions")) {
                val txArray = root.getJSONArray("transactions")
                for (i in 0 until txArray.length()) {
                    val obj = txArray.getJSONObject(i)
                    txList.add(
                        Transaction(
                            id = obj.getString("id"),
                            assetId = obj.getString("assetId"),
                            type = obj.getString("type"),
                            amount = obj.getDouble("amount"),
                            units = obj.getDouble("units"),
                            price = obj.getDouble("price"),
                            source = obj.getString("source"),
                            broker = obj.optString("broker", "Efectivo (Banco)"), // Loaded!
                            date = obj.getString("date"),
                            fees = obj.optDouble("fees", 0.0),
                            taxes = obj.optDouble("taxes", 0.0)
                        )
                    )
                }
            }

            val plansList = mutableListOf<DcaPlan>()
            if (root.has("plans")) {
                val plansArray = root.getJSONArray("plans")
                for (i in 0 until plansArray.length()) {
                    val obj = plansArray.getJSONObject(i)
                    plansList.add(
                        DcaPlan(
                            id = obj.getString("id"),
                            assetId = obj.getString("assetId"),
                            amount = obj.getDouble("amount"),
                            frequency = obj.getString("frequency"),
                            source = obj.getString("source"),
                            startDate = obj.getString("startDate")
                        )
                    )
                }
            }

            val customList = mutableListOf<Asset>()
            if (root.has("customAssets")) {
                val customArray = root.getJSONArray("customAssets")
                for (i in 0 until customArray.length()) {
                    val obj = customArray.getJSONObject(i)
                    val price = obj.getDouble("price")
                    val annReturn = obj.getDouble("annualReturn")
                    val category = obj.getString("category")
                    val rateHistory = mutableListOf<RateChange>()
                    if (obj.has("rateHistory")) {
                        val rhArray = obj.getJSONArray("rateHistory")
                        for (j in 0 until rhArray.length()) {
                            val rObj = rhArray.getJSONObject(j)
                            rateHistory.add(RateChange(rObj.getDouble("rate"), rObj.getString("startDate")))
                        }
                    }
                    
                    // Assign a volatility based on category for history simulation
                    val vol = when (category) {
                        "cripto" -> 0.15
                        "global", "us" -> 0.06
                        "metales" -> 0.05
                        else -> 0.01 // fixed/cash
                    }
                    
                    customList.add(
                        Asset(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            ticker = obj.getString("ticker"),
                            category = category,
                            type = obj.getString("type"),
                            price = price,
                            annualReturn = annReturn,
                            description = obj.getString("description"),
                            history = generateHistory(price, annReturn, vol),
                            yahooSymbol = obj.optString("yahooSymbol", obj.getString("ticker")),
                            rateHistory = rateHistory
                        )
                    )
                }
            }

            val alertsList = mutableListOf<PriceAlert>()
            if (root.has("priceAlerts")) {
                val alertsArray = root.getJSONArray("priceAlerts")
                for (i in 0 until alertsArray.length()) {
                    val obj = alertsArray.getJSONObject(i)
                    alertsList.add(
                        PriceAlert(
                            id = obj.getString("id"),
                            assetId = obj.getString("assetId"),
                            condition = obj.getString("condition"),
                            targetPrice = obj.getDouble("targetPrice"),
                            triggered = obj.getBoolean("triggered"),
                            createdAt = obj.getString("createdAt")
                        )
                    )
                }
            }

            val goalsList = mutableListOf<FinancialGoal>()
            root.optJSONArray("goals")?.let { array ->
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    goalsList.add(FinancialGoal(
                        obj.getString("id"), obj.getString("name"), obj.getDouble("targetAmount"),
                        obj.getString("targetDate"), obj.optDouble("monthlyContribution", 0.0),
                        if (obj.isNull("linkedCategory")) null else obj.getString("linkedCategory"),
                        obj.optString("createdAt", "")
                    ))
                }
            }

            val dividendsList = mutableListOf<DividendEntry>()
            root.optJSONArray("dividends")?.let { array ->
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    dividendsList.add(DividendEntry(
                        obj.getString("id"), obj.getString("assetId"), obj.getDouble("grossAmount"),
                        obj.optDouble("withholdingTax", 0.0), obj.optString("currency", "USD"),
                        obj.getString("date"), obj.optBoolean("reinvested", false)
                    ))
                }
            }

            val watchlist = mutableSetOf<String>()
            root.optJSONArray("watchlist")?.let { array ->
                for (i in 0 until array.length()) watchlist.add(array.getString(i))
            }
            val customIdeal = root.optJSONObject("customIdealDist")?.let { obj ->
                buildMap {
                    val keys = obj.keys()
                    while (keys.hasNext()) { val key = keys.next(); put(key, obj.getDouble(key)) }
                }
            }

            AppState(
                profile, answersMap, txList, plansList, currency, customList, alertsList,
                goalsList, dividendsList, watchlist, customIdeal, root.optDouble("monthlyExpenses", 1200.0)
            )
        } catch (e: Exception) {
            e.printStackTrace()
            AppState(null, emptyMap(), emptyList(), emptyList(), "USD", emptyList(), emptyList())
        }
    }

    fun clearState(context: Context) {
        try {
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists()) {
                file.delete()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
