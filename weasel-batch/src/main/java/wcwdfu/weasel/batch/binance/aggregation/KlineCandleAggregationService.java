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
        AggregationBucketPolicy bucketPolicy = bucketPolicy(sourceInterval, targetInterval);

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

        int affectedRows = jdbcTemplate.update("""
            with %s
            source_candles as (
                select
                    c.*,
                    %s as bucket_open_time
                from kline_candle c
                join market_symbol ms on ms.id = c.market_symbol_id
                %s
                where c.interval_code = :sourceInterval
                  and c.open_time >= :startTime
                  and c.open_time < :sourceEndTime
                  and ms.exchange = 'BINANCE'
                  and (:marketTypesEmpty = true or ms.market_type in (:marketTypes))
                  and (:symbolsEmpty = true or ms.symbol in (:symbols))
                  and (:quoteAssetsEmpty = true or ms.quote_asset in (:quoteAssets))
            ),
            completed_groups as (
                select
                    market_symbol_id,
                    bucket_open_time,
                    max(close_time) as close_time,
                    min(source_open_time) as source_open_time,
                    max(source_close_time) as source_close_time,
                    (array_agg(source_time_unit order by open_time))[1] as source_time_unit,
                    (array_agg(open_price order by open_time))[1] as open_price,
                    max(high_price) as high_price,
                    min(low_price) as low_price,
                    (array_agg(close_price order by open_time desc))[1] as close_price,
                    sum(volume) as volume,
                    sum(quote_asset_volume) as quote_asset_volume,
                    case
                        when count(trade_count) = 0 then null
                        else sum(trade_count)::integer
                    end as trade_count,
                    sum(taker_buy_base_volume) as taker_buy_base_volume,
                    sum(taker_buy_quote_volume) as taker_buy_quote_volume
                from source_candles
                group by market_symbol_id, bucket_open_time
                having count(*) = :expectedSourceCount
                   and min(open_time) = bucket_open_time
                   and max(open_time) = bucket_open_time + (:lastSourceOffsetSeconds * interval '1 second')
            )
            insert into kline_candle (
                market_symbol_id,
                interval_code,
                open_time,
                close_time,
                source_open_time,
                source_close_time,
                source_time_unit,
                open_price,
                high_price,
                low_price,
                close_price,
                volume,
                quote_asset_volume,
                trade_count,
                taker_buy_base_volume,
                taker_buy_quote_volume,
                source_file_id,
                created_at,
                updated_at
            )
            select
                market_symbol_id,
                :targetInterval,
                bucket_open_time,
                close_time,
                source_open_time,
                source_close_time,
                source_time_unit,
                open_price,
                high_price,
                low_price,
                close_price,
                volume,
                quote_asset_volume,
                trade_count,
                taker_buy_base_volume,
                taker_buy_quote_volume,
                null,
                current_timestamp,
                current_timestamp
            from completed_groups
            where bucket_open_time >= :startTime
              and bucket_open_time < :endTime
            on conflict (market_symbol_id, interval_code, open_time)
            do update set
                close_time = excluded.close_time,
                source_open_time = excluded.source_open_time,
                source_close_time = excluded.source_close_time,
                source_time_unit = excluded.source_time_unit,
                open_price = excluded.open_price,
                high_price = excluded.high_price,
                low_price = excluded.low_price,
                close_price = excluded.close_price,
                volume = excluded.volume,
                quote_asset_volume = excluded.quote_asset_volume,
                trade_count = excluded.trade_count,
                taker_buy_base_volume = excluded.taker_buy_base_volume,
                taker_buy_quote_volume = excluded.taker_buy_quote_volume,
                source_file_id = null,
                updated_at = current_timestamp
            """.formatted(
            bucketPolicy.anchorCtePrefix(),
            bucketPolicy.bucketExpression(),
            bucketPolicy.anchorJoin()
        ), parameters);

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

    private AggregationBucketPolicy bucketPolicy(KlineInterval sourceInterval, KlineInterval targetInterval) {
        if ("1d".equals(sourceInterval.getCode()) && "3d".equals(targetInterval.getCode())) {
            return AggregationBucketPolicy.SYMBOL_FIRST_SOURCE_OPEN;
        }
        if ("1d".equals(sourceInterval.getCode()) && "1w".equals(targetInterval.getCode())) {
            return AggregationBucketPolicy.UTC_MONDAY;
        }
        return AggregationBucketPolicy.EPOCH;
    }

    private enum AggregationBucketPolicy {
        EPOCH(
            "",
            "",
            "to_timestamp(floor(extract(epoch from c.open_time) / :targetSeconds) * :targetSeconds)"
        ),
        UTC_MONDAY(
            "",
            "",
            """
                to_timestamp(
                    floor((extract(epoch from c.open_time) - :weekAnchorOffsetSeconds) / :targetSeconds)
                    * :targetSeconds
                    + :weekAnchorOffsetSeconds
                )
                """
        ),
        SYMBOL_FIRST_SOURCE_OPEN(
            """
                symbol_anchors as (
                    select
                        c.market_symbol_id,
                        min(c.open_time) as anchor_open_time
                    from kline_candle c
                    join market_symbol ms on ms.id = c.market_symbol_id
                    where c.interval_code = :sourceInterval
                      and ms.exchange = 'BINANCE'
                      and (:marketTypesEmpty = true or ms.market_type in (:marketTypes))
                      and (:symbolsEmpty = true or ms.symbol in (:symbols))
                      and (:quoteAssetsEmpty = true or ms.quote_asset in (:quoteAssets))
                    group by c.market_symbol_id
                ),
                """,
            "join symbol_anchors sa on sa.market_symbol_id = c.market_symbol_id",
            """
                to_timestamp(
                    floor((extract(epoch from c.open_time) - extract(epoch from sa.anchor_open_time)) / :targetSeconds)
                    * :targetSeconds
                    + extract(epoch from sa.anchor_open_time)
                )
                """
        );

        private final String anchorCtePrefix;
        private final String anchorJoin;
        private final String bucketExpression;

        AggregationBucketPolicy(String anchorCtePrefix, String anchorJoin, String bucketExpression) {
            this.anchorCtePrefix = anchorCtePrefix;
            this.anchorJoin = anchorJoin;
            this.bucketExpression = bucketExpression;
        }

        private String anchorCtePrefix() {
            return anchorCtePrefix;
        }

        private String anchorJoin() {
            return anchorJoin;
        }

        private String bucketExpression() {
            return bucketExpression;
        }
    }
}
