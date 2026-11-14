package wcwdfu.weasel.market.collection.infra

import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile

interface DailyMarketDataExpectedFileRepository : JpaRepository<DailyMarketDataExpectedFile, Long> {
    @EntityGraph(attributePaths = ["dailyRun", "symbolRun", "marketSymbol", "marketDataFile"])
    fun findAllByDailyRunIdOrderByIdAsc(dailyRunId: Long?): MutableList<DailyMarketDataExpectedFile>

    @EntityGraph(attributePaths = ["dailyRun", "symbolRun", "marketSymbol", "marketDataFile"])
    fun findAllBySymbolRunIdOrderByIdAsc(symbolRunId: Long?): MutableList<DailyMarketDataExpectedFile>
}
