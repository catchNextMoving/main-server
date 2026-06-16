package wcwdfu.weasel.batch.binance.aggregation;

import wcwdfu.weasel.market.candle.domain.KlineInterval;

enum KlineCandleAggregationBucketPolicy {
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

    KlineCandleAggregationBucketPolicy(String anchorCtePrefix, String anchorJoin, String bucketExpression) {
        this.anchorCtePrefix = anchorCtePrefix;
        this.anchorJoin = anchorJoin;
        this.bucketExpression = bucketExpression;
    }

    static KlineCandleAggregationBucketPolicy from(KlineInterval sourceInterval, KlineInterval targetInterval) {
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
}
