package wcwdfu.weasel.batch.binance.infra.archive

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Component
class BinancePublicDataUrlBuilder {
    fun buildKlineZipUrl(request: BinanceKlineIngestionRequest): String? {
        val periodToken = periodToken(request)

        return "%s/%s-%s-%s.zip".format(
            buildKlineDirectoryUrl(
                request.marketType!!,
                request.periodType!!,
                request.symbol,
                request.interval
            ),
            request.symbol,
            request.interval,
            periodToken
        )
    }

    fun buildKlineDirectoryUrl(
        marketType: MarketType,
        periodType: MarketDataPeriodType,
        symbol: String?,
        interval: String?
    ): String? {
        val periodPath: String = periodType.name.lowercase()
        val tradingTypePath = tradingTypePath(marketType)

        return "%s/%s/%s/klines/%s/%s".format(
            DATA_BASE_URL,
            tradingTypePath,
            periodPath,
            symbol,
            interval
        )
    }

    fun buildKlineListingUrl(
        marketType: MarketType,
        periodType: MarketDataPeriodType,
        symbol: String?,
        interval: String?
    ): String? {
        val prefix: String? = "data/%s/%s/klines/%s/%s/".format(
            tradingTypePath(marketType),
            periodType.name.lowercase(),
            symbol,
            interval
        )
        return "%s?prefix=%s".format(S3_LISTING_URL, prefix)
    }

    fun buildMonthlyKlineFileListingUrl(
        marketType: MarketType,
        symbol: String?,
        interval: String?,
        month: YearMonth
    ): String? {
        val prefix: String? = "data/%s/%s/klines/%s/%s/%s-%s-%s.zip".format(
            tradingTypePath(marketType),
            MarketDataPeriodType.MONTHLY.name.lowercase(),
            symbol,
            interval,
            symbol,
            interval,
            month.format(MONTH_FORMATTER)
        )
        return "%s?prefix=%s".format(S3_LISTING_URL, prefix)
    }

    fun buildDailyKlineFileListingUrl(
        marketType: MarketType,
        symbol: String?,
        interval: String?,
        day: LocalDate?
    ): String? {
        val prefix: String? = "data/%s/%s/klines/%s/%s/%s-%s-%s.zip".format(
            tradingTypePath(marketType),
            MarketDataPeriodType.DAILY.name.lowercase(),
            symbol,
            interval,
            symbol,
            interval,
            day
        )
        return "%s?prefix=%s".format(S3_LISTING_URL, prefix)
    }

    fun buildDailyKlineZipUrl(
        marketType: MarketType?,
        symbol: String?,
        interval: String?,
        day: LocalDate?
    ): String? {
        return buildKlineZipUrl(
            BinanceKlineIngestionRequest(
                marketType,
                symbol,
                interval,
                MarketDataPeriodType.DAILY,
                day!!
            )
        )
    }

    fun buildMonthlyKlineZipUrl(
        marketType: MarketType?,
        symbol: String?,
        interval: String?,
        month: YearMonth
    ): String? {
        return buildKlineZipUrl(
            BinanceKlineIngestionRequest(
                marketType,
                symbol,
                interval,
                MarketDataPeriodType.MONTHLY,
                month.atDay(1)
            )
        )
    }

    fun buildMonthlyKlineSymbolListingUrl(marketType: MarketType, marker: String?): String? {
        val url: String? = "%s?delimiter=%%2F&prefix=%s".format(
            S3_LISTING_URL,
            encodeQueryParameter(monthlyKlineSymbolPrefix(marketType)!!)
        )
        if (marker == null || marker.isJavaBlank()) return url
        return url + "&marker=" + encodeQueryParameter(marker)
    }

    fun monthlyKlineSymbolPrefix(marketType: MarketType): String? {
        return "data/%s/monthly/klines/".format(tradingTypePath(marketType))
    }

    private fun tradingTypePath(marketType: MarketType): String {
        return when (marketType) {
            MarketType.SPOT -> "spot"
            MarketType.USD_M_FUTURES -> "futures/um"
            MarketType.COIN_M_FUTURES -> "futures/cm"
        }
    }

    private fun periodToken(request: BinanceKlineIngestionRequest): String {
        if (request.periodType == MarketDataPeriodType.MONTHLY) return request.periodStart.format(MONTH_FORMATTER)
        return request.periodStart.toString()
    }

    private fun encodeQueryParameter(value: String): String? { return URLEncoder.encode(value, StandardCharsets.UTF_8) }

    companion object {
        private const val HOST_URL = "https://data.binance.vision"
        private val DATA_BASE_URL = HOST_URL + "/data"
        private const val S3_LISTING_URL = "https://s3-ap-northeast-1.amazonaws.com/data.binance.vision"
        private val MONTH_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")
    }
}
