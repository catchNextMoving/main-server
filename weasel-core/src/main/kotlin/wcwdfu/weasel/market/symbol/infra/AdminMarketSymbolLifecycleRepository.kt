package wcwdfu.weasel.market.symbol.infra

import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate

@Repository
class AdminMarketSymbolLifecycleRepository(private val jdbcTemplate: NamedParameterJdbcTemplate) {
    fun findCurrent(
        assetClass: String?,
        exchange: String?,
        category: String?,
        pageable: Pageable
    ): Page<LifecycleItem> {
        val parameters = parameters(
            assetClass,
            exchange
        ).addValue("category", category)
            .addValue("limit", pageable.getPageSize())
            .addValue("offset", pageable.getOffset())
        val items = jdbcTemplate.query<LifecycleItem>(
            FIND_ITEMS_SQL,
            parameters,
            RowMapper { resultSet: ResultSet?, rowNumber: Int -> this.lifecycleItem(resultSet!!, rowNumber) })
        val total = jdbcTemplate.queryForObject<Long>(COUNT_ITEMS_SQL, parameters, Long::class.java)
        return PageImpl<LifecycleItem>(items, pageable, if (total == null) 0 else total)
    }

    fun countCurrentByCategory(
        assetClass: String?,
        exchange: String?
    ): LifecycleCounts {
        val counts = jdbcTemplate.queryForObject<LifecycleCounts>(
            COUNT_CATEGORIES_SQL,
            parameters(assetClass, exchange),
            RowMapper { resultSet: ResultSet?, rowNumber: Int ->
                LifecycleCounts(
                    resultSet!!.getLong("active_count"),
                    resultSet.getLong("not_trading_count"),
                    resultSet.getLong("unsupported_candidate_count"),
                    resultSet.getLong("unsupported_completed_count")
                )
            }
        )
        return if (counts == null) LifecycleCounts(0, 0, 0, 0) else counts
    }

    private fun parameters(
        assetClass: String?,
        exchange: String?
    ): MapSqlParameterSource {
        return MapSqlParameterSource()
            .addValue("assetClass", assetClass)
            .addValue("exchange", exchange)
    }

    @kotlin.Throws(SQLException::class)
    private fun lifecycleItem(resultSet: ResultSet, rowNumber: Int): LifecycleItem {
        return LifecycleItem(
            resultSet.getLong("symbol_id"),
            resultSet.getString("lifecycle_category"),
            resultSet.getString("exchange"),
            resultSet.getString("market_type"),
            resultSet.getString("symbol"),
            resultSet.getString("display_name"),
            resultSet.getString("status"),
            resultSet.getString("provider_status"),
            resultSet.getInt("missing_observation_count"),
            resultSet.getObject<LocalDate?>("last_missing_observation_date", LocalDate::class.java),
            instant(resultSet, "first_seen_at"),
            instant(resultSet, "last_seen_at"),
            instant(resultSet, "status_observed_at")
        )
    }

    @kotlin.Throws(SQLException::class)
    private fun instant(resultSet: ResultSet, column: String?): Instant? {
        val timestamp = resultSet.getTimestamp(column)
        return if (timestamp == null) null else timestamp.toInstant()
    }

    @kotlin.jvm.JvmRecord
    data class LifecycleCounts(
        val activeSymbolCount: Long,
        val notTradingSymbolCount: Long,
        val unsupportedCandidateCount: Long,
        val unsupportedCompletedCount: Long
    )

    @kotlin.jvm.JvmRecord
    data class LifecycleItem(
        val symbolId: Long?,
        val lifecycleCategory: String?,
        val exchange: String?,
        val marketType: String?,
        val symbol: String?,
        val displayName: String?,
        val status: String?,
        val providerStatus: String?,
        val missingObservationCount: Int,
        val lastMissingObservationDate: LocalDate?,
        val firstSeenAt: Instant?,
        val lastSeenAt: Instant?,
        val statusObservedAt: Instant?
    )

    companion object {
        private val CLASSIFIED_LIFECYCLE_CTE: String = """with classified_lifecycle as (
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
)"""

        private val CATEGORY_FILTER: String = """(:category = 'ALL'
 or (:category = 'ACTIVE' and symbol.status = 'TRADING' and symbol.missing_observation_count = 0)
 or (:category = 'NOT_TRADING'
     and symbol.status not in ('TRADING', 'DELISTED')
     and symbol.missing_observation_count = 0)
 or (:category = 'UNSUPPORTED_CANDIDATE' and symbol.status <> 'DELISTED' and symbol.missing_observation_count > 0)
 or (:category = 'UNSUPPORTED_COMPLETED' and symbol.status = 'DELISTED'))"""

        private val FIND_ITEMS_SQL = CLASSIFIED_LIFECYCLE_CTE + """select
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
limit :limit offset :offset"""

        private val COUNT_ITEMS_SQL = """select count(*)
from market_symbol symbol
where symbol.asset_class = :assetClass
  and symbol.exchange = :exchange
  and """ + CATEGORY_FILTER

        private val COUNT_CATEGORIES_SQL: String = """select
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
  and symbol.exchange = :exchange"""
    }
}
