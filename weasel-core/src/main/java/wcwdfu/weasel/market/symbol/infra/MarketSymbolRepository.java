package wcwdfu.weasel.market.symbol.infra;

import java.time.Instant;
import java.util.Optional;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

public interface MarketSymbolRepository extends JpaRepository<MarketSymbol, Long> {

    Optional<MarketSymbol> findByListingId(String listingId);

    Optional<MarketSymbol> findByExchangeAndMarketTypeAndSymbol(
        String exchange,
        String marketType,
        String symbol
    );

    List<MarketSymbol> findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc();

    List<MarketSymbol> findAllByExchangeAndMarketType(String exchange, String marketType);

    @Query("""
        select min(ms.firstSeenAt)
        from MarketSymbol ms
        where ms.exchange = 'BINANCE'
          and ms.marketType = :marketType
        """)
    Optional<Instant> findBinanceCatalogObservationStartedAt(@Param("marketType") String marketType);

    @Query(value = """
        with ordered_history as (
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
        order by ms.market_type, ms.symbol
        """, nativeQuery = true)
    List<MarketSymbol> findDailyCollectionCandidates(
        @Param("marketTypes") List<String> marketTypes,
        @Param("symbols") List<String> symbols,
        @Param("symbolsEmpty") boolean symbolsEmpty,
        @Param("quoteAssets") List<String> quoteAssets,
        @Param("targetStart") Instant targetStart,
        @Param("targetEnd") Instant targetEnd
    );
}
