package com.skilio.invierte

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.skilio.invierte.data.ASSETS_DB
import com.skilio.invierte.data.StorageHelper
import java.text.SimpleDateFormat
import java.util.Locale
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

class DcaReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val state = StorageHelper.loadState(applicationContext)
        val today = System.currentTimeMillis()
        val todayKey = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(today)
        val prefs = applicationContext.getSharedPreferences("zenvest_dca_reminders", Context.MODE_PRIVATE)
        state.plans.forEach { plan ->
            val start = runCatching { LocalDate.parse(plan.startDate, DateTimeFormatter.ofPattern("dd-MM-yyyy")) }.getOrNull() ?: return@forEach
            val current = LocalDate.now()
            if (current.isBefore(start)) return@forEach
            val days = ChronoUnit.DAYS.between(start, current)
            val months = ChronoUnit.MONTHS.between(YearMonth.from(start), YearMonth.from(current))
            val scheduledDay = minOf(start.dayOfMonth, YearMonth.from(current).lengthOfMonth())
            val due = when (plan.frequency) {
                "Diario" -> days >= 0L
                "Semanal" -> days % 7L == 0L
                "Quincenal" -> days % 15L == 0L
                "Mensual" -> current.dayOfMonth == scheduledDay
                "Cada 3 meses" -> months % 3L == 0L && current.dayOfMonth == scheduledDay
                else -> false
            }
            if (due && prefs.getString(plan.id, null) != todayKey) {
                val asset = (ASSETS_DB + state.customAssets).find { it.id == plan.assetId }
                sendLocalNotification(
                    applicationContext,
                    "Aportación DCA pendiente",
                    "Revisa tu plan de ${formatCurrency(plan.amount, state.currency)}${asset?.let { " para ${it.ticker}" }.orEmpty()}"
                )
                prefs.edit().putString(plan.id, todayKey).apply()
            }
        }
        return Result.success()
    }
}
