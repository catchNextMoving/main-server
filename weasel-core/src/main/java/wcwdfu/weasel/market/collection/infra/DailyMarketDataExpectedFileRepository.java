package wcwdfu.weasel.market.collection.infra;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;

public interface DailyMarketDataExpectedFileRepository extends JpaRepository<DailyMarketDataExpectedFile, Long> {

    @EntityGraph(attributePaths = {"dailyRun", "symbolRun", "marketSymbol", "marketDataFile"})
    List<DailyMarketDataExpectedFile> findAllByDailyRunIdOrderByIdAsc(Long dailyRunId);

    @EntityGraph(attributePaths = {"dailyRun", "symbolRun", "marketSymbol", "marketDataFile"})
    List<DailyMarketDataExpectedFile> findAllBySymbolRunIdOrderByIdAsc(Long symbolRunId);
}
