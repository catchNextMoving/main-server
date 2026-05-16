package wcwdfu.weasel.market.datafile.infra;

import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public interface MarketDataFileRepository extends JpaRepository<MarketDataFile, Long> {

    Optional<MarketDataFile> findByExchangeAndMarketTypeAndDataTypeAndSymbolAndIntervalAndPeriodTypeAndPeriodStart(
        Exchange exchange,
        MarketType marketType,
        MarketDataType dataType,
        String symbol,
        String interval,
        MarketDataPeriodType periodType,
        LocalDate periodStart
    );
}
