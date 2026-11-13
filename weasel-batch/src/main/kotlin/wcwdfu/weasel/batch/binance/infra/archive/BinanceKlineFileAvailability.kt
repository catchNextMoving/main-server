package wcwdfu.weasel.batch.binance.infra.archive

@kotlin.jvm.JvmRecord
data class BinanceKlineFileAvailability(
    val zipAvailable: Boolean,
    val checksumAvailable: Boolean
) {
    fun ready(): Boolean { return zipAvailable && checksumAvailable }
}
