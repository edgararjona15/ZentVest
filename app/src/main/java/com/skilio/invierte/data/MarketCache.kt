package com.skilio.invierte.data

import android.content.Context
import org.json.JSONObject
import java.io.File

data class CachedMarketPrices(val prices: Map<String, Double>, val updatedAt: Long)

object MarketCache {
    private const val FILE_NAME = "market_cache_v1.dat"

    fun save(context: Context, prices: Map<String, Double>, updatedAt: Long = System.currentTimeMillis()) {
        if (prices.isEmpty()) return
        runCatching {
            val json = JSONObject().apply {
                put("updatedAt", updatedAt)
                put("prices", JSONObject().apply { prices.forEach { (symbol, value) -> put(symbol, value) } })
            }
            File(context.cacheDir, FILE_NAME).writeBytes(SecureLocalStorage.encrypt(json.toString()))
        }
    }

    fun load(context: Context): CachedMarketPrices? = runCatching {
        val file = File(context.cacheDir, FILE_NAME)
        if (!file.exists()) return null
        val root = JSONObject(SecureLocalStorage.decryptOrReadLegacy(file.readBytes()))
        val pricesObject = root.getJSONObject("prices")
        val prices = buildMap {
            val keys = pricesObject.keys()
            while (keys.hasNext()) { val key = keys.next(); put(key, pricesObject.getDouble(key)) }
        }
        CachedMarketPrices(prices, root.getLong("updatedAt"))
    }.getOrNull()
}
