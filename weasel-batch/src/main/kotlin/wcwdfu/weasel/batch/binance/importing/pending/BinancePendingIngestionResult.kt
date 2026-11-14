package wcwdfu.weasel.batch.binance.importing.pending

@kotlin.jvm.JvmRecord
data class BinancePendingIngestionResult(
    val selectedFileCount: Int,
    val importedFileCount: Int,
    val failedFileCount: Int,
    val parsedRowCount: Int,
    val affectedRowCount: Int
)
