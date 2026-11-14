package wcwdfu.weasel.batch.binance.importing.pending

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.period.BinancePeriodFilter
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth

@kotlin.jvm.JvmRecord
data class BinancePendingIngestionRequest(
    val limit: Int,
    val claimSize: Int,
    val statuses: MutableList<MarketDataFileStatus>?,
    val marketTypes: MutableList<MarketType>?,
    val symbols: MutableList<String>?,
    val quoteAssets: MutableList<String>?,
    val intervals: MutableList<String>?,
    val periodFilter: BinancePeriodFilter?,
    val maxAttempts: Int,
    val leaseDuration: Duration?,
    val retryDelay: Duration?
) {
    fun periodType(): MarketDataPeriodType? { return periodFilter!!.periodType }

    fun startMonth(): YearMonth? { return periodFilter!!.startMonth }

    fun endMonth(): YearMonth? { return periodFilter!!.endMonth }

    fun startDay(): LocalDate? { return periodFilter!!.startDay }

    fun endDay(): LocalDate? { return periodFilter!!.endDay }

    companion object {
        fun from(environment: Environment): BinancePendingIngestionRequest {
            val limit = BinanceJobProperties.getInt(environment, "limit", 100)
            val claimSize = BinanceJobProperties.getInt(environment, "claim-size", 1)
            val request = BinancePendingIngestionRequest(
                limit,
                claimSize,
                parseStatuses(environment),
                BinanceJobProperties.getOptionalMarketTypes(environment),
                BinanceJobProperties.getOptionalSymbolFilter(environment),
                BinanceJobProperties.getOptionalCsv(environment, "quote-assets", "quote-asset", true),
                BinanceJobProperties.getOptionalIntervals(environment),
                BinancePeriodFilter.from(environment, null),
                BinanceJobProperties.getInt(environment, "max-ingestion-attempts", 3),
                Duration.ofMinutes(BinanceJobProperties.getInt(environment, "ingestion-lease-minutes", 10).toLong()),
                Duration.ofMinutes(
                    BinanceJobProperties.getInt(environment, "ingestion-retry-delay-minutes", 30).toLong()
                )
            )
            require(request.limit >= 1) { "limit must be greater than zero." }
            require(request.claimSize >= 1) { "claim-size must be greater than zero." }
            require(request.maxAttempts >= 1) { "max-ingestion-attempts must be greater than zero." }
            require(!(request.leaseDuration!!.isZero() || request.leaseDuration.isNegative())) { "ingestion-lease-minutes must be greater than zero." }
            require(!request.retryDelay!!.isNegative()) { "ingestion-retry-delay-minutes must not be negative." }
            return request
        }

        private fun parseStatuses(environment: Environment): MutableList<MarketDataFileStatus> {
            val statuses = BinanceJobProperties.getOptionalCsv(environment, "statuses", "status", true)
            if (statuses.isEmpty()) {
                return java.util.List.of<MarketDataFileStatus>(MarketDataFileStatus.DISCOVERED, MarketDataFileStatus.FAILED)
            }
            val parsedStatuses = statuses.stream()
                .map<MarketDataFileStatus> { status: String ->
                    MarketDataFileStatus.valueOf(
                        status.replace(
                            '-',
                            '_'
                        )
                    )
                }
                .toList()
            require(
                !parsedStatuses.stream()
                    .anyMatch { status: MarketDataFileStatus -> status == MarketDataFileStatus.IMPORTING || status == MarketDataFileStatus.IMPORTED || status == MarketDataFileStatus.SKIPPED }) { "statuses may only contain DISCOVERED, DOWNLOADED, or FAILED; stale IMPORTING is recovered automatically." }
            return parsedStatuses
        }
    }
}
