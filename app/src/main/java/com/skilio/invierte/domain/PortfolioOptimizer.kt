package com.skilio.invierte.domain

import com.skilio.invierte.data.Asset
import com.skilio.invierte.data.PricePoint
import kotlin.math.pow
import kotlin.math.sqrt

data class MarketAssumptions(
    val categories: List<String>,
    val expectedReturns: Map<String, Double>,
    val volatilities: Map<String, Double>,
    val correlations: Array<DoubleArray>,
    val usesFallbacks: Boolean
)

fun estimateMarketAssumptions(
    categories: List<String>,
    assets: List<Asset>,
    historiesBySymbol: Map<String, List<PricePoint>>
): MarketAssumptions {
    val fallbackReturns = mapOf("cripto" to 0.10, "global" to 0.07, "us" to 0.075, "metales" to 0.035, "fija" to 0.03)
    val fallbackVols = mapOf("cripto" to 0.45, "global" to 0.16, "us" to 0.18, "metales" to 0.12, "fija" to 0.04)
    var usesFallbacks = false
    val returnsByCategory = categories.associateWith { category ->
        val series = assets.filter { it.category == category }.mapNotNull { asset ->
            val prices = (historiesBySymbol[asset.yahooSymbol] ?: asset.history).map { it.price }.filter { it > 0.0 }
            prices.zipWithNext { before, after -> after / before - 1.0 }.takeIf { it.size >= 6 }
        }
        if (series.isEmpty()) emptyList() else {
            val count = series.minOf { it.size }
            (0 until count).map { index -> series.map { it.takeLast(count)[index] }.average() }
        }
    }
    val expected = categories.associateWith { category ->
        returnsByCategory[category].orEmpty().takeIf { it.isNotEmpty() }?.average()?.times(12.0)
            ?: fallbackReturns[category].also { usesFallbacks = true } ?: 0.05
    }
    val vols = categories.associateWith { category ->
        val values = returnsByCategory[category].orEmpty()
        if (values.size >= 2) {
            val mean = values.average()
            sqrt(values.map { (it - mean).pow(2) }.average()) * sqrt(12.0)
        } else (fallbackVols[category] ?: 0.15).also { usesFallbacks = true }
    }
    val matrix = Array(categories.size) { i ->
        DoubleArray(categories.size) { j ->
            if (i == j) 1.0 else correlation(returnsByCategory[categories[i]].orEmpty(), returnsByCategory[categories[j]].orEmpty())
        }
    }
    return MarketAssumptions(categories, expected, vols, matrix, usesFallbacks)
}

private fun correlation(a: List<Double>, b: List<Double>): Double {
    val size = minOf(a.size, b.size)
    if (size < 3) return 0.15
    val aa = a.takeLast(size)
    val bb = b.takeLast(size)
    val meanA = aa.average()
    val meanB = bb.average()
    val covariance = (0 until size).sumOf { (aa[it] - meanA) * (bb[it] - meanB) } / size
    val sdA = sqrt(aa.sumOf { (it - meanA).pow(2) } / size)
    val sdB = sqrt(bb.sumOf { (it - meanB).pow(2) } / size)
    return if (sdA > 0.0 && sdB > 0.0) (covariance / (sdA * sdB)).coerceIn(-1.0, 1.0) else 0.0
}
