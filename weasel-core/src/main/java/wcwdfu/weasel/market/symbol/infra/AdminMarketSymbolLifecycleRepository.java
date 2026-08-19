package wcwdfu.weasel.market.symbol.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AdminMarketSymbolLifecycleRepository {

    private static final String CLASSIFIED_LIFECYCLE_CTE = """
        with classified_lifecycle as (
            select
                symbol.id as symbol_id,
                case
                    when symbol.status = 'DELISTED' then 'UNSUPPORTED_COMPLETED'
                    when symbol.missing_observation_count > 0 then 'UNSUPPORTED_CANDIDATE'
                    when symbol.status <> 'TRADING' then 'NOT_TRADING'
                    else 'ACTIVE'
                end as lifecycle_category,
                symbol.exchange,
                symbol.market_type,
                symbol.symbol,
                symbol.display_name,
                symbol.status,
                symbol.provider_status,
                symbol.missing_observation_count,
                symbol.last_missing_observation_date,
                symbol.first_seen_at,
                symbol.last_seen_at,
                latest_delisted.observed_at as status_observed_at,
                case
                    when symbol.status = 'DELISTED' then 3
                    when symbol.missing_observation_count > 0 then 2
                    when symbol.status <> 'TRADING' then 1
                    else 0
                end as category_order,
                case
                    when symbol.status = 'DELISTED' then latest_delisted.observed_at
                    else symbol.last_seen_at
                end as sort_at
            from market_symbol symbol
            left join lateral (
                select history.observed_at
                from market_symbol_status_history history
                where history.market_symbol_id = symbol.id
                  and history.status = 'DELISTED'
                order by history.observed_at desc, history.id desc
                limit 1
            ) latest_delisted on symbol.status = 'DELISTED'
            where symbol.asset_class = :assetClass
              and symbol.exchange = :exchange
        )
        """;

    private static final String CATEGORY_FILTER = """
        (:category = 'ALL'
         or (:category = 'ACTIVE' and symbol.status = 'TRADING' and symbol.missing_observation_count = 0)
         or (:category = 'NOT_TRADING'
             and symbol.status not in ('TRADING', 'DELISTED')
             and symbol.missing_observation_count = 0)
         or (:category = 'UNSUPPORTED_CANDIDATE' and symbol.status <> 'DELISTED' and symbol.missing_observation_count > 0)
         or (:category = 'UNSUPPORTED_COMPLETED' and symbol.status = 'DELISTED'))
        """;

    private static final String FIND_ITEMS_SQL = CLASSIFIED_LIFECYCLE_CTE + """
        select
            symbol_id,
            lifecycle_category,
            exchange,
            market_type,
            symbol,
            display_name,
            status,
            provider_status,
            missing_observation_count,
            last_missing_observation_date,
            first_seen_at,
            last_seen_at,
            status_observed_at
        from classified_lifecycle
        where (:category = 'ALL' or lifecycle_category = :category)
        order by category_order, sort_at desc nulls last, symbol_id desc
        limit :limit offset :offset
        """;

    private static final String COUNT_ITEMS_SQL = """
        select count(*)
        from market_symbol symbol
        where symbol.asset_class = :assetClass
          and symbol.exchange = :exchange
          and """ + CATEGORY_FILTER;

    private static final String COUNT_CATEGORIES_SQL = """
        select
            count(*) filter (
                where symbol.status = 'TRADING' and symbol.missing_observation_count = 0
            ) as active_count,
            count(*) filter (
                where symbol.status not in ('TRADING', 'DELISTED') and symbol.missing_observation_count = 0
            ) as not_trading_count,
            count(*) filter (
                where symbol.status <> 'DELISTED' and symbol.missing_observation_count > 0
            ) as unsupported_candidate_count,
            count(*) filter (
                where symbol.status = 'DELISTED'
            ) as unsupported_completed_count
        from market_symbol symbol
        where symbol.asset_class = :assetClass
          and symbol.exchange = :exchange
        """;

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public AdminMarketSymbolLifecycleRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Page<LifecycleItem> findCurrent(
        String assetClass,
        String exchange,
        String category,
        Pageable pageable
    ) {
        MapSqlParameterSource parameters = parameters(
            assetClass,
            exchange
        ).addValue("category", category)
            .addValue("limit", pageable.getPageSize())
            .addValue("offset", pageable.getOffset());
        List<LifecycleItem> items = jdbcTemplate.query(FIND_ITEMS_SQL, parameters, this::lifecycleItem);
        Long total = jdbcTemplate.queryForObject(COUNT_ITEMS_SQL, parameters, Long.class);
        return new PageImpl<>(items, pageable, total == null ? 0 : total);
    }

    public LifecycleCounts countCurrentByCategory(
        String assetClass,
        String exchange
    ) {
        LifecycleCounts counts = jdbcTemplate.queryForObject(
            COUNT_CATEGORIES_SQL,
            parameters(assetClass, exchange),
            (resultSet, rowNumber) -> new LifecycleCounts(
                resultSet.getLong("active_count"),
                resultSet.getLong("not_trading_count"),
                resultSet.getLong("unsupported_candidate_count"),
                resultSet.getLong("unsupported_completed_count")
            )
        );
        return counts == null ? new LifecycleCounts(0, 0, 0, 0) : counts;
    }

    private MapSqlParameterSource parameters(
        String assetClass,
        String exchange
    ) {
        return new MapSqlParameterSource()
            .addValue("assetClass", assetClass)
            .addValue("exchange", exchange);
    }

    private LifecycleItem lifecycleItem(ResultSet resultSet, int rowNumber) throws SQLException {
        return new LifecycleItem(
            resultSet.getLong("symbol_id"),
            resultSet.getString("lifecycle_category"),
            resultSet.getString("exchange"),
            resultSet.getString("market_type"),
            resultSet.getString("symbol"),
            resultSet.getString("display_name"),
            resultSet.getString("status"),
            resultSet.getString("provider_status"),
            resultSet.getInt("missing_observation_count"),
            resultSet.getObject("last_missing_observation_date", LocalDate.class),
            instant(resultSet, "first_seen_at"),
            instant(resultSet, "last_seen_at"),
            instant(resultSet, "status_observed_at")
        );
    }

    private Instant instant(ResultSet resultSet, String column) throws SQLException {
        Timestamp timestamp = resultSet.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record LifecycleCounts(
        long activeSymbolCount,
        long notTradingSymbolCount,
        long unsupportedCandidateCount,
        long unsupportedCompletedCount
    ) {
    }

    public record LifecycleItem(
        Long symbolId,
        String lifecycleCategory,
        String exchange,
        String marketType,
        String symbol,
        String displayName,
        String status,
        String providerStatus,
        int missingObservationCount,
        LocalDate lastMissingObservationDate,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant statusObservedAt
    ) {
    }
}
