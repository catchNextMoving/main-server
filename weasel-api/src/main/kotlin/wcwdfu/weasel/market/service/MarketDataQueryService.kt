package wcwdfu.weasel.market.service

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.max
import java.util.ArrayList
import java.util.Collections
import java.util.HashSet
import java.util.LinkedHashMap
import wcwdfu.weasel.market.api.response.MarketCandleDataResponse
import wcwdfu.weasel.market.api.response.MarketCandleResponse
import wcwdfu.weasel.market.api.response.MarketCatalogAssetClassResponse
import wcwdfu.weasel.market.api.response.MarketCatalogExchangeResponse
import wcwdfu.weasel.market.api.response.MarketCatalogInstrumentTypeResponse
import wcwdfu.weasel.market.api.response.MarketCatalogResponse
import wcwdfu.weasel.market.api.response.MarketListingResponse

import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.market.api.response.*
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod
import wcwdfu.weasel.market.candle.domain.KlineCandle
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.candle.infra.KlineCandleRepository
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.*
import java.util.function.BinaryOperator
import java.util.function.Function
import java.util.function.Supplier
import java.util.stream.Collectors

@Service
@Transactional(readOnly = true)
class MarketDataQueryService(
    private val marketSymbolRepository: MarketSymbolRepository,
    private val intervalRepository: KlineIntervalRepository,
    private val candleRepository: KlineCandleRepository,
    private val defaultPolicy: MarketCatalogDefaultPolicy
) {
    fun catalog(): MarketCatalogResponse {
        val supportedTimeframes = supportedTimeframes()
        val symbols = marketSymbolRepository
            .findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc()
        val listings = symbols.stream()
            .map<MarketListingResponse> { symbol: MarketSymbol -> toListing(symbol, supportedTimeframes) }
            .toList()

        return MarketCatalogResponse(
            defaultPolicy.resolveListingId(symbols),
            symbols.stream()
                .map<String> { obj: MarketSymbol -> obj.assetClass }
                .distinct()
                .map<MarketCatalogAssetClassResponse> { assetClass: String ->
                    MarketCatalogAssetClassResponse(
                        assetClass,
                        assetClass
                    )
                }
                .toList(),
            exchanges(symbols),
            instrumentTypes(symbols),
            listings
        )
    }

    fun candles(listingId: String?, timeframe: String?, startTime: Long?, endTime: Long?): MarketCandleResponse {
        val normalizedListingId = requireText(listingId, "listingId")
        val normalizedTimeframe = requireText(timeframe, "timeframe")
        val timeRange = requireTimeRange(startTime, endTime)
        val interval = requireSupportedInterval(normalizedTimeframe)
        assertCandleRangeWithinLimit(timeRange, interval)

        val marketSymbol = requireMarketSymbol(normalizedListingId)

        val candles = candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
                marketSymbol.id,
                normalizedTimeframe,
                timeRange.start,
                timeRange.end
            )

        return toCandleResponse(marketSymbol, normalizedTimeframe, candles)
    }

    fun latestCandles(
        listingId: String?,
        timeframe: String?,
        limit: Int?,
        endTime: Long?
    ): MarketCandleResponse {
        val normalizedListingId = requireText(listingId, "listingId")
        val normalizedTimeframe = requireText(timeframe, "timeframe")
        val normalizedLimit = requireLatestCandleLimit(limit)
        val normalizedEndTime = if (endTime == null)
            Instant.now()
        else
            requireTimestamp(endTime, "endTime")
        requireSupportedInterval(normalizedTimeframe)
        val marketSymbol = requireMarketSymbol(normalizedListingId)

        val candles: MutableList<KlineCandle> = ArrayList<KlineCandle>(
            candleRepository
                .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                    marketSymbol.id,
                    normalizedTimeframe,
                    normalizedEndTime,
                    PageRequest.of(0, normalizedLimit)
                )
        )
        Collections.reverse(candles)

        val distinctCandles: MutableList<KlineCandle> = ArrayList<KlineCandle>(
            candles.stream()
                .collect(
                    Collectors.toMap(
                        Function { candle: KlineCandle -> candle.id!!.openTime },
                        Function.identity<KlineCandle?>(),
                        BinaryOperator { first: KlineCandle?, ignored: KlineCandle -> first },
                        Supplier { LinkedHashMap() }
                    ))
                .values)

        return toCandleResponse(
            marketSymbol,
            normalizedTimeframe,
            distinctCandles.subList(
                max(0, distinctCandles.size - normalizedLimit),
                distinctCandles.size
            )
        )
    }

    private fun supportedTimeframes(): MutableList<String> {
        val enabledCodes: MutableSet<String> = HashSet<String>(
            supportedIntervalsByCode()
                .keys
        )
        return TIMEFRAME_ORDER.stream()
            .filter { o: String -> enabledCodes.contains(o) }
            .toList()
    }

    private fun supportedIntervalsByCode(): MutableMap<String, KlineInterval> {
        return intervalRepository.findByCodeInAndEnabledTrue(TIMEFRAME_ORDER)
            .stream()
            .collect(
                Collectors.toMap(
                    Function { obj: KlineInterval -> obj.code },
                    Function.identity<KlineInterval?>()
                )
            )
    }

    private fun requireSupportedInterval(timeframe: String): KlineInterval {
        val interval = supportedIntervalsByCode()[timeframe]
        if (interval == null) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_TIMEFRAME_NOT_SUPPORTED",
                "Unsupported market timeframe.",
                java.util.Map.of<String, Any?>("timeframe", timeframe)
            )
        }
        return interval
    }

    private fun requireMarketSymbol(listingId: String): MarketSymbol {
        return marketSymbolRepository.findByListingId(listingId)
            .orElseThrow<MarketApiException>(Supplier {
                MarketApiException(
                    HttpStatus.NOT_FOUND,
                    "MARKET_SYMBOL_NOT_FOUND",
                    "Market listing was not found.",
                    java.util.Map.of<String, Any?>("listingId", listingId)
                )
            })
    }

    private fun assertCandleRangeWithinLimit(timeRange: TimeRange, interval: KlineInterval) {
        val estimatedCount = estimatedCandleCount(timeRange, interval)
        if (estimatedCount > MAX_CANDLE_COUNT) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_CANDLE_RANGE_TOO_LARGE",
                "Market candle range is too large.",
                java.util.Map.of<String, Any?>(
                    "maxCandles", MAX_CANDLE_COUNT,
                    "estimatedCandles", estimatedCount,
                    "timeframe", interval.code
                )
            )
        }
    }

    private fun estimatedCandleCount(timeRange: TimeRange, interval: KlineInterval): Long {
        val period = CalendarCandlePeriod.fromCode(interval.code!!)
        if (period == CalendarCandlePeriod.MONTH || period == CalendarCandlePeriod.YEAR) {
            val start = period.start(timeRange.start!!.atZone(ZoneOffset.UTC).toLocalDate())
            val end = period.start(timeRange.end!!.atZone(ZoneOffset.UTC).toLocalDate())
            val unit = if (period == CalendarCandlePeriod.MONTH) ChronoUnit.MONTHS else ChronoUnit.YEARS
            return unit.between(start, end) + 1
        }
        val durationSeconds = if (interval.durationMinutes == null) 0L else interval.durationMinutes!! * 60L
        if (durationSeconds <= 0L) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_TIMEFRAME_NOT_SUPPORTED",
                "Unsupported market timeframe.",
                java.util.Map.of<String, Any?>("timeframe", interval.code)
            )
        }
        val rangeSeconds = timeRange.end!!.getEpochSecond() - timeRange.start!!.getEpochSecond()
        return (rangeSeconds / durationSeconds) + 1L
    }

    private fun toListing(symbol: MarketSymbol, supportedTimeframes: MutableList<String>?): MarketListingResponse {
        val symbolParts = MarketListings.symbolParts(symbol)
        return MarketListingResponse(
            MarketListings.listingId(symbol),
            symbol.assetClass,
            symbol.exchangeCode,
            symbol.instrumentType,
            symbol.productForm,
            symbol.marketTypeCode,
            legacyMarket(symbol),
            symbol.symbol,
            symbol.status!!.name,
            symbol.status == MarketSymbolStatus.TRADING,
            MarketListings.displayName(symbol),
            symbolParts.baseSymbol,
            symbolParts.quoteSymbol,
            symbol.dataProvider,
            symbol.currency,
            supportedTimeframes
        )
    }

    private fun exchanges(symbols: MutableList<MarketSymbol>): MutableList<MarketCatalogExchangeResponse> {
        val assetClassesByExchange: MutableMap<String, MutableSet<String>> =
            LinkedHashMap<String, MutableSet<String>>()
        symbols.forEach({ symbol: MarketSymbol ->
            assetClassesByExchange
                .computeIfAbsent(symbol.exchangeCode!!) { ignored: kotlin.String? -> LinkedHashSet<kotlin.String>() }
                .add(symbol.assetClass!!)
        })
        return assetClassesByExchange.entries.stream()
            .map<MarketCatalogExchangeResponse> { entry: MutableMap.MutableEntry<String, MutableSet<String>> ->
                MarketCatalogExchangeResponse(
                    entry.key,
                    entry.key,
                    java.util.List.copyOf<String>(entry.value)
                )
            }
            .toList()
    }

    private fun legacyMarket(symbol: MarketSymbol): String? {
        return if ("BINANCE" == symbol.exchangeCode)
            MarketListings.market(symbol.getMarketType())
        else
            symbol.productForm
    }

    private fun instrumentTypes(symbols: MutableList<MarketSymbol>): MutableList<MarketCatalogInstrumentTypeResponse> {
        return symbols.stream()
            .collect(
                Collectors.toMap(
                    Function { symbol: MarketSymbol -> symbol.assetClass + "|" + symbol.exchangeCode + "|" + symbol.instrumentType },
                    Function { symbol: MarketSymbol ->
                        MarketCatalogInstrumentTypeResponse(
                            symbol.instrumentType,
                            symbol.instrumentType,
                            symbol.assetClass,
                            symbol.exchangeCode,
                            symbol.productForm,
                            legacyMarket(symbol)
                        )
                    },
                    BinaryOperator { left: MarketCatalogInstrumentTypeResponse?, right: MarketCatalogInstrumentTypeResponse -> left },
                    Supplier { LinkedHashMap() }
                ))
            .values
            .stream()
            .toList()
    }

    private fun toCandle(candle: KlineCandle): MarketCandleDataResponse {
        return MarketCandleDataResponse(
            candle.id!!.openTime!!.getEpochSecond(),
            candle.openPrice,
            candle.highPrice,
            candle.lowPrice,
            candle.closePrice,
            candle.volume
        )
    }

    private fun toCandleResponse(
        marketSymbol: MarketSymbol,
        timeframe: String?,
        candles: MutableList<KlineCandle>
    ): MarketCandleResponse {
        return MarketCandleResponse(
            MarketListings.listingId(marketSymbol),
            marketSymbol.assetClass,
            marketSymbol.exchangeCode,
            marketSymbol.instrumentType,
            legacyMarket(marketSymbol),
            marketSymbol.symbol,
            marketSymbol.dataProvider,
            timeframe,
            candles.stream()
                .map<MarketCandleDataResponse> { candle: KlineCandle -> this.toCandle(candle) }
                .toList()
        )
    }

    private fun requireText(value: String?, name: String): String {
        if (value == null || value.isJavaBlank()) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "Required market request parameter is missing.",
                java.util.Map.of<String, Any?>("parameter", name)
            )
        }
        return value.trim { it <= ' ' }
    }

    private fun requireLatestCandleLimit(limit: Int?): Int {
        if (limit == null || limit < MIN_LATEST_CANDLE_LIMIT || limit > MAX_CANDLE_COUNT) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "limit must be between 1 and 5000.",
                java.util.Map.of<String, Any?>(
                    "parameter", "limit",
                    "limit", if (limit == null) "null" else limit,
                    "min", MIN_LATEST_CANDLE_LIMIT,
                    "max", MAX_CANDLE_COUNT
                )
            )
        }
        return limit
    }

    private fun requireTimeRange(startTime: Long?, endTime: Long?): TimeRange {
        if (startTime == null || endTime == null) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "startTime and endTime are required.",
                java.util.Map.of<String, Any?>(
                    "startTime", if (startTime == null) "null" else startTime,
                    "endTime", if (endTime == null) "null" else endTime
                )
            )
        }

        if (startTime > endTime) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "startTime must be less than or equal to endTime.",
                java.util.Map.of<String, Any?>("startTime", startTime, "endTime", endTime)
            )
        }

        return TimeRange(requireTimestamp(startTime, "startTime"), requireTimestamp(endTime, "endTime"))
    }

    private fun requireTimestamp(value: Long, parameter: String): Instant {
        if (value !in MIN_TIMESTAMP_SECONDS..MAX_TIMESTAMP_SECONDS) {
            throw MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "Timestamp is outside the supported range.",
                java.util.Map.of<String, Any?>(
                    "parameter", parameter, "value", value,
                    "min", MIN_TIMESTAMP_SECONDS, "max", MAX_TIMESTAMP_SECONDS
                )
            )
        }
        return Instant.ofEpochSecond(value)
    }

    @kotlin.jvm.JvmRecord
    private data class TimeRange(
        val start: Instant?,
        val end: Instant?
    )

    companion object {
        // PostgreSQL finite timestamptz bounds, expressed in whole Unix seconds.
        private const val MIN_TIMESTAMP_SECONDS = -210866803200L
        private const val MAX_TIMESTAMP_SECONDS = 9224318015999L
        private const val MAX_CANDLE_COUNT = 5000
        private const val MIN_LATEST_CANDLE_LIMIT = 1
        private val TIMEFRAME_ORDER: MutableList<String> = mutableListOf<String>(
            "5m",
            "15m",
            "30m",
            "1h",
            "2h",
            "4h",
            "6h",
            "8h",
            "12h",
            "1d",
            "3d",
            "1w",
            "1M",
            "1y"
        )
    }
}
