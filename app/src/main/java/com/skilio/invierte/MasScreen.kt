package com.skilio.invierte

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.skilio.invierte.data.*
import com.skilio.invierte.ui.theme.*
import java.util.Locale
import org.json.JSONObject
import org.json.JSONArray

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MasScreen(
    state: PortfolioState,
    currency: String,
    transactions: List<Transaction>,
    plans: List<DcaPlan>,
    customAssets: List<Asset>,
    priceAlerts: List<PriceAlert>,
    newsList: List<NewsItem>,
    isRefreshingNews: Boolean,
    onRefreshNews: () -> Unit,
    onAddAlert: (PriceAlert) -> Unit,
    onDeleteAlert: (PriceAlert) -> Unit,
    onResetAlert: (PriceAlert) -> Unit,
    onAddTransaction: (Transaction) -> Unit,
    onImportState: (AppState) -> Unit,
    onExportState: () -> String
) {
    val context = LocalContext.current
    var activeSubtab by remember { mutableStateOf("alertas") }
    
    val subtabs = listOf(
        "alertas" to "Alertas 🔔",
        "vender" to "Vender 💰",
        "dca" to "DCA 📈",
        "noticias" to "Noticias 📰",
        "pnl" to "P&L Ventas 💵",
        "lotes" to "Lotes 🎯",
        "backup" to "Backup 💾"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(16.dp)
    ) {
        // Non-scrollable Tab Grid/Rows
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkSurface, RoundedCornerShape(12.dp))
                .padding(6.dp)
        ) {
            // Row 1
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    "alertas" to "Alertas 🔔",
                    "vender" to "Vender 💰",
                    "dca" to "DCA 📈",
                    "noticias" to "Noticias 📰"
                ).forEach { (tabId, label) ->
                    val isSelected = activeSubtab == tabId
                    Box(
                        modifier = Modifier
                            .weight(1.1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) PrimaryBlue else Color.Transparent)
                            .clickable { activeSubtab = tabId }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) Color.White else TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            // Row 2
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    "pnl" to "P&L Ventas 💵",
                    "lotes" to "Lotes 🎯",
                    "backup" to "Backup 💾"
                ).forEach { (tabId, label) ->
                    val isSelected = activeSubtab == tabId
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) PrimaryBlue else Color.Transparent)
                            .clickable { activeSubtab = tabId }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) Color.White else TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Subtab content with transition
        Box(modifier = Modifier.weight(1f)) {
            when (activeSubtab) {
                "alertas" -> AlertasSubtab(
                    priceAlerts = priceAlerts,
                    customAssets = customAssets,
                    onAddAlert = onAddAlert,
                    onDeleteAlert = onDeleteAlert,
                    onResetAlert = onResetAlert
                )
                "vender" -> VenderSubtab(
                    state = state,
                    currency = currency,
                    onAddTransaction = onAddTransaction
                )
                "dca" -> DcaSubtab(
                    state = state,
                    currency = currency,
                    customAssets = customAssets
                )
                "noticias" -> NoticiasSubtab(
                    newsList = newsList,
                    isRefreshing = isRefreshingNews,
                    portfolioTickers = state.positions.map { it.asset.ticker.uppercase() }.toSet(),
                    onRefresh = onRefreshNews
                )
                "pnl" -> PnlSubtab(
                    state = state,
                    currency = currency
                )
                "lotes" -> LotesSubtab(
                    state = state,
                    currency = currency,
                    transactions = transactions
                )
                "backup" -> BackupSubtab(
                    onImportState = onImportState,
                    onExportState = onExportState
                )
            }
        }
    }
}

// ==========================================
// --- SUBTAB: ALERTAS ---
// ==========================================
@Composable
fun AlertasSubtab(
    priceAlerts: List<PriceAlert>,
    customAssets: List<Asset>,
    onAddAlert: (PriceAlert) -> Unit,
    onDeleteAlert: (PriceAlert) -> Unit,
    onResetAlert: (PriceAlert) -> Unit
) {
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val allAssets = remember(customAssets) { ASSETS_DB + customAssets }
    
    var selectedAsset by remember { mutableStateOf(allAssets.firstOrNull()) }
    var condition by remember { mutableStateOf("above") }
    var targetPriceStr by remember { mutableStateOf("") }
    var showSearchDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                border = BorderStroke(1.dp, Brush.linearGradient(listOf(PrimaryBlue.copy(alpha = 0.5f), PrimaryIndigo.copy(alpha = 0.5f))))
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("NUEVA ALERTA DE PRECIO", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    // Asset Search Selector
                    Text("Activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { showSearchDialog = true; searchQuery = "" },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DarkBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(selectedAsset?.let { "${it.name} (${it.ticker})" } ?: "Seleccionar Activo")
                                Icon(Icons.Default.Search, contentDescription = null, tint = TextSecondary)
                            }
                        }
                    }

                    if (showSearchDialog) {
                        Dialog(onDismissRequest = { showSearchDialog = false }) {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(0.7f),
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                                border = BorderStroke(1.dp, DarkBorder)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(16.dp)
                                ) {
                                    Text(
                                        "Buscar Activo",
                                        color = TextPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))

                                    OutlinedTextField(
                                        value = searchQuery,
                                        onValueChange = { searchQuery = it },
                                        placeholder = { Text("Ej: Bitcoin, SOL, MSCI...", color = TextMuted) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = TextPrimary,
                                            unfocusedTextColor = TextPrimary,
                                            focusedBorderColor = PrimaryBlue,
                                            unfocusedBorderColor = DarkBorder,
                                            focusedContainerColor = DarkBackground,
                                            unfocusedContainerColor = DarkBackground
                                        )
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    val filteredAssets = remember(searchQuery, allAssets) {
                                        allAssets.filter {
                                            it.name.contains(searchQuery, ignoreCase = true) ||
                                            it.ticker.contains(searchQuery, ignoreCase = true)
                                        }
                                    }

                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(filteredAssets) { asset ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(DarkSurfaceVariant)
                                                    .clickable {
                                                        selectedAsset = asset
                                                        showSearchDialog = false
                                                    }
                                                    .padding(12.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(asset.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                                    Text(asset.ticker, color = TextSecondary, fontSize = 12.sp)
                                                }
                                                Text(
                                                    text = "$${String.format(Locale.GERMANY, "%,.2f", asset.price)}",
                                                    color = TextPrimary,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 14.sp
                                                )
                                            }
                                        }
                                        if (filteredAssets.isEmpty()) {
                                            item {
                                                Box(
                                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text("No se encontraron activos", color = TextMuted, fontSize = 13.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Condition selection
                    Text("Condición", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("above" to "Sube sobre (▲)", "below" to "Baja de (▼)").forEach { (condId, label) ->
                            val isSel = condition == condId
                            Button(
                                onClick = { condition = condId },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isSel) PrimaryIndigo else DarkSurfaceVariant,
                                    contentColor = if (isSel) Color.White else TextSecondary
                                )
                            ) {
                                Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Target Price field
                    Text("Precio Objetivo ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = targetPriceStr,
                        onValueChange = { targetPriceStr = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = PrimaryBlue,
                            unfocusedBorderColor = DarkBorder,
                            focusedContainerColor = DarkBackground,
                            unfocusedContainerColor = DarkBackground
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        placeholder = { Text("0.00", color = TextMuted) },
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = {
                            val asset = selectedAsset
                            val price = targetPriceStr.toDoubleOrNull()
                            if (asset == null) {
                                Toast.makeText(context, "Por favor, selecciona un activo", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (price == null || price <= 0) {
                                Toast.makeText(context, "Ingresa un precio objetivo válido", Toast.LENGTH_SHORT).show()
                                return@Button
                            }

                            val newAlert = PriceAlert(
                                id = System.currentTimeMillis().toString(),
                                assetId = asset.id,
                                condition = condition,
                                targetPrice = price,
                                triggered = false,
                                createdAt = java.text.SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.US).format(java.util.Date())
                            )
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                            onAddAlert(newAlert)
                            targetPriceStr = ""
                            Toast.makeText(context, "Alerta creada correctamente", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                    ) {
                        Text("Crear Alerta 🔔", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Text("ALERTAS CONFIGURADAS", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        }

        if (priceAlerts.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Box(modifier = Modifier.padding(24.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No tienes alertas activas.", color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
        } else {
            items(priceAlerts.sortedByDescending { it.createdAt }) { alert ->
                val asset = allAssets.find { it.id == alert.assetId }
                val ticker = asset?.ticker ?: "???"
                val color = getCategoryColor(asset?.category ?: "")
                val isAbove = alert.condition == "above"

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .background(color.copy(alpha = 0.15f), CircleShape)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(ticker, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isAbove) "Sube sobre (▲)" else "Baja de (▼)",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Precio Objetivo: $${String.format(Locale.GERMANY, "%,.2f", alert.targetPrice)}",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text("Creado: ${alert.createdAt}", color = TextMuted, fontSize = 10.sp)
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            if (alert.triggered) {
                                Box(
                                    modifier = Modifier
                                        .background(ColorWarning.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text("⚡ Disparada", color = ColorWarning, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .background(ColorProfit.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text("🟢 Activa", color = ColorProfit, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (alert.triggered) {
                                    IconButton(
                                        onClick = { onResetAlert(alert) },
                                        modifier = Modifier
                                            .size(28.dp)
                                            .background(PrimaryBlue.copy(alpha = 0.15f), CircleShape)
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Reactivar", tint = PrimaryBlue, modifier = Modifier.size(14.dp))
                                    }
                                }
                                IconButton(
                                    onClick = { onDeleteAlert(alert) },
                                    modifier = Modifier
                                        .size(28.dp)
                                        .background(ColorLoss.copy(alpha = 0.15f), CircleShape)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Eliminar", tint = ColorLoss, modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// --- SUBTAB: VENDER ---
// ==========================================
@Composable
fun VenderSubtab(
    state: PortfolioState,
    currency: String,
    onAddTransaction: (Transaction) -> Unit
) {
    val context = LocalContext.current
    val heldPositions = remember(state.positions) { state.positions.filter { it.units > 0.0001 } }
    
    var selectedPosition by remember { mutableStateOf(heldPositions.firstOrNull()) }
    var sellPriceStr by remember { mutableStateOf("") }
    var sellPercentStr by remember { mutableStateOf("100") }
    var sellQuantityStr by remember { mutableStateOf("") }
    var dropdownExpanded by remember { mutableStateOf(false) }

    // Auto-update sellPriceStr when position changes
    LaunchedEffect(selectedPosition) {
        selectedPosition?.let { pos ->
            val ticker = pos.asset.ticker
            sellPriceStr = String.format(Locale.US, "%.2f", pos.asset.price)
        }
    }

    val sellPrice = sellPriceStr.toDoubleOrNull() ?: 0.0
    val sellPercent = sellPercentStr.toDoubleOrNull() ?: 100.0
    
    val availableQty = selectedPosition?.units ?: 0.0
    val sellQty = if (sellQuantityStr.isNotEmpty()) {
        sellQuantityStr.toDoubleOrNull() ?: 0.0
    } else {
        (availableQty * sellPercent) / 100.0
    }

    val totalWithdraw = sellQty * sellPrice
    val avgCostBasisPrice = selectedPosition?.avgPrice ?: 0.0
    val costBasis = avgCostBasisPrice * sellQty
    val simulatedPnL = totalWithdraw - costBasis
    val simulatedROI = if (costBasis > 0.0) (simulatedPnL / costBasis) * 100.0 else 0.0
    val remainingQty = (availableQty - sellQty).coerceAtLeast(0.0)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (heldPositions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Box(modifier = Modifier.padding(24.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No posees activos en cartera para vender.", color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
            return@LazyColumn
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("SIMULADOR DE VENTA", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    // Asset dropdown selection
                    Text("Activo a vender", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { dropdownExpanded = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DarkBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(selectedPosition?.let { "${it.asset.name} (${it.asset.ticker})" } ?: "Seleccionar Posición")
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                            }
                        }
                        DropdownMenu(
                            expanded = dropdownExpanded,
                            onDismissRequest = { dropdownExpanded = false },
                            modifier = Modifier
                                .fillMaxWidth(0.9f)
                                .background(DarkSurfaceVariant)
                        ) {
                            heldPositions.forEach { pos ->
                                DropdownMenuItem(
                                    text = { Text("${pos.asset.name} (${pos.asset.ticker})", color = TextPrimary) },
                                    onClick = {
                                        selectedPosition = pos
                                        dropdownExpanded = false
                                        sellQuantityStr = ""
                                        sellPercentStr = "100"
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Simulated Sell Price & Percentage Grid
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Precio Venta ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = sellPriceStr,
                                onValueChange = {
                                    sellPriceStr = it
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = PrimaryBlue,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Porcentaje (%)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = sellPercentStr,
                                onValueChange = {
                                    sellPercentStr = it
                                    sellQuantityStr = "" // clear custom quantity to use percentage
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = PrimaryBlue,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Or Custom Quantity field
                    Text("O ingresar cantidad exacta", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = sellQuantityStr,
                        onValueChange = {
                            sellQuantityStr = it
                            if (it.isNotEmpty()) {
                                val customQty = it.toDoubleOrNull() ?: 0.0
                                val pct = if (availableQty > 0) (customQty / availableQty) * 100.0 else 0.0
                                sellPercentStr = String.format(Locale.US, "%.1f", pct)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = PrimaryBlue,
                            unfocusedBorderColor = DarkBorder,
                            focusedContainerColor = DarkBackground,
                            unfocusedContainerColor = DarkBackground
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        placeholder = { Text("0.000000", color = TextMuted) },
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Sell Summary Box
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = DarkBackground),
                        border = BorderStroke(1.dp, DarkBorder)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Disponible:", color = TextSecondary, fontSize = 11.sp)
                                Text(
                                    text = "${String.format(Locale.GERMANY, "%,.6f", availableQty)} ${selectedPosition?.asset?.ticker ?: ""}",
                                    color = TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("A vender:", color = TextSecondary, fontSize = 11.sp)
                                Text(
                                    text = "${String.format(Locale.GERMANY, "%,.6f", sellQty)} ${selectedPosition?.asset?.ticker ?: ""}",
                                    color = TextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Divider(modifier = Modifier.padding(vertical = 8.dp), color = DarkBorder)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Retiro Total:", color = TextSecondary, fontSize = 12.sp)
                                Text(
                                    text = formatCurrency(totalWithdraw, currency),
                                    color = ColorProfit,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Ganancia/Pérdida:", color = TextSecondary, fontSize = 12.sp)
                                val pnlColor = if (simulatedPnL >= 0.0) ColorProfit else ColorLoss
                                val sign = if (simulatedPnL >= 0.0) "+" else ""
                                Text(
                                    text = "$sign${formatCurrency(simulatedPnL, currency)} ($sign${String.format(Locale.GERMANY, "%,.1f", simulatedROI)}%)",
                                    color = pnlColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Quedará:", color = TextSecondary, fontSize = 11.sp)
                                Text(
                                    text = "${String.format(Locale.GERMANY, "%,.6f", remainingQty)} ${selectedPosition?.asset?.ticker ?: ""}",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = {
                            val pos = selectedPosition
                            if (pos == null) return@Button
                            if (sellQty <= 0.0 || sellQty > availableQty) {
                                Toast.makeText(context, "Cantidad de venta inválida", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            if (sellPrice <= 0.0) {
                                Toast.makeText(context, "Precio de venta inválido", Toast.LENGTH_SHORT).show()
                                return@Button
                            }

                            val newTx = Transaction(
                                id = System.currentTimeMillis().toString(),
                                assetId = pos.asset.id,
                                type = "sell",
                                amount = totalWithdraw,
                                units = sellQty,
                                price = sellPrice,
                                source = "Simulador",
                                broker = "Simulador",
                                date = java.text.SimpleDateFormat("dd-MM-yyyy", Locale.US).format(java.util.Date())
                            )
                            onAddTransaction(newTx)
                            Toast.makeText(context, "Venta registrada con éxito", Toast.LENGTH_SHORT).show()

                            // Reset state or update
                            sellQuantityStr = ""
                            sellPercentStr = "100"
                            selectedPosition = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ColorWarning)
                    ) {
                        Text("Registrar Venta 💰", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}

// ==========================================
// --- SUBTAB: DCA (PLANNER & AVERAGE) ---
// ==========================================
@Composable
fun DcaSubtab(
    state: PortfolioState,
    currency: String,
    customAssets: List<Asset>
) {
    val allAssets = remember(customAssets) { ASSETS_DB + customAssets }
    
    // Quick Average variables
    var qaAsset by remember { mutableStateOf(allAssets.firstOrNull()) }
    var qaPriceStr by remember { mutableStateOf("") }
    var qaAmountStr by remember { mutableStateOf("100") }
    var qaDropdownExpanded by remember { mutableStateOf(false) }

    // DCA Planner variables
    var dcaAsset by remember { mutableStateOf(allAssets.firstOrNull()) }
    var dcaAmountStr by remember { mutableStateOf("100") }
    var dcaCountStr by remember { mutableStateOf("12") }
    var dcaFreq by remember { mutableStateOf("30") } // 7 (weekly), 14 (biweekly), 30 (monthly)
    var dcaDropdownExpanded by remember { mutableStateOf(false) }

    // Initialize fields
    LaunchedEffect(qaAsset) {
        qaAsset?.let { qaPriceStr = String.format(Locale.US, "%.2f", it.price) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // CARD 1: CALCULADORA RÁPIDA DE PROMEDIO
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                border = BorderStroke(1.dp, ColorWarning.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("⚡ CALCULADORA RÁPIDA DE PROMEDIO", color = ColorWarning, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1.2f)) {
                            Text("Activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { qaDropdownExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, DarkBorder),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(qaAsset?.ticker ?: "Ticker", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                DropdownMenu(
                                    expanded = qaDropdownExpanded,
                                    onDismissRequest = { qaDropdownExpanded = false },
                                    modifier = Modifier
                                        .fillMaxWidth(0.5f)
                                        .background(DarkSurfaceVariant)
                                        .heightIn(max = 280.dp)
                                ) {
                                    allAssets.forEach { asset ->
                                        DropdownMenuItem(
                                            text = { Text("${asset.name} (${asset.ticker})", color = TextPrimary) },
                                            onClick = {
                                                qaAsset = asset
                                                qaDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text("Precio de compra ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = qaPriceStr,
                                onValueChange = { qaPriceStr = it },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = PrimaryBlue,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text("Monto a invertir ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedTextField(
                        value = qaAmountStr,
                        onValueChange = { qaAmountStr = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedBorderColor = PrimaryBlue,
                            unfocusedBorderColor = DarkBorder,
                            focusedContainerColor = DarkBackground,
                            unfocusedContainerColor = DarkBackground
                        ),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Calculations
                    val activeQaAsset = qaAsset
                    if (activeQaAsset != null) {
                        val currentPos = state.positions.find { it.asset.id == activeQaAsset.id }
                        val curQty = currentPos?.units ?: 0.0
                        val curInv = currentPos?.totalCost ?: 0.0
                        val curAvg = currentPos?.avgPrice ?: 0.0

                        val buyPrice = qaPriceStr.toDoubleOrNull() ?: 0.0
                        val buyAmount = qaAmountStr.toDoubleOrNull() ?: 0.0

                        if (curQty > 0.0) {
                            Text(
                                text = "Posición actual: ${String.format(Locale.GERMANY, "%,.4f", curQty)} ${activeQaAsset.ticker} a promedio ${formatCurrency(curAvg, currency)}",
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        if (buyPrice > 0.0 && buyAmount > 0.0) {
                            val newQty = buyAmount / buyPrice
                            val totalQty = curQty + newQty
                            val totalInv = curInv + buyAmount
                            val newAvg = totalInv / totalQty
                            val improvement = curAvg - newAvg
                            val improvementPct = if (curAvg > 0.0) (improvement / curAvg) * 100.0 else 0.0

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(DarkBackground, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text("Promedio Anterior", color = TextSecondary, fontSize = 10.sp)
                                    Text(
                                        text = if (curAvg > 0.0) formatCurrency(curAvg, currency) else "Sin posición",
                                        color = TextMuted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Nuevo Promedio", color = ColorWarning, fontSize = 10.sp)
                                    Text(
                                        text = formatCurrency(newAvg, currency),
                                        color = ColorWarning,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            val pnlColor = if (improvement >= 0.0) ColorProfit else ColorLoss
                            val impText = if (curAvg <= 0.0) {
                                "Primera compra — este será tu promedio inicial"
                            } else if (improvement >= 0.0) {
                                "↓ ${formatCurrency(improvement, currency)} menos (${String.format(Locale.GERMANY, "%,.1f", improvementPct)}% mejor promedio)"
                            } else {
                                "↑ ${formatCurrency(kotlin.math.abs(improvement), currency)} más alto (${String.format(Locale.GERMANY, "%,.1f", kotlin.math.abs(improvementPct))}% peor promedio)"
                            }

                            Text(
                                text = impText,
                                color = if (curAvg <= 0.0) TextMuted else pnlColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // CARD 2: PLANIFICADOR DCA
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("PLANIFICADOR DCA", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1.2f)) {
                            Text("Activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { dcaDropdownExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, DarkBorder),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(dcaAsset?.ticker ?: "Ticker", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                DropdownMenu(
                                    expanded = dcaDropdownExpanded,
                                    onDismissRequest = { dcaDropdownExpanded = false },
                                    modifier = Modifier
                                        .fillMaxWidth(0.5f)
                                        .background(DarkSurfaceVariant)
                                        .heightIn(max = 280.dp)
                                ) {
                                    allAssets.forEach { asset ->
                                        DropdownMenuItem(
                                            text = { Text("${asset.name} (${asset.ticker})", color = TextPrimary) },
                                            onClick = {
                                                dcaAsset = asset
                                                dcaDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text("Monto/Compra ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = dcaAmountStr,
                                onValueChange = { dcaAmountStr = it },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = PrimaryBlue,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Frecuencia", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            var freqDropdownExpanded by remember { mutableStateOf(false) }
                            val freqLabels = mapOf("7" to "Semanal", "14" to "Quincenal", "30" to "Mensual")
                            
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { freqDropdownExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, DarkBorder),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(freqLabels[dcaFreq] ?: "Mensual", fontSize = 12.sp)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                DropdownMenu(
                                    expanded = freqDropdownExpanded,
                                    onDismissRequest = { freqDropdownExpanded = false },
                                    modifier = Modifier
                                        .fillMaxWidth(0.5f)
                                        .background(DarkSurfaceVariant)
                                ) {
                                    freqLabels.forEach { (id, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label, color = TextPrimary) },
                                            onClick = {
                                                dcaFreq = id
                                                freqDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text("N° de compras", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = dcaCountStr,
                                onValueChange = { dcaCountStr = it },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = PrimaryBlue,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    val activeDcaAsset = dcaAsset
                    if (activeDcaAsset != null) {
                        val amount = dcaAmountStr.toDoubleOrNull() ?: 0.0
                        val count = dcaCountStr.toIntOrNull() ?: 0
                        val cp = activeDcaAsset.price

                        if (amount > 0.0 && count > 0) {
                            val totalNewInvest = amount * count
                            val currentPos = state.positions.find { it.asset.id == activeDcaAsset.id }
                            val curQty = currentPos?.units ?: 0.0
                            val curInv = currentPos?.totalCost ?: 0.0
                            
                            val newQty = (amount / cp) * count
                            val totalQty = curQty + newQty
                            val totalInvested = curInv + totalNewInvest
                            val newAvg = if (totalQty > 0.0) totalInvested / totalQty else 0.0
                            val projValue = totalQty * cp

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                    Text("Total a Invertir", color = TextSecondary, fontSize = 9.sp)
                                    Text(formatCurrency(totalNewInvest, currency), color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                    Text("Nuevo Promedio", color = TextSecondary, fontSize = 9.sp)
                                    Text(formatCurrency(newAvg, currency), color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                    Text("Cant. Total", color = TextSecondary, fontSize = 9.sp)
                                    Text("${String.format(Locale.GERMANY, "%,.4f", totalQty)} ${activeDcaAsset.ticker}", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                    Text("Valor Proyectado", color = TextSecondary, fontSize = 9.sp)
                                    Text(formatCurrency(projValue, currency), color = ColorProfit, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))
                            Text("PROYECCIÓN POR PRECIO OBJETIVO", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(6.dp))

                            val scenarios = listOf(
                                "Precio actual" to 1.0,
                                "+10% subida" to 1.10,
                                "+25% subida" to 1.25,
                                "+50% subida" to 1.50,
                                "+100% subida" to 2.0,
                                "+200% subida" to 3.0
                            )

                            scenarios.forEach { (label, mult) ->
                                val targetPrice = cp * mult
                                val targetValue = totalQty * targetPrice
                                val pnl = targetValue - totalInvested
                                val roi = if (totalInvested > 0.0) (pnl / totalInvested) * 100.0 else 0.0
                                val pnlColor = if (pnl >= 0.0) ColorProfit else ColorLoss
                                val sign = if (pnl >= 0.0) "+" else ""

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(label, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        Text("Objetivo: ${formatCurrency(targetPrice, currency)}", color = TextMuted, fontSize = 9.sp)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(formatCurrency(targetValue, currency), color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            text = "$sign${formatCurrency(pnl, currency)} ($sign${String.format(Locale.GERMANY, "%,.1f", roi)}%)",
                                            color = pnlColor,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Divider(color = DarkBorder.copy(alpha = 0.5f), thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// --- SUBTAB: NOTICIAS ---
// ==========================================
@Composable
fun NoticiasSubtab(
    newsList: List<NewsItem>,
    isRefreshing: Boolean,
    portfolioTickers: Set<String>,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var filterMode by remember { mutableStateOf("all") } // all, portfolio

    val filteredNews = remember(newsList, filterMode) {
        if (filterMode == "portfolio") {
            // We can detect which coins are in news list or just show all if no tags.
            // Let's filter items that mention any coin or we can just filter based on detected tags.
            newsList.filter { news -> news.coins.any { it.uppercase() in portfolioTickers } }
        } else {
            newsList
        }
    }

    // Sentiment aggregates
    var bullishCount = 0
    var bearishCount = 0
    var neutralCount = 0
    filteredNews.forEach { item ->
        when (item.sentiment.label) {
            "Alcista" -> bullishCount++
            "Bajista" -> bearishCount++
            else -> neutralCount++
        }
    }
    val total = filteredNews.size.coerceAtLeast(1)
    val bullishPct = (bullishCount * 100) / total
    val neutralPct = (neutralCount * 100) / total
    val bearishPct = 100 - bullishPct - neutralPct

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            // Sentiment Widget Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                border = BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("TONO DE TITULARES COINDESK", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        
                        IconButton(onClick = onRefresh, enabled = !isRefreshing, modifier = Modifier.size(24.dp)) {
                            if (isRefreshing) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = PrimaryBlue)
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = "Actualizar", tint = TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Alcista: $bullishPct%", color = ColorProfit, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("Neutral: $neutralPct%", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("Bajista: $bearishPct%", color = ColorLoss, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    // Stacked sentiment bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(DarkBorder)
                    ) {
                        if (bullishPct > 0) {
                            Box(modifier = Modifier.fillMaxHeight().weight(bullishPct.toFloat()).background(ColorProfit))
                        }
                        if (neutralPct > 0) {
                            Box(modifier = Modifier.fillMaxHeight().weight(neutralPct.toFloat()).background(TextSecondary))
                        }
                        if (bearishPct > 0) {
                            Box(modifier = Modifier.fillMaxHeight().weight(bearishPct.toFloat()).background(ColorLoss))
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    val adviceText = when {
                        bullishPct > 55 -> "Predominan palabras de tono positivo en los titulares analizados. No es una señal de compra."
                        bearishPct > 55 -> "Predominan palabras de tono negativo en los titulares analizados. No predice la dirección del mercado."
                        else -> "El tono de los titulares analizados es neutral o mixto."
                    }
                    Text(adviceText, color = TextPrimary, fontSize = 11.sp)
                }
            }
        }

        item {
            // Filters row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("NOTICIAS DE GRAN IMPACTO", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("all" to "Todas", "portfolio" to "Menciones").forEach { (fId, label) ->
                        val isSel = filterMode == fId
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSel) DarkSurfaceVariant else Color.Transparent)
                                .clickable { filterMode = fId }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(label, color = if (isSel) PrimaryBlue else TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (filteredNews.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Box(modifier = Modifier.padding(24.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isRefreshing) "Cargando noticias de impacto..." else "No hay noticias disponibles.",
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        } else {
            items(filteredNews) { item ->
                val sent = item.sentiment
                val badgeColor = when (sent.label) {
                    "Alcista" -> ColorProfit
                    "Bajista" -> ColorLoss
                    else -> TextSecondary
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = item.link.startsWith("https://")) { uriHandler.openUri(item.link) },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(badgeColor.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(sent.label, color = badgeColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(item.pubDate, color = TextMuted, fontSize = 10.sp)
                        }
                        
                        Spacer(modifier = Modifier.height(8.dp))
                        
                        Text(
                            text = item.title,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 18.sp
                        )
                        
                        Spacer(modifier = Modifier.height(6.dp))
                        
                        Text(
                            text = item.description,
                            color = TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 16.sp
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                item.coins.forEach { coin ->
                                    val coinColor = getCategoryColor("cripto")
                                    Box(
                                        modifier = Modifier
                                            .background(coinColor.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(coin, color = coinColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            Text("CoinDesk ➔", color = PrimaryBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// --- SUBTAB: P&L VENTAS (REALIZED) ---
// ==========================================
@Composable
fun PnlSubtab(
    state: PortfolioState,
    currency: String
) {
    val realized = remember(state.realizedSales) { state.realizedSales }
    val totalPnL = remember(realized) { realized.sumOf { it.realizedPL } }
    val avgRoi = remember(realized) {
        if (realized.isEmpty()) 0.0
        else {
            val totalCost = realized.sumOf { it.units * it.costBasisPrice }
            if (totalCost > 0.0) (totalPnL / totalCost) * 100.0 else 0.0
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            // Aggregated values
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                border = BorderStroke(1.dp, PrimaryBlue.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("P&L Realizado", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        val pnlColor = if (totalPnL >= 0.0) ColorProfit else ColorLoss
                        val sign = if (totalPnL >= 0.0) "+" else ""
                        Text(
                            text = "$sign${formatCurrency(totalPnL, currency)}",
                            color = pnlColor,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("N° Ventas", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${realized.size}",
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Text("ROI Promedio", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        val pnlColor = if (avgRoi >= 0.0) ColorProfit else ColorLoss
                        val sign = if (avgRoi >= 0.0) "+" else ""
                        Text(
                            text = "$sign${String.format(Locale.GERMANY, "%,.1f", avgRoi)}%",
                            color = pnlColor,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }
        }

        item {
            Text("HISTORIAL DE REALIZACIÓN P&L", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        }

        if (realized.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Box(modifier = Modifier.padding(24.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Sin ventas registradas.", color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
        } else {
            items(realized.reversed()) { sale ->
                val color = getCategoryColor(sale.asset.category)
                val isProfit = sale.realizedPL >= 0.0
                val sign = if (isProfit) "+" else ""
                val roi = if (sale.units * sale.costBasisPrice > 0.0) (sale.realizedPL / (sale.units * sale.costBasisPrice)) * 100.0 else 0.0

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isProfit) "💚" else "🔴",
                            fontSize = 20.sp,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                        
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sale.asset.name, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("${String.format(Locale.GERMANY, "%,.6f", sale.units)} ${sale.asset.ticker} · ${sale.date}", color = TextMuted, fontSize = 10.sp)
                            Text(
                                text = "Compra: $${String.format(Locale.GERMANY, "%,.2f", sale.costBasisPrice)} → Venta: $${String.format(Locale.GERMANY, "%,.2f", sale.sellPrice)}",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "$sign${formatCurrency(sale.realizedPL, currency)}",
                                color = if (isProfit) ColorProfit else ColorLoss,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "$sign${String.format(Locale.GERMANY, "%,.1f", roi)}% ROI",
                                color = if (isProfit) ColorProfit else ColorLoss,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = formatCurrency(sale.amountReceived, currency),
                                color = TextMuted,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// --- SUBTAB: LOTES ---
// ==========================================
@Composable
fun LotesSubtab(
    state: PortfolioState,
    currency: String,
    transactions: List<Transaction>
) {
    val heldPositions = remember(state.positions) { state.positions.filter { it.units > 0.0001 } }
    
    var selectedAsset by remember { mutableStateOf(heldPositions.firstOrNull()?.asset) }
    var sellPriceStr by remember { mutableStateOf("") }
    var dropdownExpanded by remember { mutableStateOf(false) }

    // Selected lot IDs mapping
    val selectedLotIds = remember { mutableStateMapOf<String, Boolean>() }

    // Auto-fill price
    LaunchedEffect(selectedAsset) {
        selectedAsset?.let {
            sellPriceStr = String.format(Locale.US, "%.2f", it.price)
            selectedLotIds.clear()
        }
    }

    val activeAsset = selectedAsset
    val lotBuys = remember(transactions, activeAsset) {
        if (activeAsset == null) emptyList()
        else {
            transactions.filter { it.assetId == activeAsset.id && it.type == "buy" }
                .sortedBy { it.id.toLongOrNull() ?: 0L }
        }
    }

    val sellPrice = sellPriceStr.toDoubleOrNull() ?: 0.0
    val selectedCount = lotBuys.count { selectedLotIds[it.id] == true }
    
    var totalQty = 0.0
    var totalCost = 0.0
    lotBuys.forEach { lot ->
        if (selectedLotIds[lot.id] == true) {
            totalQty += lot.units
            totalCost += lot.amount
        }
    }
    
    val totalRevenue = totalQty * sellPrice
    val simulatedPnL = totalRevenue - totalCost
    val simulatedROI = if (totalCost > 0.0) (simulatedPnL / totalCost) * 100.0 else 0.0

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (heldPositions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface)
                ) {
                    Box(modifier = Modifier.padding(24.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No posees activos en cartera para analizar lotes.", color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
            return@LazyColumn
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("ANALIZADOR DE LOTES", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1.2f)) {
                            Text("Activo", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { dropdownExpanded = true },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, DarkBorder),
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(selectedAsset?.ticker ?: "Ticker", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                DropdownMenu(
                                    expanded = dropdownExpanded,
                                    onDismissRequest = { dropdownExpanded = false },
                                    modifier = Modifier
                                        .fillMaxWidth(0.5f)
                                        .background(DarkSurfaceVariant)
                                ) {
                                    heldPositions.forEach { pos ->
                                        DropdownMenuItem(
                                            text = { Text("${pos.asset.name} (${pos.asset.ticker})", color = TextPrimary) },
                                            onClick = {
                                                selectedAsset = pos.asset
                                                dropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text("Precio Venta ($)", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(
                                value = sellPriceStr,
                                onValueChange = { sellPriceStr = it },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                    focusedBorderColor = PrimaryBlue,
                                    unfocusedBorderColor = DarkBorder,
                                    focusedContainerColor = DarkBackground,
                                    unfocusedContainerColor = DarkBackground
                                ),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Lot analysis buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { lotBuys.forEach { selectedLotIds[it.id] = true } },
                            modifier = Modifier.weight(1.1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue.copy(alpha = 0.15f), contentColor = PrimaryBlue)
                        ) {
                            Text("Todas", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { lotBuys.forEach { selectedLotIds[it.id] = false } },
                            modifier = Modifier.weight(1.1f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ColorLoss.copy(alpha = 0.15f), contentColor = ColorLoss)
                        ) {
                            Text("Ninguna", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = {
                                lotBuys.forEach { lot ->
                                    selectedLotIds[lot.id] = sellPrice > lot.price
                                }
                            },
                            modifier = Modifier.weight(1.5f),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ColorProfit.copy(alpha = 0.15f), contentColor = ColorProfit)
                        ) {
                            Text("Solo rentables", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Summary Card
        if (selectedCount > 0) {
            item {
                val pnlColor = if (simulatedPnL >= 0.0) ColorProfit else ColorLoss
                val sign = if (simulatedPnL >= 0.0) "+" else ""

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkSurface),
                    border = BorderStroke(1.dp, pnlColor.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("RESULTADO PROYECTADO DE VENTAS", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Text("Lotes Selecc.", color = TextSecondary, fontSize = 9.sp)
                                Text("$selectedCount lotes", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Text("Cant. Total", color = TextSecondary, fontSize = 9.sp)
                                Text("${String.format(Locale.GERMANY, "%,.4f", totalQty)} ${selectedAsset?.ticker ?: ""}", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Text("Costo Base", color = TextSecondary, fontSize = 9.sp)
                                Text(formatCurrency(totalCost, currency), color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Text("Ingreso Recibido", color = TextSecondary, fontSize = 9.sp)
                                Text(formatCurrency(totalRevenue, currency), color = ColorProfit, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Text("Ganancia/Pérdida", color = TextSecondary, fontSize = 9.sp)
                                Text("$sign${formatCurrency(simulatedPnL, currency)}", color = pnlColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(modifier = Modifier.weight(1f).background(DarkBackground, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Text("ROI Proyectado", color = TextSecondary, fontSize = 9.sp)
                                Text("$sign${String.format(Locale.GERMANY, "%,.1f", simulatedROI)}%", color = pnlColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        val noteText = if (simulatedPnL >= 0.0) {
                            "✅ Vendiendo estos lotes a ${formatCurrency(sellPrice, currency)} generas ganancia de ${formatCurrency(simulatedPnL, currency)}."
                        } else {
                            "⚠️ Vender estos lotes genera pérdidas. Necesitas vender a un precio promedio de > ${formatCurrency(totalCost / totalQty, currency)} para salir sin pérdidas."
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(pnlColor.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                .border(1.dp, pnlColor.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Text(noteText, color = pnlColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // List of individual lots
        items(lotBuys) { lot ->
            val isChecked = selectedLotIds[lot.id] == true
            val costBasis = lot.price * lot.units
            val currentVal = sellPrice * lot.units
            val pnl = currentVal - costBasis
            val roi = if (costBasis > 0.0) (pnl / costBasis) * 100.0 else 0.0
            val pnlColor = if (pnl >= 0.0) ColorProfit else ColorLoss
            val sign = if (pnl >= 0.0) "+" else ""

            Card(
                modifier = Modifier.fillMaxWidth().clickable { selectedLotIds[lot.id] = !isChecked },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = DarkSurface)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Checkbox(
                        checked = isChecked,
                        onCheckedChange = { selectedLotIds[lot.id] = it },
                        colors = CheckboxDefaults.colors(checkedColor = PrimaryBlue)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Compra: ${lot.date}", color = TextMuted, fontSize = 11.sp)
                            Text("$sign${formatCurrency(pnl, currency)}", color = pnlColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Precio Compra", color = TextMuted, fontSize = 9.sp)
                                Text(formatCurrency(lot.price, currency), color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Column {
                                Text("Cantidad", color = TextMuted, fontSize = 9.sp)
                                Text("${String.format(Locale.GERMANY, "%,.4f", lot.units)}", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Column {
                                Text("Invertido", color = TextMuted, fontSize = 9.sp)
                                Text(formatCurrency(costBasis, currency), color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (sellPrice > 0.0) {
                            Text(
                                text = "Actual: ${formatCurrency(currentVal, currency)} · ROI: $sign${String.format(Locale.GERMANY, "%,.1f", roi)}%",
                                color = pnlColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// --- SUBTAB: BACKUP ---
// ==========================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSubtab(
    onImportState: (AppState) -> Unit,
    onExportState: () -> String
) {
    val context = LocalContext.current
    var backupPassword by remember { mutableStateOf("") }
    
    // File creation contract
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                val rawJson = onExportState()
                val jsonString = if (backupPassword.isBlank()) rawJson else BackupCrypto.encrypt(rawJson, backupPassword)
                context.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.bufferedWriter().use { writer -> writer.write(jsonString) }
                }
                Toast.makeText(context, "Copia de seguridad guardada con éxito", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Error al escribir el archivo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // File selection contract
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                val rawContent = context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader().use {
                        it.readText().also { text -> require(text.length <= 10_000_000) { "Backup demasiado grande" } }
                    }
                }
                val content = rawContent?.let { BackupCrypto.decryptIfNeeded(it, backupPassword) }
                if (content != null) {
                    val root = JSONObject(content)
                    if (!root.has("transactions")) {
                        throw Exception("Formato inválido")
                    }
                    
                    // Parse AppState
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
                                    broker = obj.optString("broker", "Efectivo (Banco)"),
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
                            
                            val vol = when (category) {
                                "cripto" -> 0.15
                                "global", "us" -> 0.06
                                "metales" -> 0.05
                                else -> 0.01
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
                    val ideal = root.optJSONObject("customIdealDist")?.let { obj ->
                        buildMap {
                            val keys = obj.keys()
                            while (keys.hasNext()) { val key = keys.next(); put(key, obj.getDouble(key)) }
                        }
                    }
                    val importedState = AppState(
                        profile, answersMap, txList, plansList, currency, customList, alertsList,
                        goalsList, dividendsList, watchlist, ideal, root.optDouble("monthlyExpenses", 1200.0)
                    )
                    onImportState(importedState)
                    Toast.makeText(context, "Datos importados correctamente", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "Error: archivo inválido o corrupto", Toast.LENGTH_SHORT).show()
                e.printStackTrace()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text("COPIAS DE SEGURIDAD (BACKUP)", color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Exporta tus datos de ZenVest a un archivo JSON. Puedes guardarlo en tus archivos, enviarlo por chat o guardarlo en la nube para recuperarlo en cualquier momento.",
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )

                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = backupPassword,
                    onValueChange = { backupPassword = it },
                    label = { Text("Contraseña opcional del backup") },
                    supportingText = { Text("Con 8+ caracteres, exporta cifrado. Usa la misma contraseña al importar.") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                
                Spacer(modifier = Modifier.height(18.dp))

                // EXPORT BUTTON
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (backupPassword.isNotBlank() && backupPassword.length < 8) {
                                Toast.makeText(context, "La contraseña necesita al menos 8 caracteres", Toast.LENGTH_SHORT).show()
                                return@clickable
                            }
                            val extension = if (backupPassword.isBlank()) "json" else "zvenc"
                            val filename = "zenvest-backup-${java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())}.$extension"
                            exportLauncher.launch(filename)
                        },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkBackground),
                    border = BorderStroke(1.dp, DarkBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .background(PrimaryBlue.copy(alpha = 0.15f), CircleShape)
                                .size(40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Upload, contentDescription = null, tint = PrimaryBlue)
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text("Exportar Datos", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("Genera y descarga tu archivo de copia .json", color = TextMuted, fontSize = 11.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // IMPORT BUTTON
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { importLauncher.launch("*/*") },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = DarkBackground),
                    border = BorderStroke(1.dp, DarkBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .background(PrimaryIndigo.copy(alpha = 0.15f), CircleShape)
                                .size(40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, tint = PrimaryIndigo)
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column {
                            Text("Importar Datos", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("Restaura tus datos desde un archivo backup .json", color = TextMuted, fontSize = 11.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // WARNING BOX
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ColorLoss.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                        .border(1.dp, ColorLoss.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = "⚠️ ADVERTENCIA: Importar un archivo reemplazará por completo todas las transacciones, alertas y configuraciones actuales. Te sugerimos exportar primero tus datos antes de importar.",
                        color = ColorLoss,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 15.sp
                    )
                }
            }
        }
    }
}

val BULLISH_KEYWORDS = listOf(
    "surge", "gain", "bullish", "rally", "buy", "etf", "breakout", "growth", "upward", "soar", 
    "peaks", "highs", "higher", "attain", "rise", "rising", "jump", "support", "skyrocket", 
    "upgrade", "bull", "accumulating", "success", "record", "adoption", "pumping", "pump", 
    "partnership", "ath", "inflow", "inflows", "green", "optimism", "positive", "approved", "approval",
    "sube", "subida", "ganancia", "alcista", "compra", "alza", "crecimiento", "aumento", 
    "soporte", "récord", "éxito", "adopción", "flujo", "verde", "optimismo", "positivo", "aprobado", "aprobación"
)

val BEARISH_KEYWORDS = listOf(
    "crash", "drop", "bearish", "regulatory", "lawsuit", "freeze", "slash", "sec", "crackdown", 
    "fall", "falling", "decline", "declining", "dump", "sell", "liquidate", "liquidation", 
    "losses", "loss", "outflow", "outflows", "red", "drain", "scam", "hack", "stolen", "exploit", 
    "panic", "fear", "investigation", "ban", "banned", "warns", "warning", "plunge", "plunges", 
    "dip", "slide", "hackers", "fud", "skeptical", "prosecuted", "fined", "fine", "scams",
    "bajista", "caída", "cae", "regulación", "demanda", "congelar", "pérdida", 
    "pérdidas", "salidas", "estafa", "hackeo", "robado", "pánico", "miedo", "prohibido", 
    "prohibición", "corrección", "advertencia", "multado", "multa", "rojo", "desplome"
)

fun analyzeSentiment(title: String, description: String): NewsSentiment {
    val titleLower = title.lowercase()
    val descLower = description.lowercase()
    var score = 0
    
    BULLISH_KEYWORDS.forEach { kw ->
        val tCount = titleLower.split("\\b$kw\\b".toRegex()).size - 1
        val dCount = descLower.split("\\b$kw\\b".toRegex()).size - 1
        score += tCount * 2 + dCount
    }
    
    BEARISH_KEYWORDS.forEach { kw ->
        val tCount = titleLower.split("\\b$kw\\b".toRegex()).size - 1
        val dCount = descLower.split("\\b$kw\\b".toRegex()).size - 1
        score -= tCount * 2 + dCount
    }
    
    return when {
        score > 0 -> NewsSentiment("Alcista", score, "pos")
        score < 0 -> NewsSentiment("Bajista", score, "neg")
        else -> NewsSentiment("Neutral", score, "neutral")
    }
}

fun detectMentionedCoins(title: String, description: String, assets: List<Asset>): List<String> {
    val text = "$title $description".lowercase()
    val detected = mutableListOf<String>()
    
    val symbols = assets.map { it.ticker }.distinct()
    symbols.forEach { sym ->
        val symLower = sym.lowercase()
        val regex = "\\b$symLower\\b".toRegex()
        if (regex.containsMatchIn(text)) {
            detected.add(sym)
        }
    }
    
    return detected
}

suspend fun fetchNewsFeed(assets: List<Asset>): List<NewsItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val newsList = mutableListOf<NewsItem>()
    try {
        val rssUrl = java.net.URLEncoder.encode("https://www.coindesk.com/arc/outboundfeeds/rss/", "UTF-8")
        val url = java.net.URL("https://api.rss2json.com/v1/api.json?rss_url=$rssUrl")
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        
        if (conn.responseCode == 200) {
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            if (root.optString("status") == "ok") {
                val items = root.getJSONArray("items")
                for (i in 0 until items.length()) {
                    val item = items.getJSONObject(i)
                    val title = item.getString("title")
                    val link = item.getString("link")
                    val pubDate = item.optString("pubDate", "")
                    val rawDesc = item.optString("description", "") ?: ""
                    val cleanDesc = rawDesc.replace("<[^>]*>".toRegex(), "").trim()
                    
                    val sentiment = analyzeSentiment(title, cleanDesc)
                    val coins = detectMentionedCoins(title, cleanDesc, assets)
                    
                    newsList.add(
                        NewsItem(
                            id = "news-$i-${System.currentTimeMillis()}",
                            title = title,
                            link = link,
                            pubDate = pubDate,
                            description = cleanDesc,
                            sentiment = sentiment,
                            coins = coins
                        )
                    )
                }
            }
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return@withContext newsList
}
