package wcwdfu.weasel.batch.binance.aggregation;

final class KlineCandleAggregationSql {

    private KlineCandleAggregationSql() {
    }

    static String upsertSql(KlineCandleAggregationBucketPolicy bucketPolicy) {
        return """
            with %s
            source_candles as (
                select
                    c.*,
                    %s as bucket_open_time
                from kline_candle c
                join market_symbol ms on ms.id = c.market_symbol_id
                %s
                where c.interval_code = :sourceInterval
                  and c.is_complete = true
                  and c.close_time < current_timestamp
                  and c.open_time >= :sourceStartTime
                  and c.open_time < :sourceEndTime
                  and ms.exchange = 'BINANCE'
                  and (:marketTypesEmpty = true or ms.market_type in (:marketTypes))
                  and (:symbolsEmpty = true or ms.symbol in (:symbols))
                  and (:quoteAssetsEmpty = true or ms.quote_asset in (:quoteAssets))
            ),
            bucketed_candles as (
                select source_candles.*, %s as bucket_end_time
                from source_candles
            ),
            aggregated_groups as (
                select
                    market_symbol_id,
                    bucket_open_time,
                    bucket_end_time,
                    (%s) as is_complete,
                    max(close_time) as close_time,
                    (extract(epoch from min(open_time)) * 1000000)::bigint as source_open_time,
                    (extract(epoch from max(close_time)) * 1000000)::bigint as source_close_time,
                    'MICROSECONDS' as source_time_unit,
                    (array_agg(open_price order by open_time))[1] as open_price,
                    max(high_price) as high_price,
                    min(low_price) as low_price,
                    (array_agg(close_price order by open_time desc))[1] as close_price,
                    sum(volume) as volume,
                    sum(quote_asset_volume) as quote_asset_volume,
                    case
                        when count(coalesce(trade_count, legacy_trade_count)) = 0 then null
                        else sum(coalesce(trade_count, legacy_trade_count))::bigint
                    end as trade_count,
                    sum(taker_buy_base_volume) as taker_buy_base_volume,
                    sum(taker_buy_quote_volume) as taker_buy_quote_volume
                from bucketed_candles
                group by market_symbol_id, bucket_open_time, bucket_end_time
                %s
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
                is_complete,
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
                is_complete,
                current_timestamp,
                current_timestamp
            from aggregated_groups
            where bucket_open_time < :rangeEndTime
              and bucket_end_time > :rangeStartTime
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
                legacy_trade_count = null,
                taker_buy_base_volume = excluded.taker_buy_base_volume,
                taker_buy_quote_volume = excluded.taker_buy_quote_volume,
                source_file_id = null,
                is_complete = excluded.is_complete,
                updated_at = current_timestamp
            where excluded.close_time >= kline_candle.close_time
            """.formatted(
            bucketPolicy.anchorCtePrefix(),
            bucketPolicy.bucketExpression(),
            bucketPolicy.anchorJoin(),
            bucketPolicy.bucketEndExpression(),
            bucketPolicy.completeExpression(),
            bucketPolicy.groupFilter()
        );
    }
}
