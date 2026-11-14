package wcwdfu.weasel.batch.binance.aggregation.execution

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationResult
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.ZoneOffset
import java.util.function.Supplier

@Service
class KlineCandleAggregationService(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
    private val intervalRepository: KlineIntervalRepository
) {

    fun aggregate(request: KlineCandleAggregationRequest): KlineCandleAggregationResult {
        if ("1d" == request.sourceInterval && request.symbols!!.size != 1 && request.targetIntervals!!.stream()
                .anyMatch { code: String -> CalendarCandlePeriod.fromCode(code) != null }
        ) { return aggregateBySymbol(request) }
        val sourceInterval = findInterval(request.sourceInterval!!)
        var affectedRowCount = 0

        for (targetIntervalCode in request.targetIntervals!!) {
            val targetInterval = findInterval(targetIntervalCode)
            validateIntervalPair(sourceInterval, targetInterval)
            affectedRowCount += aggregateTargetInterval(request, sourceInterval, targetInterval)
        }

        log.debug(
            "Completed kline candle aggregation. marketTypes={}, symbols={}, quoteAssets={}, sourceInterval={}, targetIntervals={}, periodType={}, rangeStart={}, rangeEndExclusive={}, affectedRowCount={}",
            request.marketTypes,
            request.symbols,
            request.quoteAssets,
            request.sourceInterval,
            request.targetIntervals,
            request.periodType(),
            request.rangeStartInclusive(),
            request.rangeEndExclusive(),
            affectedRowCount
        )
        return KlineCandleAggregationResult(affectedRowCount)
    }

    private fun aggregateBySymbol(request: KlineCandleAggregationRequest): KlineCandleAggregationResult {
        val symbolRequests: MutableList<KlineCandleAggregationRequest> =
            jdbcTemplate.query<KlineCandleAggregationRequest>(
                """select market_type, symbol from market_symbol
where exchange = 'BINANCE'
  and (:marketTypesEmpty = true or market_type in (:marketTypes))
  and (:symbolsEmpty = true or symbol in (:symbols))
  and (:quoteAssetsEmpty = true or quote_asset in (:quoteAssets))
order by market_type, symbol""", filterParameters(request), RowMapper { rs: ResultSet?, row: Int ->
                    KlineCandleAggregationRequest(
                        java.util.List.of<MarketType>(MarketType.valueOf(rs!!.getString("market_type"))),
                        java.util.List.of<String>(rs.getString("symbol")),
                        request.quoteAssets,
                        request.sourceInterval,
                        request.targetIntervals,
                        request.periodFilter
                    )
                })
        var affectedRows = 0
        var processedSymbols = 0
        for (symbolRequest in symbolRequests) {
            affectedRows += aggregate(symbolRequest).affectedRowCount
            processedSymbols++
            if (processedSymbols % 100 == 0 || processedSymbols == symbolRequests.size) {
                log.info(
                    "Calendar candle aggregation progress. processedSymbols={}, totalSymbols={}, affectedRows={}",
                    processedSymbols, symbolRequests.size, affectedRows
                )
            }
        }
        return KlineCandleAggregationResult(affectedRows)
    }

    private fun aggregateTargetInterval(
        request: KlineCandleAggregationRequest,
        sourceInterval: KlineInterval,
        targetInterval: KlineInterval
    ): Int {
        val bucketPolicy: KlineCandleAggregationBucketPolicy = KlineCandleAggregationBucketPolicy.Companion.from(
            sourceInterval,
            targetInterval
        )
        val calendarPeriod = bucketPolicy.calendarPeriod()
        val expectedSourceCount = if (calendarPeriod == null)
            targetInterval.durationMinutes!! / sourceInterval.durationMinutes!!
        else
            0
        val targetSeconds = if (calendarPeriod == null) targetInterval.durationMinutes!! * 60 else 0
        val lastSourceOffsetSeconds = if (calendarPeriod == null)
            (expectedSourceCount - 1) * sourceInterval.durationMinutes!! * 60
        else
            0
        val rangeStart = request.rangeStartInclusive()!!.atStartOfDay().toInstant(ZoneOffset.UTC)
        val rangeEnd = request.rangeEndExclusive()!!.atStartOfDay().toInstant(ZoneOffset.UTC)
        val sourceStart = if (calendarPeriod == null)
            rangeStart.minusSeconds(lastSourceOffsetSeconds.toLong())
        else
            calendarPeriod.start(request.rangeStartInclusive()!!).atStartOfDay().toInstant(ZoneOffset.UTC)
        val sourceEnd = if (calendarPeriod == null)
            rangeEnd.plusSeconds(lastSourceOffsetSeconds.toLong())
        else
            calendarPeriod.endExclusive(request.rangeEndExclusive()!!.minusDays(1))
                .atStartOfDay().toInstant(ZoneOffset.UTC)

        val parameters = filterParameters(request)
            .addValue("sourceInterval", sourceInterval.code)
            .addValue("targetInterval", targetInterval.code)
            .addValue("targetSeconds", targetSeconds)
            .addValue("expectedSourceCount", expectedSourceCount)
            .addValue("lastSourceOffsetSeconds", lastSourceOffsetSeconds)
            .addValue("rangeStartTime", Timestamp.from(rangeStart))
            .addValue("rangeEndTime", Timestamp.from(rangeEnd))
            .addValue("sourceStartTime", Timestamp.from(sourceStart))
            .addValue("sourceEndTime", Timestamp.from(sourceEnd))

        val affectedRows = jdbcTemplate.update(KlineCandleAggregationSql.upsertSql(bucketPolicy)!!, parameters)

        log.debug(
            "Aggregated kline candles. sourceInterval={}, targetInterval={}, bucketPolicy={}, expectedSourceCount={}, rangeStart={}, rangeEndExclusive={}, affectedRows={}",
            sourceInterval.code,
            targetInterval.code,
            bucketPolicy.name,
            expectedSourceCount,
            request.rangeStartInclusive(),
            request.rangeEndExclusive(),
            affectedRows
        )
        return affectedRows
    }

    private fun findInterval(code: String): KlineInterval {
        return intervalRepository.findById(code)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Unsupported kline interval: " + code) })
    }

    private fun filterParameters(request: KlineCandleAggregationRequest): MapSqlParameterSource {
        return MapSqlParameterSource()
            .addValue("marketTypes", enumFilterValues(request.marketTypes!!))
            .addValue("marketTypesEmpty", request.marketTypes.isEmpty())
            .addValue("symbols", stringFilterValues(request.symbols!!))
            .addValue("symbolsEmpty", request.symbols.isEmpty())
            .addValue("quoteAssets", stringFilterValues(request.quoteAssets!!))
            .addValue("quoteAssetsEmpty", request.quoteAssets.isEmpty())
    }

    private fun enumFilterValues(values: MutableList<MarketType>): MutableList<String> {
        if (values.isEmpty()) return mutableListOf<String>("__NONE__")
        return values.stream().map<String> { obj: MarketType -> obj.name }.toList()
    }

    private fun stringFilterValues(values: MutableList<String>): MutableList<String> {
        if (values.isEmpty()) return mutableListOf<String>("__NONE__")
        return values
    }

    private fun validateIntervalPair(sourceInterval: KlineInterval, targetInterval: KlineInterval) {
        if ("1d" == sourceInterval.code
            && CalendarCandlePeriod.fromCode(targetInterval.code!!) != null
        ) return
        require(!(sourceInterval.durationMinutes == null || targetInterval.durationMinutes == null)) { "Calendar candles must be aggregated from 1d candles." }
        require(targetInterval.durationMinutes!! > sourceInterval.durationMinutes!!) { "target interval must be greater than source interval." }
        require(targetInterval.durationMinutes!! % sourceInterval.durationMinutes!! == 0) { "target interval must be divisible by source interval." }
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(KlineCandleAggregationService::class.java) }
}
