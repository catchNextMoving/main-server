package wcwdfu.weasel.market.datafile.infra;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;

public interface MarketDataFileRepository extends JpaRepository<MarketDataFile, Long> {

    Optional<MarketDataFile> findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
        Long marketSymbolId,
        MarketDataType dataType,
        String interval,
        MarketDataPeriodType periodType,
        LocalDate periodStart
    );
}
