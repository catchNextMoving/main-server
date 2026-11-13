package wcwdfu.weasel.batch.binance.ingestion

@kotlin.jvm.JvmRecord
data class BinanceKlineIngestionResult(
    val sourceUrl: String?,
    val parsedRowCount: Int,
    val affectedRowCount: Int
)
