package wcwdfu.weasel.batch.binance.aggregation.execution;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationResult;
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
@RequiredArgsConstructor
public class KlineCandleAggregationService {

    private static final Logger log = LoggerFactory.getLogger(KlineCandleAggregationService.class);

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final KlineIntervalRepository intervalRepository;

    public KlineCandleAggregationResult aggregate(KlineCandleAggregationRequest request) {
        if ("1d".equals(request.sourceInterval()) && request.symbols().size() != 1
            && request.targetIntervals().stream().anyMatch(code -> CalendarCandlePeriod.fromCode(code) != null)) {
            return aggregateBySymbol(request);
        }
        KlineInterval sourceInterval = findInterval(request.sourceInterval());
        int affectedRowCount = 0;

        for (String targetIntervalCode : request.targetIntervals()) {
            KlineInterval targetInterval = findInterval(targetIntervalCode);
            validateIntervalPair(sourceInterval, targetInterval);
            affectedRowCount += aggregateTargetInterval(request, sourceInterval, targetInterval);
        }

        log.debug(
            "Completed kline candle aggregation. marketTypes={}, symbols={}, quoteAssets={}, sourceInterval={}, targetIntervals={}, periodType={}, rangeStart={}, rangeEndExclusive={}, affectedRowCount={}",
            request.marketTypes(),
            request.symbols(),
            request.quoteAssets(),
            request.sourceInterval(),
            request.targetIntervals(),
            request.periodType(),
            request.rangeStartInclusive(),
            request.rangeEndExclusive(),
            affectedRowCount
        );
        return new KlineCandleAggregationResult(affectedRowCount);
    }

    private KlineCandleAggregationResult aggregateBySymbol(KlineCandleAggregationRequest request) {
        List<KlineCandleAggregationRequest> symbolRequests = jdbcTemplate.query("""
            select market_type, symbol from market_symbol
            where exchange = 'BINANCE'
              and (:marketTypesEmpty = true or market_type in (:marketTypes))
              and (:symbolsEmpty = true or symbol in (:symbols))
              and (:quoteAssetsEmpty = true or quote_asset in (:quoteAssets))
            order by market_type, symbol
            """, filterParameters(request), (rs, row) -> new KlineCandleAggregationRequest(
                List.of(MarketType.valueOf(rs.getString("market_type"))), List.of(rs.getString("symbol")),
                request.quoteAssets(), request.sourceInterval(), request.targetIntervals(), request.periodFilter()));
        int affectedRows = 0;
        int processedSymbols = 0;
        for (var symbolRequest : symbolRequests) {
            affectedRows += aggregate(symbolRequest).affectedRowCount();
            processedSymbols++;
            if (processedSymbols % 100 == 0 || processedSymbols == symbolRequests.size()) {
                log.info("Calendar candle aggregation progress. processedSymbols={}, totalSymbols={}, affectedRows={}",
                    processedSymbols, symbolRequests.size(), affectedRows);
            }
        }
        return new KlineCandleAggregationResult(affectedRows);
    }

    private int aggregateTargetInterval(
        KlineCandleAggregationRequest request,
        KlineInterval sourceInterval,
        KlineInterval targetInterval
    ) {
        KlineCandleAggregationBucketPolicy bucketPolicy = KlineCandleAggregationBucketPolicy.from(
            sourceInterval,
            targetInterval
        );
        CalendarCandlePeriod calendarPeriod = bucketPolicy.calendarPeriod();
        int expectedSourceCount = calendarPeriod == null
            ? targetInterval.getDurationMinutes() / sourceInterval.getDurationMinutes() : 0;
        int targetSeconds = calendarPeriod == null ? targetInterval.getDurationMinutes() * 60 : 0;
        int lastSourceOffsetSeconds = calendarPeriod == null
            ? (expectedSourceCount - 1) * sourceInterval.getDurationMinutes() * 60 : 0;
        Instant rangeStart = request.rangeStartInclusive().atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant rangeEnd = request.rangeEndExclusive().atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant sourceStart = calendarPeriod == null ? rangeStart.minusSeconds(lastSourceOffsetSeconds)
            : calendarPeriod.start(request.rangeStartInclusive()).atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant sourceEnd = calendarPeriod == null ? rangeEnd.plusSeconds(lastSourceOffsetSeconds)
            : calendarPeriod.endExclusive(request.rangeEndExclusive().minusDays(1))
                .atStartOfDay().toInstant(ZoneOffset.UTC);

        MapSqlParameterSource parameters = filterParameters(request)
            .addValue("sourceInterval", sourceInterval.getCode())
            .addValue("targetInterval", targetInterval.getCode())
            .addValue("targetSeconds", targetSeconds)
            .addValue("expectedSourceCount", expectedSourceCount)
            .addValue("lastSourceOffsetSeconds", lastSourceOffsetSeconds)
            .addValue("rangeStartTime", Timestamp.from(rangeStart))
            .addValue("rangeEndTime", Timestamp.from(rangeEnd))
            .addValue("sourceStartTime", Timestamp.from(sourceStart))
            .addValue("sourceEndTime", Timestamp.from(sourceEnd));

        int affectedRows = jdbcTemplate.update(KlineCandleAggregationSql.upsertSql(bucketPolicy), parameters);

        log.debug(
            "Aggregated kline candles. sourceInterval={}, targetInterval={}, bucketPolicy={}, expectedSourceCount={}, rangeStart={}, rangeEndExclusive={}, affectedRows={}",
            sourceInterval.getCode(),
            targetInterval.getCode(),
            bucketPolicy.name(),
            expectedSourceCount,
            request.rangeStartInclusive(),
            request.rangeEndExclusive(),
            affectedRows
        );
        return affectedRows;
    }

    private KlineInterval findInterval(String code) {
        return intervalRepository.findById(code)
            .orElseThrow(() -> new IllegalArgumentException("Unsupported kline interval: " + code));
    }

    private MapSqlParameterSource filterParameters(KlineCandleAggregationRequest request) {
        return new MapSqlParameterSource()
            .addValue("marketTypes", enumFilterValues(request.marketTypes()))
            .addValue("marketTypesEmpty", request.marketTypes().isEmpty())
            .addValue("symbols", stringFilterValues(request.symbols()))
            .addValue("symbolsEmpty", request.symbols().isEmpty())
            .addValue("quoteAssets", stringFilterValues(request.quoteAssets()))
            .addValue("quoteAssetsEmpty", request.quoteAssets().isEmpty());
    }

    private List<String> enumFilterValues(List<MarketType> values) {
        if (values.isEmpty()) {
            return List.of("__NONE__");
        }
        return values.stream().map(MarketType::name).toList();
    }

    private List<String> stringFilterValues(List<String> values) {
        if (values.isEmpty()) {
            return List.of("__NONE__");
        }
        return values;
    }

    private void validateIntervalPair(KlineInterval sourceInterval, KlineInterval targetInterval) {
        if ("1d".equals(sourceInterval.getCode())
            && CalendarCandlePeriod.fromCode(targetInterval.getCode()) != null) return;
        if (sourceInterval.getDurationMinutes() == null || targetInterval.getDurationMinutes() == null) {
            throw new IllegalArgumentException("Calendar candles must be aggregated from 1d candles.");
        }
        if (targetInterval.getDurationMinutes() <= sourceInterval.getDurationMinutes()) {
            throw new IllegalArgumentException("target interval must be greater than source interval.");
        }
        if (targetInterval.getDurationMinutes() % sourceInterval.getDurationMinutes() != 0) {
            throw new IllegalArgumentException("target interval must be divisible by source interval.");
        }
    }

}
