package wcwdfu.weasel.batch.binance.daily.execution

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.datafile.domain.MarketDataType
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository
import java.time.Clock
import java.time.Instant
import java.util.function.Supplier

@Service
class DailyMarketDataFileService(
    private val expectedFileRepository: DailyMarketDataExpectedFileRepository,
    private val dataFileRepository: MarketDataFileRepository,
    private val clock: Clock
) {

    @Transactional
    fun registerExpectedFiles(symbolRunId: Long?): DailyPipelineFiles {
        val expectedFiles = expectedFileRepository
            .findAllBySymbolRunIdOrderByIdAsc(symbolRunId)
        check(!expectedFiles.isEmpty()) { "Daily symbol pipeline manifest is empty. symbolRunId=" + symbolRunId }

        for (expectedFile in expectedFiles) {
            check(expectedFile.status == DailyMarketDataExpectedFileStatus.READY) { "Daily pipeline cannot register a source file that is not ready." }
            var dataFile = expectedFile.marketDataFile
            if (dataFile == null) {
                dataFile = dataFileRepository
                    .findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
                        expectedFile.marketSymbol!!.id,
                        MarketDataType.KLINES,
                        expectedFile.interval,
                        MarketDataPeriodType.DAILY,
                        expectedFile.dailyRun!!.targetDay
                    )
                    .orElseGet(Supplier {
                        dataFileRepository.save<MarketDataFile>(
                            MarketDataFile(
                                expectedFile.marketSymbol,
                                MarketDataType.KLINES,
                                expectedFile.interval,
                                MarketDataPeriodType.DAILY,
                                expectedFile.dailyRun!!.targetDay,
                                expectedFile.sourceUrl
                            )
                        )
                    })
                check(expectedFile.sourceUrl == dataFile.sourceUrl) { "Daily manifest source URL differs from the registered data file." }
                expectedFile.linkMarketDataFile(dataFile)
            }
        }
        expectedFileRepository.saveAll<DailyMarketDataExpectedFile>(expectedFiles)
        expectedFileRepository.flush()

        return DailyPipelineFiles(
            expectedFiles.stream()
                .map<Long> { file: DailyMarketDataExpectedFile -> file.marketDataFile!!.id }.distinct()
                .toList(),
            expectedFiles.stream()
                .map<String> { file: DailyMarketDataExpectedFile -> file.marketSymbol!!.symbol }.distinct()
                .sorted().toList()
        )
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claimForIngestion(dataFileId: Long?, request: DailyMarketDataPipelineRequest): MarketDataFile? {
        val dataFile = dataFileRepository.findByIdForUpdate(dataFileId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Market data file not found: " + dataFileId) })
        val now = Instant.now(clock)

        if (dataFile.status == MarketDataFileStatus.IMPORTED
            || dataFile.status == MarketDataFileStatus.SKIPPED
        ) { return null }
        if (dataFile.status == MarketDataFileStatus.IMPORTING && dataFile.leaseUntil != null && dataFile.leaseUntil!!
                .isAfter(now)
        ) { return null }
        dataFile.markClaimed(now, now.plus(request.ingestionLeaseDuration))
        return dataFileRepository.saveAndFlush<MarketDataFile>(dataFile)
    }

    fun summarize(dataFileIds: MutableList<Long>): DailyPipelineFileSummary {
        val files: MutableList<MarketDataFile> = dataFileRepository.findAllById(dataFileIds)
        val importedCount = files.stream()
            .filter { file: MarketDataFile -> file.status == MarketDataFileStatus.IMPORTED }
            .count().toInt()
        val failedCount = files.stream()
            .filter { file: MarketDataFile -> file.status == MarketDataFileStatus.FAILED }
            .count().toInt()
        val sourceCandleRowCount = files.stream()
            .filter { file: MarketDataFile -> file.status == MarketDataFileStatus.IMPORTED }
            .mapToLong { file: MarketDataFile ->
                checkNotNull(file.importedRowCount) { "Imported market data file has no imported row count: " + file.id }
                requireNotNull(file.importedRowCount).toLong()
            }
            .sum()
        return DailyPipelineFileSummary(
            dataFileIds.size,
            importedCount,
            failedCount,
            sourceCandleRowCount
        )
    }
}
