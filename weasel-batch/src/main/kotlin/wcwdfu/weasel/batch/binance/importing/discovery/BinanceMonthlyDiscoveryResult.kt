package wcwdfu.weasel.batch.binance.importing.discovery

@kotlin.jvm.JvmRecord
data class BinanceMonthlyDiscoveryResult(
    val scannedFileCount: Int,
    val createdFileCount: Int,
    val existingFileCount: Int
)
