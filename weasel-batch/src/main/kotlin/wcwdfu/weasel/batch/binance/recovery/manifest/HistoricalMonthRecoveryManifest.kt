package wcwdfu.weasel.batch.binance.recovery.manifest

@kotlin.jvm.JvmRecord
data class HistoricalMonthRecoveryManifest(
    val taskIds: MutableList<Long>?,
    val catalogSymbolCount: Int,
    val monthSourceSymbolCount: Int,
    val createdTaskCount: Int,
    val existingTaskCount: Int,
    val sourceIncompleteTaskCount: Int
)
