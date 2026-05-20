package wcwdfu.weasel.market.datafile.infra;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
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

    @Query("""
        select f
        from MarketDataFile f
        join fetch f.marketSymbol
        where f.status = :status
        order by f.periodStart asc, f.id asc
        """)
    List<MarketDataFile> findQueueByStatus(
        @Param("status") MarketDataFileStatus status,
        Pageable pageable
    );
}
