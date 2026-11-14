package wcwdfu.weasel.batch.binance.daily.execution

@kotlin.jvm.JvmRecord
data class DailyPipelineFileSummary(
    val expectedFileCount: Int,
    val importedFileCount: Int,
    val failedFileCount: Int,
    val sourceCandleRowCount: Long
) {
    fun allImported(): Boolean { return expectedFileCount == importedFileCount && failedFileCount == 0 }
}
