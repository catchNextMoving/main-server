package wcwdfu.weasel.batch.binance.recovery

import java.time.YearMonth

@kotlin.jvm.JvmRecord
data class HistoricalMonthRecoveryResult(
    val targetMonth: YearMonth?,
    val catalogSymbolCount: Int,
    val monthSourceSymbolCount: Int,
    val taskCount: Int,
    val completedTaskCount: Int,
    val failedTaskCount: Int,
    val sourceIncompleteTaskCount: Int,
    val importedFileCount: Int,
    val sourceCandleRowCount: Long,
    val aggregatedRowCount: Int,
    val generatedFeatureCount: Long,
    val affectedFeatureCount: Long,
    val skippedFeatureCount: Long
)
