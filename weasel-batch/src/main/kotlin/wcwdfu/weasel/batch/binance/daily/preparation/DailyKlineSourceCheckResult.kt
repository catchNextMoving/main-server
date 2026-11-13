package wcwdfu.weasel.batch.binance.daily.preparation

import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus

@kotlin.jvm.JvmRecord
data class DailyKlineSourceCheckResult(
    val runId: Long?,
    val status: DailyMarketDataRunStatus?,
    val sourceCheckAttemptCount: Int,
    val sourceDelayWarningAttempts: Int,
    val sourceStaleAttempts: Int,
    val expectedFileCount: Int,
    val readyFileCount: Int,
    val missingFileCount: Int,
    val checkErrorFileCount: Int,
    val missingFiles: MutableList<String>?,
    val checkErrorFiles: MutableList<String>?
)
