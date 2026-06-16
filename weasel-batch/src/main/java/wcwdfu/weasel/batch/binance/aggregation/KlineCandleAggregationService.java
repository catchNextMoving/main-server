package wcwdfu.weasel.batch.binance.aggregation;

import java.sql.Timestamp;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationRequest;
import wcwdfu.weasel.batch.binance.dto.KlineCandleAggregationResult;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Service
public class KlineCandleAggregationService {

    private static final Logger log = LoggerFactory.getLogger(KlineCandleAggregationService.class);
    private static final int WEEK_ANCHOR_OFFSET_SECONDS = 4 * 24 * 60 * 60;

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final KlineIntervalRepository intervalRepository;

    public KlineCandleAggregationService(
        NamedParameterJdbcTemplate jdbcTemplate,
        KlineIntervalRepository intervalRepository
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.intervalRepository = intervalRepository;
    }

    public KlineCandleAggregationResult aggregate(KlineCandleAggregationRequest request) {
        KlineInterval sourceInterval = findInterval(request.sourceInterval());
        int affectedRowCount = 0;

        for (String targetIntervalCode : request.targetIntervals()) {
            KlineInterval targetInterval = findInterval(targetIntervalCode);
            validateIntervalPair(sourceInterval, targetInterval);
            affectedRowCount += aggregateTargetInterval(request, sourceInterval, targetInterval);
        }

        log.info(
            "Completed kline candle aggregation. marketTypes={}, symbols={}, quoteAssets={}, sourceInterval={}, targetIntervals={}, startMonth={}, endMonth={}, affectedRowCount={}",
            request.marketTypes(),
            request.symbols(),
            request.quoteAssets(),
            request.sourceInterval(),
            request.targetIntervals(),
            request.startMonth(),
            request.endMonth(),
            affectedRowCount
        );
        return new KlineCandleAggregationResult(affectedRowCount);
    }

    private int aggregateTargetInterval(
        KlineCandleAggregationRequest request,
        KlineInterval sourceInterval,
        KlineInterval targetInterval
    ) {
        int expectedSourceCount = targetInterval.getDurationMinutes() / sourceInterval.getDurationMinutes();
        int targetSeconds = targetInterval.getDurationMinutes() * 60;
        int lastSourceOffsetSeconds = (expectedSourceCount - 1) * sourceInterval.getDurationMinutes() * 60;
        KlineCandleAggregationBucketPolicy bucketPolicy = KlineCandleAggregationBucketPolicy.from(
            sourceInterval,
            targetInterval
        );

        MapSqlParameterSource parameters = new MapSqlParameterSource()
            .addValue("sourceInterval", sourceInterval.getCode())
            .addValue("targetInterval", targetInterval.getCode())
            .addValue("targetSeconds", targetSeconds)
            .addValue("expectedSourceCount", expectedSourceCount)
            .addValue("lastSourceOffsetSeconds", lastSourceOffsetSeconds)
            .addValue("weekAnchorOffsetSeconds", WEEK_ANCHOR_OFFSET_SECONDS)
            .addValue("startTime", Timestamp.from(request.startMonth().atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)))
            .addValue(
                "endTime",
                Timestamp.from(request.endMonth().plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC))
            )
            .addValue(
                "sourceEndTime",
                Timestamp.from(
                    request.endMonth()
                        .plusMonths(1)
                        .atDay(1)
                        .atStartOfDay()
                        .plusSeconds(lastSourceOffsetSeconds)
                        .toInstant(ZoneOffset.UTC)
                )
            )
            .addValue("marketTypes", enumFilterValues(request.marketTypes()))
            .addValue("marketTypesEmpty", request.marketTypes().isEmpty())
            .addValue("symbols", stringFilterValues(request.symbols()))
            .addValue("symbolsEmpty", request.symbols().isEmpty())
            .addValue("quoteAssets", stringFilterValues(request.quoteAssets()))
            .addValue("quoteAssetsEmpty", request.quoteAssets().isEmpty());

        int affectedRows = jdbcTemplate.update(KlineCandleAggregationSql.upsertSql(bucketPolicy), parameters);

        log.info(
            "Aggregated kline candles. sourceInterval={}, targetInterval={}, bucketPolicy={}, expectedSourceCount={}, startMonth={}, endMonth={}, affectedRows={}",
            sourceInterval.getCode(),
            targetInterval.getCode(),
            bucketPolicy.name(),
            expectedSourceCount,
            request.startMonth(),
            request.endMonth(),
            affectedRows
        );
        return affectedRows;
    }

    private KlineInterval findInterval(String code) {
        return intervalRepository.findById(code)
            .orElseThrow(() -> new IllegalArgumentException("Unsupported kline interval: " + code));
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
        if (targetInterval.getDurationMinutes() <= sourceInterval.getDurationMinutes()) {
            throw new IllegalArgumentException("target interval must be greater than source interval.");
        }
        if (targetInterval.getDurationMinutes() % sourceInterval.getDurationMinutes() != 0) {
            throw new IllegalArgumentException("target interval must be divisible by source interval.");
        }
    }

}
