package wcwdfu.weasel.batch.binance.daily.execution

@kotlin.jvm.JvmRecord
data class DailyPipelineFiles(
    val marketDataFileIds: MutableList<Long>?,
    val symbols: MutableList<String>?
)
