package wcwdfu.weasel.market.symbol.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import java.time.Instant
import java.util.*

interface MarketSymbolRepository : JpaRepository<MarketSymbol, Long> {
    fun findByListingId(listingId: String?): Optional<MarketSymbol>

    fun findByExchangeAndMarketTypeAndSymbol(
        exchange: String?,
        marketType: String?,
        symbol: String?
    ): Optional<MarketSymbol>

    fun findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc(): MutableList<MarketSymbol>

    fun findAllByExchangeAndMarketType(exchange: String?, marketType: String?): MutableList<MarketSymbol>

    @Query(
        """select min(ms.firstSeenAt)
from MarketSymbol ms
where ms.exchange = 'BINANCE'
  and ms.marketType = :marketType"""
    )
    fun findBinanceCatalogObservationStartedAt(@Param("marketType") marketType: String?): Optional<Instant>

    @Query(
        value = """with ordered_history as (
    select
        h.market_symbol_id,
        h.status,
        h.observed_at,
        lead(h.observed_at) over (
            partition by h.market_symbol_id
            order by h.observed_at, h.id
        ) as next_observed_at
    from market_symbol_status_history h
)
select distinct ms.*
from market_symbol ms
left join ordered_history h on h.market_symbol_id = ms.id
where ms.exchange = 'BINANCE'
  and ms.market_type in (:marketTypes)
  and (:symbolsEmpty = true or ms.symbol in (:symbols))
  and ms.quote_asset in (:quoteAssets)
  and (
      ms.status = 'TRADING'
      or (
          h.status = 'TRADING'
          and h.observed_at < :targetEnd
          and coalesce(h.next_observed_at, 'infinity'::timestamptz) > :targetStart
      )
  )
order by ms.market_type, ms.symbol""", nativeQuery = true
    )
    fun findDailyCollectionCandidates(
        @Param("marketTypes") marketTypes: MutableList<String>,
        @Param("symbols") symbols: MutableList<String>,
        @Param("symbolsEmpty") symbolsEmpty: Boolean,
        @Param("quoteAssets") quoteAssets: MutableList<String>,
        @Param("targetStart") targetStart: Instant?,
        @Param("targetEnd") targetEnd: Instant?
    ): MutableList<MarketSymbol>
}
