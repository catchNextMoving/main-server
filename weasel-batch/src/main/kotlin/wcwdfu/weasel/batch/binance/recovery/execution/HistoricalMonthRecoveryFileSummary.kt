package wcwdfu.weasel.batch.binance.recovery.execution

@kotlin.jvm.JvmRecord
data class HistoricalMonthRecoveryFileSummary(
    val expectedFileCount: Int,
    val importedFileCount: Int,
    val failedFileCount: Int,
    val sourceCandleRowCount: Long
) {
    fun allImported(): Boolean { return importedFileCount == expectedFileCount && failedFileCount == 0 }
}
