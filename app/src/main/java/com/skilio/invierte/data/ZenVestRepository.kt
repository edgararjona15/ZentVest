package com.skilio.invierte.data

import android.content.Context

interface ZenVestRepository {
    fun load(): AppState
    fun save(state: AppState)
    fun clear()
    fun loadMarketCache(): CachedMarketPrices?
    fun saveMarketCache(prices: Map<String, Double>, updatedAt: Long = System.currentTimeMillis())
}

class LocalZenVestRepository(context: Context) : ZenVestRepository {
    private val appContext = context.applicationContext
    override fun load(): AppState = StorageHelper.loadState(appContext)
    override fun save(state: AppState) = StorageHelper.saveState(appContext, state)
    override fun clear() = StorageHelper.clearState(appContext)
    override fun loadMarketCache(): CachedMarketPrices? = MarketCache.load(appContext)
    override fun saveMarketCache(prices: Map<String, Double>, updatedAt: Long) = MarketCache.save(appContext, prices, updatedAt)
}
