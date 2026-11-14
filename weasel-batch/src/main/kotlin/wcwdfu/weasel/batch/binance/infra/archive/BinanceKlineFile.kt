package wcwdfu.weasel.batch.binance.infra.archive

import java.time.LocalDate

@kotlin.jvm.JvmRecord
data class BinanceKlineFile(
    val periodStart: LocalDate?,
    val sourceUrl: String?
)
