package wcwdfu.weasel.market.symbol.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

@Repository
public class AdminMarketSymbolLifecycleRepository {

    private static final String ALL = "ALL";

    private static final String CLASSIFIED_LIFECYCLE_CTE = """
        with latest_delisted as (
            select distinct on (history.market_symbol_id)
                history.market_symbol_id,
                history.status,
                history.provider_status,
                history.observed_at
            from market_symbol_status_history history
            join market_symbol scoped_symbol on scoped_symbol.id = history.market_symbol_id
            where scoped_symbol.asset_class = :assetClass
              and scoped_symbol.exchange = :exchange
              and history.status = 'DELISTED'
              and history.observed_at >= :observedStart
              and history.observed_at < :observedEnd
            order by history.market_symbol_id, history.observed_at desc, history.id desc
        ), classified_lifecycle as (
            select
                symbol.id as symbol_id,
                case
                    when latest_delisted.market_symbol_id is not null then 'UNSUPPORTED_COMPLETED'
                    when symbol.first_seen_at >= :observedStart
                         and symbol.first_seen_at < :observedEnd then 'NEW'
                    when symbol.status <> 'DELISTED'
                         and symbol.missing_observation_count > 0 then 'UNSUPPORTED_CANDIDATE'
                    when symbol.status <> 'DELISTED'
                         and symbol.missing_observation_count = 0 then 'ACTIVE'
                    else null
                end as lifecycle_category,
                symbol.exchange,
                symbol.market_type,
                symbol.symbol,
                symbol.display_name,
                case
                    when latest_delisted.market_symbol_id is not null then latest_delisted.status
                    else symbol.status
                end as status,
                case
                    when latest_delisted.market_symbol_id is not null then latest_delisted.provider_status
                    else symbol.provider_status
                end as provider_status,
                symbol.missing_observation_count,
                symbol.last_missing_observation_date,
                symbol.first_seen_at,
                symbol.last_seen_at,
                latest_delisted.observed_at as status_observed_at,
                case
                    when latest_delisted.market_symbol_id is not null then 3
                    when symbol.first_seen_at >= :observedStart
                         and symbol.first_seen_at < :observedEnd then 0
                    when symbol.status <> 'DELISTED'
                         and symbol.missing_observation_count > 0 then 2
                    else 1
                end as category_order,
                case
                    when latest_delisted.market_symbol_id is not null then latest_delisted.observed_at
                    when symbol.first_seen_at >= :observedStart
                         and symbol.first_seen_at < :observedEnd then symbol.first_seen_at
                    else symbol.last_seen_at
                end as sort_at
            from market_symbol symbol
            left join latest_delisted on latest_delisted.market_symbol_id = symbol.id
            where symbol.asset_class = :assetClass
              and symbol.exchange = :exchange
              and (
                  :category in ('ALL', 'UNSUPPORTED_COMPLETED')
                  or (
                      :category = 'NEW'
                      and symbol.first_seen_at >= :observedStart
                      and symbol.first_seen_at < :observedEnd
                  )
                  or (
                      :category = 'ACTIVE'
                      and symbol.status <> 'DELISTED'
                      and symbol.missing_observation_count = 0
                      and not (
                          symbol.first_seen_at >= :observedStart
                          and symbol.first_seen_at < :observedEnd
                      )
                  )
                  or (
                      :category = 'UNSUPPORTED_CANDIDATE'
                      and symbol.status <> 'DELISTED'
                      and symbol.missing_observation_count > 0
                      and not (
                          symbol.first_seen_at >= :observedStart
                          and symbol.first_seen_at < :observedEnd
                      )
                  )
              )
        )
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
        where lifecycle_category is not null
          and (:category = 'ALL' or lifecycle_category = :category)
        order by category_order, sort_at desc nulls last, symbol_id desc
        limit :limit offset :offset
        """;

    private static final String COUNT_ITEMS_SQL = CLASSIFIED_LIFECYCLE_CTE + """
        select count(*)
        from classified_lifecycle
        where lifecycle_category is not null
          and (:category = 'ALL' or lifecycle_category = :category)
        """;

    private static final String COUNT_CATEGORIES_SQL = CLASSIFIED_LIFECYCLE_CTE + """
        select lifecycle_category, count(*) as category_count
        from classified_lifecycle
        where lifecycle_category is not null
        group by lifecycle_category
        """;

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public AdminMarketSymbolLifecycleRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Page<LifecycleItem> findAll(
        String assetClass,
        String exchange,
        String category,
        Instant observedStart,
        Instant observedEnd,
        Pageable pageable
    ) {
        MapSqlParameterSource parameters = parameters(
            assetClass,
            exchange,
            observedStart,
            observedEnd
        ).addValue("category", category)
            .addValue("limit", pageable.getPageSize())
            .addValue("offset", pageable.getOffset());
        List<LifecycleItem> items = jdbcTemplate.query(FIND_ITEMS_SQL, parameters, this::lifecycleItem);
        Long total = jdbcTemplate.queryForObject(COUNT_ITEMS_SQL, parameters, Long.class);
        return new PageImpl<>(items, pageable, total == null ? 0 : total);
    }

    public LifecycleCounts countByCategory(
        String assetClass,
        String exchange,
        Instant observedStart,
        Instant observedEnd
    ) {
        Map<LifecycleCategory, Long> counts = new EnumMap<>(LifecycleCategory.class);
        for (LifecycleCategory category : LifecycleCategory.values()) {
            counts.put(category, 0L);
        }
        jdbcTemplate.query(
            COUNT_CATEGORIES_SQL,
            parameters(assetClass, exchange, observedStart, observedEnd),
            (RowCallbackHandler) resultSet -> counts.put(
                LifecycleCategory.valueOf(resultSet.getString("lifecycle_category")),
                resultSet.getLong("category_count")
            )
        );
        return new LifecycleCounts(
            counts.get(LifecycleCategory.NEW),
            counts.get(LifecycleCategory.ACTIVE),
            counts.get(LifecycleCategory.UNSUPPORTED_CANDIDATE),
            counts.get(LifecycleCategory.UNSUPPORTED_COMPLETED)
        );
    }

    private MapSqlParameterSource parameters(
        String assetClass,
        String exchange,
        Instant observedStart,
        Instant observedEnd
    ) {
        return new MapSqlParameterSource()
            .addValue("assetClass", assetClass)
            .addValue("exchange", exchange)
            .addValue("category", ALL)
            .addValue("observedStart", Timestamp.from(observedStart))
            .addValue("observedEnd", Timestamp.from(observedEnd));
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

    public enum LifecycleCategory {
        NEW,
        ACTIVE,
        UNSUPPORTED_CANDIDATE,
        UNSUPPORTED_COMPLETED
    }

    public record LifecycleCounts(
        long newSymbolCount,
        long activeSymbolCount,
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
