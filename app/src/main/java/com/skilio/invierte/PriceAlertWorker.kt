package com.skilio.invierte

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.skilio.invierte.data.ASSETS_DB
import com.skilio.invierte.data.StorageHelper
import com.skilio.invierte.domain.FxRateStore
import com.skilio.invierte.domain.assetPriceInUsd

class PriceAlertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val state = StorageHelper.loadState(applicationContext)
        val pending = state.priceAlerts.filterNot { it.triggered }
        if (pending.isEmpty()) return Result.success()
        val assets = ASSETS_DB + state.customAssets
        val watchedAssets = pending.mapNotNull { alert -> assets.find { it.id == alert.assetId } }.distinctBy { it.id }
        return runCatching {
            val symbols = watchedAssets.map { it.yahooSymbol } + listOf("EURUSD=X", "GBPUSD=X", "CHFUSD=X")
            val quotes = fetchAllPrices(symbols.distinct())
            FxRateStore.updateFromYahoo(quotes)
            val triggeredIds = pending.mapNotNull { alert ->
                val asset = watchedAssets.find { it.id == alert.assetId } ?: return@mapNotNull null
                val raw = quotes[asset.yahooSymbol] ?: return@mapNotNull null
                val price = assetPriceInUsd(asset, raw, FxRateStore.current)
                val hit = if (alert.condition == "above") price >= alert.targetPrice else price <= alert.targetPrice
                if (hit) {
                    sendLocalNotification(
                        applicationContext,
                        "Alerta de precio",
                        "${asset.name} alcanzó ${formatCurrency(price, state.currency)}"
                    )
                    alert.id
                } else null
            }.toSet()
            if (triggeredIds.isNotEmpty()) {
                StorageHelper.saveState(applicationContext, state.copy(
                    priceAlerts = state.priceAlerts.map { if (it.id in triggeredIds) it.copy(triggered = true) else it }
                ))
            }
            Result.success()
        }.getOrElse { Result.retry() }
    }
}

