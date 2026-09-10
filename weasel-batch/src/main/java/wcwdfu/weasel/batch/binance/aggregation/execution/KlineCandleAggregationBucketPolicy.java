package wcwdfu.weasel.batch.binance.aggregation.execution;

import lombok.RequiredArgsConstructor;
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod;
import wcwdfu.weasel.market.candle.domain.KlineInterval;

@RequiredArgsConstructor
enum KlineCandleAggregationBucketPolicy {
    EPOCH(
        "",
        "",
        "to_timestamp(floor(extract(epoch from c.open_time) / :targetSeconds) * :targetSeconds)"
    ),
    UTC_MONDAY(
        "",
        "",
        "date_trunc('week', c.open_time at time zone 'UTC') at time zone 'UTC'"
    ),
    UTC_MONTH("", "", "date_trunc('month', c.open_time at time zone 'UTC') at time zone 'UTC'"),
    UTC_YEAR("", "", "date_trunc('year', c.open_time at time zone 'UTC') at time zone 'UTC'"),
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

    static KlineCandleAggregationBucketPolicy from(KlineInterval sourceInterval, KlineInterval targetInterval) {
        if ("1d".equals(sourceInterval.getCode()) && "1M".equals(targetInterval.getCode())) return UTC_MONTH;
        if ("1d".equals(sourceInterval.getCode()) && "1y".equals(targetInterval.getCode())) return UTC_YEAR;
        if ("1d".equals(sourceInterval.getCode()) && "3d".equals(targetInterval.getCode())) {
            return SYMBOL_FIRST_SOURCE_OPEN;
        }
        if ("1d".equals(sourceInterval.getCode()) && "1w".equals(targetInterval.getCode())) {
            return UTC_MONDAY;
        }
        return EPOCH;
    }

    String anchorCtePrefix() {
        return anchorCtePrefix;
    }

    String anchorJoin() {
        return anchorJoin;
    }

    String bucketExpression() {
        return bucketExpression;
    }

    CalendarCandlePeriod calendarPeriod() {
        return switch (this) {
            case UTC_MONDAY -> CalendarCandlePeriod.WEEK;
            case UTC_MONTH -> CalendarCandlePeriod.MONTH;
            case UTC_YEAR -> CalendarCandlePeriod.YEAR;
            default -> null;
        };
    }

    String bucketEndExpression() {
        CalendarCandlePeriod period = calendarPeriod();
        if (period == null) return "bucket_open_time + (:targetSeconds * interval '1 second')";
        return "((bucket_open_time at time zone 'UTC') + interval '1 %s') at time zone 'UTC'"
            .formatted(period.sqlUnit());
    }

    String completeExpression() {
        if (calendarPeriod() == null) return "true";
        return """
            count(*) = extract(epoch from (bucket_end_time - bucket_open_time)) / 86400
            and min(open_time) = bucket_open_time
            and max(open_time) = bucket_end_time - interval '24 hours'
            """;
    }

    String groupFilter() {
        if (calendarPeriod() != null) return "";
        return """
            having count(*) = :expectedSourceCount
               and min(open_time) = bucket_open_time
               and max(open_time) = bucket_open_time + (:lastSourceOffsetSeconds * interval '1 second')
            """;
    }
}
