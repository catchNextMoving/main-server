package wcwdfu.weasel.market.datafile.infra;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;

public interface MarketDataFileRepository extends JpaRepository<MarketDataFile, Long> {

    Optional<MarketDataFile> findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
        Long marketSymbolId,
        MarketDataType dataType,
        String interval,
        MarketDataPeriodType periodType,
        LocalDate periodStart
    );

    @Query(
        value = """
            select f.id
            from market_data_file f
            join market_symbol ms on ms.id = f.market_symbol_id
            where f.status in (:statuses)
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
            for update of f skip locked
            """,
        nativeQuery = true
    )
    List<Long> claimQueueIds(
        @Param("statuses") List<String> statuses,
        @Param("marketTypes") List<String> marketTypes,
        @Param("marketTypesEmpty") boolean marketTypesEmpty,
        @Param("symbols") List<String> symbols,
        @Param("symbolsEmpty") boolean symbolsEmpty,
        @Param("quoteAssets") List<String> quoteAssets,
        @Param("quoteAssetsEmpty") boolean quoteAssetsEmpty,
        @Param("intervals") List<String> intervals,
        @Param("intervalsEmpty") boolean intervalsEmpty,
        @Param("periodType") String periodType,
        @Param("periodTypeEmpty") boolean periodTypeEmpty,
        @Param("periodStart") LocalDate periodStart,
        @Param("periodEndExclusive") LocalDate periodEndExclusive,
        @Param("periodRangeEmpty") boolean periodRangeEmpty,
        @Param("limit") int limit
    );

    @Query("""
        select f
        from MarketDataFile f
        join fetch f.marketSymbol
        where f.id in :ids
        order by f.periodStart asc, f.id asc
        """)
    List<MarketDataFile> findClaimedQueueByIdIn(
        @Param("ids") List<Long> ids
    );
}
