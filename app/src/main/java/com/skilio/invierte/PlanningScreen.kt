package com.skilio.invierte

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.skilio.invierte.data.*
import com.skilio.invierte.domain.BrokerImportResult
import com.skilio.invierte.domain.FxRateStore
import com.skilio.invierte.domain.parseBrokerCsv
import com.skilio.invierte.domain.projectCompoundInterest
import com.skilio.invierte.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.pow

@Composable
fun PlanningScreen(
    state: PortfolioState,
    currency: String,
    plans: List<DcaPlan>,
    alerts: List<PriceAlert>,
    goals: List<FinancialGoal>,
    dividends: List<DividendEntry>,
    customAssets: List<Asset>,
    fearGreedIndex: Int,
    onAddGoal: (FinancialGoal) -> Unit,
    onDeleteGoal: (FinancialGoal) -> Unit,
    onAddDividend: (DividendEntry) -> Unit,
    onDeleteDividend: (DividendEntry) -> Unit,
    onImportTransactions: (List<Transaction>) -> Unit
) {
    var tab by remember { mutableStateOf("hoy") }
    val tabs = listOf(
        "hoy" to "Hoy",
        "nieve" to "Bola de Nieve ❄️",
        "fiscal" to "Fiscalidad 📑",
        "metas" to "Metas",
        "dividendos" to "Dividendos",
        "importar" to "Importar",
        "informe" to "Informe",
        "asistente" to "Asistente"
    )
    Column(Modifier.fillMaxSize().background(DarkBackground)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            tabs.forEach { (id, label) ->
                FilterChip(selected = tab == id, onClick = { tab = id }, label = { Text(label) })
            }
        }
        when (tab) {
            "hoy" -> TodayActionCenter(state, currency, plans, alerts, goals)
            "nieve" -> SnowballProjectionPanel(state, currency, plans)
            "fiscal" -> FiscalSummaryPanel(state, currency, dividends)
            "metas" -> GoalsPanel(state, currency, goals, onAddGoal, onDeleteGoal)
            "dividendos" -> DividendsPanel(currency, dividends, customAssets, onAddDividend, onDeleteDividend)
            "importar" -> CsvImportPanel(customAssets, onImportTransactions)
            "informe" -> MonthlyReportPanel(state, currency, dividends, goals)
            else -> AiAdvisorScreen(state, currency, fearGreedIndex)
        }
    }
}

@Composable
private fun TodayActionCenter(
    state: PortfolioState,
    currency: String,
    plans: List<DcaPlan>,
    alerts: List<PriceAlert>,
    goals: List<FinancialGoal>
) {
    val target = IDEAL_PORTFOLIOS["equilibrado"].orEmpty()
    val largestDrift = ASSET_CATEGORIES.maxByOrNull { category ->
        kotlin.math.abs((state.categoriesPercent[category.id] ?: 0.0) - (target[category.id] ?: 0.0))
    }
    val actions = buildList {
        if (plans.isNotEmpty()) add("Revisa ${plans.size} aportación${if (plans.size == 1) "" else "es"} DCA programada${if (plans.size == 1) "" else "s"}.")
        val drift = largestDrift?.let { kotlin.math.abs((state.categoriesPercent[it.id] ?: 0.0) - (target[it.id] ?: 0.0)) } ?: 0.0
        if (drift >= 5.0) add("${largestDrift?.name} está desviada ${String.format(Locale.US, "%.1f", drift)} puntos de la referencia. Revisa el rebalanceo.")
        val triggered = alerts.count { it.triggered }
        if (triggered > 0) add("Tienes $triggered alerta${if (triggered == 1) "" else "s"} de precio alcanzada${if (triggered == 1) "" else "s"}.")
        if (goals.isEmpty()) add("Crea una meta para convertir tu cartera en un plan con fecha y aportación.")
        if (state.positions.isEmpty()) add("Registra tu primera posición o importa operaciones desde CSV.")
    }
    androidx.compose.foundation.lazy.LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { ScreenIntro("Qué hacer hoy", "Prioridades concretas basadas en tu cartera; no son recomendaciones de compra.") }
        item {
            MetricCard("Patrimonio actual", formatCurrency(state.totalCurrentValue, currency), if (state.totalPL >= 0) ColorProfit else ColorLoss)
        }
        if (actions.isEmpty()) item { InfoCard("Todo al día", "No hay acciones pendientes importantes.", positive = true) }
        items(actions.size) { index -> InfoCard("Acción ${index + 1}", actions[index], positive = false) }
        item { DataMethodologyNotice() }
        item { Spacer(Modifier.height(28.dp)) }
    }
}

@Composable
private fun GoalsPanel(
    state: PortfolioState,
    currency: String,
    goals: List<FinancialGoal>,
    onAddGoal: (FinancialGoal) -> Unit,
    onDeleteGoal: (FinancialGoal) -> Unit
) {
    var showDialog by remember { mutableStateOf(false) }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenIntro("Metas financieras", "Define cuánto necesitas, para cuándo y qué aportación planeas realizar.") }
        item { Button(onClick = { showDialog = true }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Nueva meta") } }
        if (goals.isEmpty()) item { InfoCard("Todavía no hay metas", "Ejemplos: fondo de emergencia, vivienda, estudios o jubilación.", true) }
        items(goals.size) { index ->
            val goal = goals[index]
            val available = goal.linkedCategory?.let { state.rawCategories[it] } ?: state.totalCurrentValue
            val progress = if (goal.targetAmount > 0) (available / goal.targetAmount).coerceIn(0.0, 1.0) else 0.0
            val months = monthsUntil(goal.targetDate)
            val monthlyNeeded = requiredMonthlyContribution(available, goal.targetAmount, months, 0.05)
            val probability = estimateGoalProbability(available, goal.monthlyContribution, goal.targetAmount, months)
            Card(colors = CardDefaults.cardColors(containerColor = DarkSurface), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(goal.name, color = TextPrimary, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { onDeleteGoal(goal) }) { Text("Eliminar", color = ColorLoss) }
                    }
                    LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth())
                    Text("${formatCurrency(available, currency)} de ${formatCurrency(goal.targetAmount, currency)}", color = TextSecondary, fontSize = 12.sp)
                    Text("Fecha: ${goal.targetDate} · Faltan $months meses", color = TextSecondary, fontSize = 11.sp)
                    Text("Aportación estimada necesaria: ${formatCurrency(monthlyNeeded, currency)}/mes", color = PrimaryBlue, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("Plan registrado: ${formatCurrency(goal.monthlyContribution, currency)}/mes · supuesto anual 5%", color = TextMuted, fontSize = 10.sp)
                    Text("Probabilidad simulada de cumplimiento: ${String.format(Locale.US, "%.0f%%", probability * 100)}", color = if (probability >= 0.7) ColorProfit else ColorWarning, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
    if (showDialog) GoalDialog(onDismiss = { showDialog = false }) { onAddGoal(it); showDialog = false }
}

@Composable
private fun GoalDialog(onDismiss: () -> Unit, onSave: (FinancialGoal) -> Unit) {
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var monthly by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Card(colors = CardDefaults.cardColors(containerColor = DarkSurface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Nueva meta", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                SimpleField(name, { name = it }, "Nombre")
                SimpleField(amount, { amount = it }, "Monto objetivo", true)
                SimpleField(date, { date = it }, "Fecha DD-MM-AAAA")
                SimpleField(monthly, { monthly = it }, "Aportación mensual", true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancelar") }
                    Button(onClick = {
                        onSave(FinancialGoal(System.currentTimeMillis().toString(), name.trim(), amount.toDoubleOrNull() ?: 0.0, date, monthly.toDoubleOrNull() ?: 0.0, null, today()))
                    }, enabled = name.isNotBlank() && (amount.toDoubleOrNull() ?: 0.0) > 0 && monthsUntil(date) > 0) { Text("Guardar") }
                }
            }
        }
    }
}

@Composable
private fun DividendsPanel(
    currency: String,
    dividends: List<DividendEntry>,
    customAssets: List<Asset>,
    onAddDividend: (DividendEntry) -> Unit,
    onDeleteDividend: (DividendEntry) -> Unit
) {
    var showDialog by remember { mutableStateOf(false) }
    val assets = ASSETS_DB + customAssets
    val net = dividends.sumOf(::dividendNetUsd)
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenIntro("Dividendos", "Registra ingresos reales, retenciones y reinversiones.") }
        item { MetricCard("Ingreso neto acumulado", formatCurrency(net, currency), ColorProfit) }
        item { Button(onClick = { showDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("Registrar dividendo") } }
        if (dividends.isEmpty()) item { InfoCard("Sin dividendos registrados", "Los dividendos se separan de la variación del precio para medir mejor el retorno.", true) }
        items(dividends.size) { index ->
            val entry = dividends.sortedByDescending { it.date }[index]
            val asset = assets.find { it.id == entry.assetId }
            Card(colors = CardDefaults.cardColors(containerColor = DarkSurface)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column { Text(asset?.ticker ?: entry.assetId, color = TextPrimary, fontWeight = FontWeight.Bold); Text("${entry.date} · Retención ${formatCurrency(entry.withholdingTax, currency)}", color = TextSecondary, fontSize = 11.sp) }
                    Column(horizontalAlignment = Alignment.End) { Text(formatCurrency(dividendNetUsd(entry), currency), color = ColorProfit, fontWeight = FontWeight.Bold); TextButton(onClick = { onDeleteDividend(entry) }) { Text("Eliminar", color = ColorLoss, fontSize = 10.sp) } }
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
    if (showDialog) DividendDialog(assets, currency, { showDialog = false }) { onAddDividend(it); showDialog = false }
}

@Composable
private fun DividendDialog(assets: List<Asset>, currency: String, onDismiss: () -> Unit, onSave: (DividendEntry) -> Unit) {
    var selected by remember { mutableStateOf(assets.firstOrNull()) }
    var amount by remember { mutableStateOf("") }
    var tax by remember { mutableStateOf("0") }
    var ticker by remember { mutableStateOf(selected?.ticker.orEmpty()) }
    Dialog(onDismissRequest = onDismiss) {
        Card(colors = CardDefaults.cardColors(containerColor = DarkSurface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Registrar dividendo", color = TextPrimary, fontWeight = FontWeight.Bold)
                SimpleField(ticker, { value -> ticker = value.uppercase(); selected = assets.find { it.ticker.equals(ticker, true) } }, "Ticker")
                SimpleField(amount, { amount = it }, "Importe bruto", true)
                SimpleField(tax, { tax = it }, "Retención", true)
                Text("Introduce los importes en $currency; ZenVest los normaliza internamente a USD.", color = TextMuted, fontSize = 10.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancelar") }
                    Button(onClick = { selected?.let {
                        onSave(DividendEntry(
                            System.currentTimeMillis().toString(), it.id,
                            FxRateStore.current.toUsd(amount.toDouble(), currency),
                            FxRateStore.current.toUsd(tax.toDoubleOrNull() ?: 0.0, currency),
                            "USD", today()
                        ))
                    } }, enabled = selected != null && (amount.toDoubleOrNull() ?: 0.0) > 0) { Text("Guardar") }
                }
            }
        }
    }
}

@Composable
private fun CsvImportPanel(customAssets: List<Asset>, onImport: (List<Transaction>) -> Unit) {
    val context = LocalContext.current
    var preview by remember { mutableStateOf<BrokerImportResult?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.openInputStream(uri)?.use { stream -> stream.bufferedReader().use {
            it.readText().also { text -> require(text.length <= 10_000_000) { "CSV demasiado grande" } }
        } }.orEmpty() }
            .onSuccess { preview = parseBrokerCsv(it, ASSETS_DB + customAssets) }
            .onFailure { Toast.makeText(context, "No se pudo leer el CSV", Toast.LENGTH_SHORT).show() }
    }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenIntro("Importar operaciones", "Formato universal CSV con vista previa y validación antes de modificar la cartera.") }
        item { InfoCard("Columnas", "date,ticker,type,units,price,broker,fees\nFecha DD-MM-AAAA; type acepta buy/sell o compra/venta.", true) }
        item { Button(onClick = { launcher.launch("text/*") }, modifier = Modifier.fillMaxWidth()) { Text("Seleccionar CSV") } }
        preview?.let { result ->
            item { MetricCard("Operaciones válidas", result.transactions.size.toString(), if (result.transactions.isNotEmpty()) ColorProfit else ColorLoss) }
            if (result.issues.isNotEmpty()) item { InfoCard("${result.issues.size} incidencias", result.issues.take(5).joinToString("\n") { "Fila ${it.row}: ${it.message}" }, false) }
            if (result.transactions.isNotEmpty()) item {
                Button(onClick = { onImport(result.transactions); preview = null; Toast.makeText(context, "Operaciones importadas", Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) { Text("Confirmar importación") }
            }
        }
    }
}

@Composable
private fun MonthlyReportPanel(state: PortfolioState, currency: String, dividends: List<DividendEntry>, goals: List<FinancialGoal>) {
    val context = LocalContext.current
    val securityPrefs = remember { context.getSharedPreferences("zenvest_security", android.content.Context.MODE_PRIVATE) }
    var biometricLock by remember { mutableStateOf(securityPrefs.getBoolean("biometric_lock", false)) }
    val biometricAvailable = remember {
        runCatching {
            val manager = androidx.biometric.BiometricManager.from(context)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                manager.canAuthenticate(
                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
            } else {
                val keyguard = context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
                keyguard.isDeviceSecure || manager.canAuthenticate(
                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
                ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
            }
        }.getOrDefault(false)
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.bufferedWriter().use { it.write(buildPortfolioCsv(state, dividends)) }
            }
        }.onFailure { Toast.makeText(context, "No se pudo exportar el CSV", Toast.LENGTH_SHORT).show() }
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.openOutputStream(uri)?.use { writePortfolioPdf(it, state, currency, dividends) } }
            .onFailure { Toast.makeText(context, "No se pudo exportar el PDF", Toast.LENGTH_SHORT).show() }
    }
    val dividendNet = dividends.sumOf(::dividendNetUsd)
    val risk = remember(state.positions, state.totalCurrentValue) { calculatePortfolioRisk(state.positions, state.totalCurrentValue) }
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenIntro("Informe de cartera", "Resumen explicable de patrimonio, rendimiento, ingresos y riesgo.") }
        item { MetricCard("Patrimonio", formatCurrency(state.totalCurrentValue, currency), PrimaryBlue) }
        item { MetricCard("Resultado no realizado", formatCurrency(state.totalPL, currency), if (state.totalPL >= 0) ColorProfit else ColorLoss) }
        item { MetricCard("Resultado realizado", formatCurrency(state.totalRealizedPL, currency), if (state.totalRealizedPL >= 0) ColorProfit else ColorLoss) }
        item { MetricCard("Dividendos netos", formatCurrency(dividendNet, currency), ColorProfit) }
        item { InfoCard("Diversificación", ASSET_CATEGORIES.joinToString("\n") { "${it.name}: ${String.format(Locale.US, "%.1f%%", state.categoriesPercent[it.id] ?: 0.0)}" }, true) }
        risk?.let { item { InfoCard("Riesgo histórico estimado", "Volatilidad anual: ${formatPercent(it.volatility)}\nMáxima caída: ${formatPercent(it.maxDrawdown)}\nPeor mes: ${formatPercent(it.worstMonth)}", false) } }
        item { InfoCard("Metas activas", "${goals.size} meta${if (goals.size == 1) "" else "s"} configurada${if (goals.size == 1) "" else "s"}.", true) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { csvLauncher.launch("zenvest-report-${reportDate()}.csv") }, modifier = Modifier.weight(1f)) { Text("Exportar CSV") }
                Button(onClick = { pdfLauncher.launch("zenvest-report-${reportDate()}.pdf") }, modifier = Modifier.weight(1f)) { Text("Exportar PDF") }
            }
        }
        item { DataMethodologyNotice() }
        item {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = DarkSurface)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Bloqueo biométrico", color = TextPrimary, fontWeight = FontWeight.Bold)
                        Text(if (biometricAvailable) "Se solicitará al abrir la app." else "No está disponible en este dispositivo.", color = TextSecondary, fontSize = 11.sp)
                    }
                    Switch(
                        checked = biometricLock,
                        enabled = biometricAvailable,
                        onCheckedChange = {
                            biometricLock = it
                            securityPrefs.edit().putBoolean("biometric_lock", it).apply()
                        }
                    )
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
}

@Composable private fun ScreenIntro(title: String, subtitle: String) = Column { Text(title, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold); Text(subtitle, color = TextSecondary, fontSize = 13.sp) }

@Composable private fun MetricCard(label: String, value: String, color: Color) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = DarkSurface), shape = RoundedCornerShape(16.dp)) { Column(Modifier.padding(16.dp)) { Text(label.uppercase(), color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold); Text(value, color = color, fontSize = 22.sp, fontWeight = FontWeight.Black) } }

@Composable private fun InfoCard(title: String, body: String, positive: Boolean) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = DarkSurface), shape = RoundedCornerShape(16.dp)) { Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Icon(if (positive) Icons.Default.CheckCircle else Icons.Default.Warning, null, tint = if (positive) ColorProfit else ColorWarning); Column { Text(title, color = TextPrimary, fontWeight = FontWeight.Bold); Text(body, color = TextSecondary, fontSize = 12.sp, lineHeight = 17.sp) } } }

@Composable private fun DataMethodologyNotice() = InfoCard("Transparencia de datos", "Las cotizaciones pueden estar retrasadas. Las proyecciones y escenarios son estimaciones, no garantías ni recomendaciones personalizadas.", false)

@Composable private fun SimpleField(value: String, onChange: (String) -> Unit, label: String, numeric: Boolean = false) = OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text), modifier = Modifier.fillMaxWidth())

private fun today(): String = SimpleDateFormat("dd-MM-yyyy", Locale.US).format(java.util.Date())

internal fun monthsUntil(date: String, now: Long = System.currentTimeMillis()): Int = runCatching {
    val target = SimpleDateFormat("dd-MM-yyyy", Locale.US).apply { isLenient = false }.parse(date)!!.time
    ceil((target - now).coerceAtLeast(0L) / (30.4375 * 24 * 60 * 60 * 1000)).toInt()
}.getOrDefault(0)

internal fun requiredMonthlyContribution(current: Double, target: Double, months: Int, annualRate: Double): Double {
    if (months <= 0 || target <= current) return 0.0
    val monthlyRate = (1.0 + annualRate).pow(1.0 / 12.0) - 1.0
    val futureCurrent = current * (1.0 + monthlyRate).pow(months)
    val gap = (target - futureCurrent).coerceAtLeast(0.0)
    return if (monthlyRate == 0.0) gap / months else gap * monthlyRate / ((1.0 + monthlyRate).pow(months) - 1.0)
}

internal fun estimateGoalProbability(
    current: Double,
    monthlyContribution: Double,
    target: Double,
    months: Int,
    simulations: Int = 600
): Double {
    if (target <= current) return 1.0
    if (months <= 0 || simulations <= 0) return 0.0
    val random = java.util.Random(9_271L)
    var successes = 0
    repeat(simulations) {
        var value = current
        repeat(months) {
            // Educational balanced-portfolio assumption: 5% mean, 12% annual volatility.
            val monthlyReturn = 0.05 / 12.0 + random.nextGaussian() * (0.12 / kotlin.math.sqrt(12.0))
            value = (value * (1.0 + monthlyReturn)).coerceAtLeast(0.0) + monthlyContribution
        }
        if (value >= target) successes++
    }
    return successes.toDouble() / simulations
}

private fun reportDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())

private fun dividendNetUsd(entry: DividendEntry): Double =
    FxRateStore.current.toUsd(entry.grossAmount - entry.withholdingTax, entry.currency)

internal fun buildPortfolioCsv(state: PortfolioState, dividends: List<DividendEntry>): String = buildString {
    appendLine("section,asset,ticker,units,cost_basis,current_value,profit_loss")
    state.positions.forEach { position ->
        appendLine("position,\"${position.asset.name.replace("\"", "\"\"")}\",${position.asset.ticker},${position.units},${position.totalCost},${position.currentValue},${position.pl}")
    }
    dividends.forEach { dividend ->
        appendLine("dividend,${dividend.assetId},,0,${dividend.grossAmount},${dividendNetUsd(dividend)},${-dividend.withholdingTax}")
    }
}

private fun writePortfolioPdf(
    output: java.io.OutputStream,
    state: PortfolioState,
    currency: String,
    dividends: List<DividendEntry>
) {
    val document = android.graphics.pdf.PdfDocument()
    val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create()
    val page = document.startPage(pageInfo)
    val canvas = page.canvas
    val title = android.graphics.Paint().apply { textSize = 24f; isFakeBoldText = true; color = android.graphics.Color.rgb(20, 30, 45) }
    val body = android.graphics.Paint().apply { textSize = 12f; color = android.graphics.Color.DKGRAY }
    canvas.drawText("ZenVest · Informe de cartera", 42f, 55f, title)
    canvas.drawText("Generado: ${reportDate()}", 42f, 78f, body)
    canvas.drawText("Patrimonio: ${formatCurrency(state.totalCurrentValue, currency)}", 42f, 115f, body)
    canvas.drawText("Invertido: ${formatCurrency(state.totalInvested, currency)}", 42f, 137f, body)
    canvas.drawText("P&L no realizado: ${formatCurrency(state.totalPL, currency)}", 42f, 159f, body)
    canvas.drawText("P&L realizado: ${formatCurrency(state.totalRealizedPL, currency)}", 42f, 181f, body)
    canvas.drawText("Dividendos netos: ${formatCurrency(dividends.sumOf(::dividendNetUsd), currency)}", 42f, 203f, body)
    canvas.drawText("Posiciones", 42f, 245f, title.apply { textSize = 17f })
    var y = 275f
    state.positions.take(20).forEach { position ->
        canvas.drawText("${position.asset.ticker} · ${formatCurrency(position.currentValue, currency)} · P&L ${formatCurrency(position.pl, currency)}", 42f, y, body)
        y += 20f
    }
    canvas.drawText("Cotizaciones pueden estar retrasadas. Proyecciones y escenarios no son garantías.", 42f, 810f, body.apply { textSize = 9f })
    document.finishPage(page)
    document.writeTo(output)
    document.close()
}

@Composable
internal fun SnowballProjectionPanel(
    state: PortfolioState,
    currency: String,
    plans: List<DcaPlan>
) {
    val defaultInitial = remember(state.totalCurrentValue) {
        if (state.totalCurrentValue > 0) String.format(Locale.US, "%.0f", state.totalCurrentValue) else "1000"
    }
    val defaultMonthly = remember(plans) {
        val sum = plans.sumOf { it.amount }
        if (sum > 0) String.format(Locale.US, "%.0f", sum) else "250"
    }
    val defaultRate = remember(state.annualReturn) {
        val ratePct = state.annualReturn * 100.0
        if (ratePct in 1.0..40.0) String.format(Locale.US, "%.1f", ratePct) else "8.0"
    }

    var initialCapitalStr by remember { mutableStateOf(defaultInitial) }
    var monthlyContribStr by remember { mutableStateOf(defaultMonthly) }
    var annualRateStr by remember { mutableStateOf(defaultRate) }
    var selectedYears by remember { mutableIntStateOf(15) }

    val initial = initialCapitalStr.toDoubleOrNull() ?: 0.0
    val monthly = monthlyContribStr.toDoubleOrNull() ?: 0.0
    val rate = (annualRateStr.toDoubleOrNull() ?: 8.0) / 100.0

    val projection = remember(initial, monthly, rate, selectedYears) {
        projectCompoundInterest(initial, monthly, rate, selectedYears)
    }

    val finalBalance = projection.lastOrNull()?.totalBalance ?: 0.0
    val totalContributed = projection.lastOrNull()?.totalContributed ?: 0.0
    val totalInterest = projection.lastOrNull()?.totalInterest ?: 0.0
    val multiplier = if (totalContributed > 0) finalBalance / totalContributed else 1.0
    val interestPercent = if (finalBalance > 0) (totalInterest / finalBalance) * 100.0 else 0.0

    // Find the inflection year where annual interest > annual contributions
    val annualContribution = monthly * 12.0
    val inflectionYear = projection.firstOrNull { yearData ->
        val prevBalance = if (yearData.year == 1) initial else projection[yearData.year - 2].totalBalance
        val interestThisYear = yearData.totalBalance - prevBalance - annualContribution
        interestThisYear > annualContribution && annualContribution > 0
    }?.year

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, DarkBorder)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("❄️", fontSize = 24.sp, modifier = Modifier.padding(end = 8.dp))
                        Column {
                            Text("Calculadora Bola de Nieve", fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 17.sp)
                            Text("Poder del interés compuesto a largo plazo", color = TextSecondary, fontSize = 12.sp)
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = initialCapitalStr,
                            onValueChange = { initialCapitalStr = it },
                            label = { Text("Capital inicial", fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = monthlyContribStr,
                            onValueChange = { monthlyContribStr = it },
                            label = { Text("Aporte/mes", fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = annualRateStr,
                            onValueChange = { annualRateStr = it },
                            label = { Text("Rentab. %", fontSize = 12.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(0.9f),
                            singleLine = true
                        )
                    }

                    Text("Horizonte temporal (años):", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(5, 10, 15, 20, 25, 30).forEach { years ->
                            FilterChip(
                                selected = selectedYears == years,
                                onClick = { selectedYears = years },
                                label = { Text("$years años") }
                            )
                        }
                    }
                }
            }
        }

        // Summary cards
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.5f))
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Patrimonio Proyectado", fontSize = 11.sp, color = TextSecondary)
                        Spacer(Modifier.height(4.dp))
                        Text(formatCurrency(finalBalance, currency), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = PrimaryBlue)
                        Spacer(Modifier.height(4.dp))
                        Text("${String.format(Locale.US, "%.1fx", multiplier)} el capital aportado", fontSize = 11.sp, color = TextMuted)
                    }
                }
                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ColorProfit.copy(alpha = 0.5f))
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Intereses Ganados", fontSize = 11.sp, color = TextSecondary)
                        Spacer(Modifier.height(4.dp))
                        Text(formatCurrency(totalInterest, currency), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = ColorProfit)
                        Spacer(Modifier.height(4.dp))
                        Text("${String.format(Locale.US, "%.1f%%", interestPercent)} del total final", fontSize = 11.sp, color = ColorProfit)
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DarkBorder)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Total Aportado", fontSize = 11.sp, color = TextSecondary)
                        Spacer(Modifier.height(2.dp))
                        Text(formatCurrency(totalContributed, currency), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                    }
                }
                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DarkBorder)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Ahorro Acumulado", fontSize = 11.sp, color = TextSecondary)
                        Spacer(Modifier.height(2.dp))
                        Text(formatCurrency(monthly * 12.0 * selectedYears, currency), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                    }
                }
            }
        }

        // Inflection point banner
        if (inflectionYear != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = DarkSurfaceVariant),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentPurple.copy(alpha = 0.6f))
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("🚀", fontSize = 24.sp, modifier = Modifier.padding(end = 10.dp))
                        Column {
                            Text("Punto de Inflexión: Año $inflectionYear", fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 14.sp)
                            Text(
                                "A partir de este año, los intereses que genera tu dinero superarán tu aportación anual (${formatCurrency(annualContribution, currency)}/año). ¡Tu patrimonio trabaja más que tu esfuerzo!",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }

        // Progression milestone table
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DarkBorder)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Evolución Año a Año", fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 14.sp)

                    projection.forEach { p ->
                        if (p.year == 1 || p.year % 5 == 0 || p.year == selectedYears) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Año ${p.year}", fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 13.sp)
                                    Text(formatCurrency(p.totalBalance, currency), fontWeight = FontWeight.Bold, color = PrimaryBlue, fontSize = 13.sp)
                                }
                                Spacer(Modifier.height(4.dp))
                                val contribRatio = if (p.totalBalance > 0) (p.totalContributed / p.totalBalance).toFloat().coerceIn(0f, 1f) else 1f
                                val interestRatio = (1f - contribRatio).coerceIn(0f, 1f)

                                Row(
                                    Modifier.fillMaxWidth().height(8.dp).background(DarkSurfaceVariant, RoundedCornerShape(4.dp))
                                ) {
                                    if (contribRatio > 0f) {
                                        Box(
                                            Modifier.fillMaxHeight().weight(contribRatio.coerceAtLeast(0.01f)).background(PrimaryIndigo, RoundedCornerShape(4.dp))
                                        )
                                    }
                                    if (interestRatio > 0f) {
                                        Box(
                                            Modifier.fillMaxHeight().weight(interestRatio.coerceAtLeast(0.01f)).background(ColorProfit, RoundedCornerShape(4.dp))
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Aportado: ${formatCurrency(p.totalContributed, currency)}", fontSize = 10.sp, color = TextSecondary)
                                    Text("Intereses: +${formatCurrency(p.totalInterest, currency)}", fontSize = 10.sp, color = ColorProfit)
                                }
                            }
                            if (p.year != selectedYears) {
                                HorizontalDivider(color = DarkBorder.copy(alpha = 0.5f), thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
internal fun FiscalSummaryPanel(
    state: PortfolioState,
    currency: String,
    dividends: List<DividendEntry>
) {
    // Collect all available years
    val years = remember(state.realizedSales, dividends) {
        val ySet = mutableSetOf<String>()
        val currentYear = SimpleDateFormat("yyyy", Locale.US).format(java.util.Date())
        ySet.add(currentYear)
        state.realizedSales.forEach { sale ->
            val y = sale.date.takeLast(4).takeIf { it.length == 4 && it.all { c -> c.isDigit() } }
                ?: sale.date.take(4).takeIf { it.length == 4 && it.all { c -> c.isDigit() } }
            if (y != null) ySet.add(y)
        }
        dividends.forEach { div ->
            val y = div.date.takeLast(4).takeIf { it.length == 4 && it.all { c -> c.isDigit() } }
                ?: div.date.take(4).takeIf { it.length == 4 && it.all { c -> c.isDigit() } }
            if (y != null) ySet.add(y)
        }
        listOf("Todos") + ySet.sortedDescending()
    }

    var selectedYear by remember { mutableStateOf(years.firstOrNull { it != "Todos" } ?: "Todos") }

    val filteredSales = remember(state.realizedSales, selectedYear) {
        if (selectedYear == "Todos") state.realizedSales
        else state.realizedSales.filter { sale -> sale.date.contains(selectedYear) }
    }

    val filteredDividends = remember(dividends, selectedYear) {
        if (selectedYear == "Todos") dividends
        else dividends.filter { div -> div.date.contains(selectedYear) }
    }

    val gains = filteredSales.filter { it.realizedPL > 0 }.sumOf { it.realizedPL }
    val losses = filteredSales.filter { it.realizedPL < 0 }.sumOf { it.realizedPL }
    val netRealizedPL = gains + losses

    val grossDividends = filteredDividends.sumOf { FxRateStore.current.toUsd(it.grossAmount, it.currency) }
    val withholdingTax = filteredDividends.sumOf { FxRateStore.current.toUsd(it.withholdingTax, it.currency) }
    val netDividends = grossDividends - withholdingTax

    val totalTaxableBase = (netRealizedPL + netDividends).coerceAtLeast(0.0)

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, DarkBorder)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("📑", fontSize = 24.sp, modifier = Modifier.padding(end = 8.dp))
                        Column {
                            Text("Resumen Fiscal y Rendimiento", fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 17.sp)
                            Text("Control anual para declaración de rentas y plusvalías", color = TextSecondary, fontSize = 12.sp)
                        }
                    }

                    Text("Ejercicio fiscal:", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        years.forEach { y ->
                            FilterChip(
                                selected = selectedYear == y,
                                onClick = { selectedYear = y },
                                label = { Text(if (y == "Todos") "Histórico global" else "Año $y") }
                            )
                        }
                    }
                }
            }
        }

        // Main Fiscal Metric Cards
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (netRealizedPL >= 0) ColorProfit.copy(alpha = 0.5f) else ColorLoss.copy(alpha = 0.5f)
                    )
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Ganancias Patrimoniales", fontSize = 11.sp, color = TextSecondary)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            formatCurrency(netRealizedPL, currency),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = if (netRealizedPL >= 0) ColorProfit else ColorLoss
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "+${formatCurrency(gains, currency)} / -${formatCurrency(kotlin.math.abs(losses), currency)}",
                            fontSize = 10.sp,
                            color = TextMuted
                        )
                    }
                }

                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.5f))
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Capital Mobiliario (Div.)", fontSize = 11.sp, color = TextSecondary)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            formatCurrency(netDividends, currency),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = PrimaryBlue
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Bruto: ${formatCurrency(grossDividends, currency)} (Ret. ${formatCurrency(withholdingTax, currency)})",
                            fontSize = 10.sp,
                            color = TextMuted
                        )
                    }
                }
            }
        }

        // Unrealized vs Taxable Base
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DarkBorder)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Base Imponible Est.", fontSize = 11.sp, color = TextSecondary)
                        Spacer(Modifier.height(4.dp))
                        Text(formatCurrency(totalTaxableBase, currency), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                        Spacer(Modifier.height(2.dp))
                        Text("Sujeto a gravamen del ahorro", fontSize = 10.sp, color = TextMuted)
                    }
                }

                Card(
                    Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AccentPurple.copy(alpha = 0.4f))
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Plusvalías Latentes ⏳", fontSize = 11.sp, color = AccentPurple)
                        Spacer(Modifier.height(4.dp))
                        Text(formatCurrency(state.totalPL, currency), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
                        Spacer(Modifier.height(2.dp))
                        Text("Diferimiento: no tributa sin vender", fontSize = 10.sp, color = TextMuted)
                    }
                }
            }
        }

        // Closed Sales in period
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DarkBorder)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Operaciones Cerradas (Ventas Realizadas: ${filteredSales.size})",
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        fontSize = 14.sp
                    )
                    if (filteredSales.isEmpty()) {
                        Text(
                            "No se registraron ventas en este periodo.",
                            color = TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        filteredSales.forEach { sale ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("${sale.asset.name} (${sale.asset.ticker})", fontWeight = FontWeight.SemiBold, color = TextPrimary, fontSize = 13.sp)
                                    Text(
                                        "${String.format(Locale.US, "%.2f", sale.units)} u. a ${formatCurrency(sale.sellPrice, currency)} · ${sale.date}",
                                        fontSize = 11.sp,
                                        color = TextSecondary
                                    )
                                }
                                Text(
                                    (if (sale.realizedPL >= 0) "+" else "") + formatCurrency(sale.realizedPL, currency),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = if (sale.realizedPL >= 0) ColorProfit else ColorLoss
                                )
                            }
                            HorizontalDivider(color = DarkBorder.copy(alpha = 0.4f), thickness = 0.5.dp)
                        }
                    }
                }
            }
        }

        // Dividends in period
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DarkBorder)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Cobros de Dividendos (${filteredDividends.size})",
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        fontSize = 14.sp
                    )
                    if (filteredDividends.isEmpty()) {
                        Text(
                            "No hay dividendos registrados en este periodo.",
                            color = TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        filteredDividends.forEach { div ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(div.assetId, fontWeight = FontWeight.SemiBold, color = TextPrimary, fontSize = 13.sp)
                                    Text(
                                        "Fecha: ${div.date} · Retención: ${formatCurrency(div.withholdingTax, div.currency)}",
                                        fontSize = 11.sp,
                                        color = TextSecondary
                                    )
                                }
                                Text(
                                    "+" + formatCurrency(div.grossAmount - div.withholdingTax, div.currency),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = PrimaryBlue
                                )
                            }
                            HorizontalDivider(color = DarkBorder.copy(alpha = 0.4f), thickness = 0.5.dp)
                        }
                    }
                }
            }
        }

        // Disclaimer
        item {
            Text(
                "Aviso informativo: ZenVest proporciona estos informes como herramienta de seguimiento y análisis patrimonial personal. No sustituye la asesoría tributaria profesional ni los datos fiscales oficiales de tu entidad bancaria o broker.",
                fontSize = 11.sp,
                color = TextMuted,
                lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
