package com.skilio.invierte.domain

import com.skilio.invierte.data.Asset
import com.skilio.invierte.data.Transaction

data class ImportIssue(val row: Int, val message: String)
data class BrokerImportResult(val transactions: List<Transaction>, val issues: List<ImportIssue>)

/**
 * Universal CSV format: date,ticker,type,units,price,broker[,fees].
 * Amounts are normalized to USD and fees are included in buys / removed from sale proceeds.
 */
fun parseBrokerCsv(
    content: String,
    assets: List<Asset>,
    fx: FxTable = FxTable.FALLBACK,
    inputCurrency: String = "USD",
    idSeed: Long = System.currentTimeMillis()
): BrokerImportResult {
    val lines = content.lineSequence().filter { it.isNotBlank() }.toList()
    if (lines.isEmpty()) return BrokerImportResult(emptyList(), listOf(ImportIssue(1, "Archivo vacío")))
    val delimiter = if (lines.first().count { it == ';' } > lines.first().count { it == ',' }) ';' else ','
    val headers = splitCsvLine(lines.first(), delimiter).map { it.trim().lowercase() }
    val required = listOf("date", "ticker", "type", "units", "price", "broker")
    val missing = required.filterNot { it in headers }
    if (missing.isNotEmpty()) return BrokerImportResult(emptyList(), listOf(ImportIssue(1, "Faltan columnas: ${missing.joinToString()}")))

    val assetsByTicker = assets.associateBy { it.ticker.uppercase() }
    val imported = mutableListOf<Transaction>()
    val issues = mutableListOf<ImportIssue>()
    lines.drop(1).forEachIndexed { index, line ->
        val row = index + 2
        val cells = splitCsvLine(line, delimiter)
        val values = headers.mapIndexed { i, key -> key to cells.getOrElse(i) { "" }.trim() }.toMap()
        val asset = assetsByTicker[values["ticker"].orEmpty().uppercase()]
        val type = values["type"].orEmpty().lowercase().let {
            when (it) { "buy", "compra" -> "buy"; "sell", "venta" -> "sell"; else -> it }
        }
        val units = values["units"]?.normalizedNumber()?.toDoubleOrNull()
        val price = values["price"]?.normalizedNumber()?.toDoubleOrNull()
        val fees = values["fees"]?.normalizedNumber()?.toDoubleOrNull() ?: 0.0
        when {
            asset == null -> issues.add(ImportIssue(row, "Ticker no reconocido: ${values["ticker"]}"))
            type !in setOf("buy", "sell") -> issues.add(ImportIssue(row, "Tipo debe ser buy/compra o sell/venta"))
            units == null || units <= 0.0 -> issues.add(ImportIssue(row, "Unidades inválidas"))
            price == null || price <= 0.0 -> issues.add(ImportIssue(row, "Precio inválido"))
            parseTransactionDate(values["date"].orEmpty()) == null -> issues.add(ImportIssue(row, "Fecha inválida; usa DD-MM-AAAA"))
            else -> {
                val rawAmount = units * price
                val adjustedAmount = if (type == "buy") rawAmount + fees else (rawAmount - fees).coerceAtLeast(0.0)
                imported.add(Transaction(
                    id = (idSeed + row).toString(), assetId = asset.id, type = type,
                    amount = fx.toUsd(adjustedAmount, inputCurrency), units = units,
                    price = fx.toUsd(price, inputCurrency), source = "Importación CSV",
                    broker = values["broker"].orEmpty().ifBlank { "Importado" }, date = values["date"].orEmpty(),
                    fees = fx.toUsd(fees, inputCurrency)
                ))
            }
        }
    }
    return BrokerImportResult(imported, issues)
}

private fun String.normalizedNumber(): String = trim().replace(" ", "").replace(',', '.')

private fun splitCsvLine(line: String, delimiter: Char): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var quoted = false
    line.forEach { char ->
        when {
            char == '"' -> quoted = !quoted
            char == delimiter && !quoted -> { result.add(current.toString()); current.clear() }
            else -> current.append(char)
        }
    }
    result.add(current.toString())
    return result
}
