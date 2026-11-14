package wcwdfu.weasel.batch.binance.aggregation.execution

import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod
import wcwdfu.weasel.market.candle.domain.KlineInterval

enum class KlineCandleAggregationBucketPolicy(private val anchorCtePrefix: String, private val anchorJoin: String, private val bucketExpression: String) {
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
        """symbol_anchors as (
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
),""",
        "join symbol_anchors sa on sa.market_symbol_id = c.market_symbol_id",
        """to_timestamp(
    floor((extract(epoch from c.open_time) - extract(epoch from sa.anchor_open_time)) / :targetSeconds)
    * :targetSeconds
    + extract(epoch from sa.anchor_open_time)
)"""
    );

    fun anchorCtePrefix(): String { return anchorCtePrefix }

    fun anchorJoin(): String { return anchorJoin }

    fun bucketExpression(): String { return bucketExpression }

    fun calendarPeriod(): CalendarCandlePeriod? {
        return when (this) {
            KlineCandleAggregationBucketPolicy.UTC_MONDAY -> CalendarCandlePeriod.WEEK
            KlineCandleAggregationBucketPolicy.UTC_MONTH -> CalendarCandlePeriod.MONTH
            KlineCandleAggregationBucketPolicy.UTC_YEAR -> CalendarCandlePeriod.YEAR
            else -> null
        }
    }

    fun bucketEndExpression(): String? {
        val period = calendarPeriod()
        if (period == null) return "bucket_open_time + (:targetSeconds * interval '1 second')"
        return "((bucket_open_time at time zone 'UTC') + interval '1 %s') at time zone 'UTC'"
            .format(period.sqlUnit())
    }

    fun completeExpression(): String {
        if (calendarPeriod() == null) return "true"
        return """count(*) = extract(epoch from (bucket_end_time - bucket_open_time)) / 86400
and min(open_time) = bucket_open_time
and max(open_time) = bucket_end_time - interval '24 hours'"""
    }

    fun groupFilter(): String {
        if (calendarPeriod() != null) return ""
        return """having count(*) = :expectedSourceCount
   and min(open_time) = bucket_open_time
   and max(open_time) = bucket_open_time + (:lastSourceOffsetSeconds * interval '1 second')"""
    }

    companion object {
        fun from(sourceInterval: KlineInterval, targetInterval: KlineInterval): KlineCandleAggregationBucketPolicy {
            if ("1d" == sourceInterval.code && "1M" == targetInterval.code) return KlineCandleAggregationBucketPolicy.UTC_MONTH
            if ("1d" == sourceInterval.code && "1y" == targetInterval.code) return KlineCandleAggregationBucketPolicy.UTC_YEAR
            if ("1d" == sourceInterval.code && "3d" == targetInterval.code) {
                return KlineCandleAggregationBucketPolicy.SYMBOL_FIRST_SOURCE_OPEN
            }
            if ("1d" == sourceInterval.code && "1w" == targetInterval.code) {
                return KlineCandleAggregationBucketPolicy.UTC_MONDAY
            }
            return KlineCandleAggregationBucketPolicy.EPOCH
        }
    }
}
