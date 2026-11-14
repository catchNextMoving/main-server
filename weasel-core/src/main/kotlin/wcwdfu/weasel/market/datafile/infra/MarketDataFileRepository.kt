package wcwdfu.weasel.market.datafile.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import java.time.Instant
import java.time.LocalDate
import java.util.*

interface MarketDataFileRepository : JpaRepository<MarketDataFile, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from MarketDataFile f join fetch f.marketSymbol where f.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<MarketDataFile>

    fun findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
        marketSymbolId: Long?,
        dataType: MarketDataType?,
        interval: String?,
        periodType: MarketDataPeriodType?,
        periodStart: LocalDate?
    ): Optional<MarketDataFile>

    fun findAllByMarketSymbolIdAndDataTypeAndPeriodTypeAndPeriodStartAndIntervalInOrderByIdAsc(
        marketSymbolId: Long?,
        dataType: MarketDataType?,
        periodType: MarketDataPeriodType?,
        periodStart: LocalDate?,
        intervals: MutableList<String>
    ): MutableList<MarketDataFile>

    @Query(
        value = """select f.id
from market_data_file f
join market_symbol ms on ms.id = f.market_symbol_id
where (
    (
        f.status in (:statuses)
        and f.attempt_count < :maxAttempts
        and (
            f.status <> 'FAILED'
            or f.next_attempt_at is null
            or f.next_attempt_at <= :claimTime
        )
    )
    or (
        f.status = 'IMPORTING'
        and f.lease_until is not null
        and f.lease_until <= :claimTime
    )
  )
  and (:marketTypesEmpty = true or ms.market_type in (:marketTypes))
  and (:symbolsEmpty = true or ms.symbol in (:symbols))
  and (:quoteAssetsEmpty = true or ms.quote_asset in (:quoteAssets))
  and (:intervalsEmpty = true or f.interval_code in (:intervals))
  and (:periodTypeEmpty = true or f.period_type = :periodType)
  and (:periodRangeEmpty = true or (
      f.period_start >= :periodStart
      and f.period_start < :periodEndExclusive
  ))
order by f.period_start asc, f.id asc
limit :limit
for update of f skip locked""", nativeQuery = true
    )
    fun claimQueueIds(
        @Param("statuses") statuses: MutableList<String>,
        @Param("marketTypes") marketTypes: MutableList<String>,
        @Param("marketTypesEmpty") marketTypesEmpty: Boolean,
        @Param("symbols") symbols: MutableList<String>,
        @Param("symbolsEmpty") symbolsEmpty: Boolean,
        @Param("quoteAssets") quoteAssets: MutableList<String>,
        @Param("quoteAssetsEmpty") quoteAssetsEmpty: Boolean,
        @Param("intervals") intervals: MutableList<String>,
        @Param("intervalsEmpty") intervalsEmpty: Boolean,
        @Param("periodType") periodType: String?,
        @Param("periodTypeEmpty") periodTypeEmpty: Boolean,
        @Param("periodStart") periodStart: LocalDate?,
        @Param("periodEndExclusive") periodEndExclusive: LocalDate?,
        @Param("periodRangeEmpty") periodRangeEmpty: Boolean,
        @Param("claimTime") claimTime: Instant?,
        @Param("maxAttempts") maxAttempts: Int,
        @Param("limit") limit: Int
    ): MutableList<Long>

    @Query(
        """select f
from MarketDataFile f
join fetch f.marketSymbol
where f.id in :ids
order by f.periodStart asc, f.id asc"""
    )
    fun findClaimedQueueByIdIn(
        @Param("ids") ids: MutableList<Long>
    ): MutableList<MarketDataFile>
}
