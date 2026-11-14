package wcwdfu.weasel.batch.binance.daily.preparation

import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRunSummary

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.infra.archive.BinanceKlineFileAvailability
import wcwdfu.weasel.market.collection.domain.*
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import java.time.Duration
import java.time.Instant
import java.util.function.Function
import java.util.function.Supplier
import java.util.stream.Collectors

@Component
class DailyKlineSourceCheckWriter(
    private val runRepository: DailyMarketDataRunRepository,
    private val expectedFileRepository: DailyMarketDataExpectedFileRepository,
    private val symbolRunRepository: DailyMarketDataSymbolRunRepository
) {

    @Transactional
    fun record(
        runId: Long?,
        availabilityByFileId: MutableMap<Long, BinanceKlineFileAvailability>,
        checkErrorsByFileId: MutableMap<Long, String>,
        checkedAt: Instant?,
        retryInterval: Duration
    ): DailyKlineSourceCheckResult {
        val run = runRepository.findByIdForUpdate(runId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Daily market data run not found: " + runId) })
        val expectedFiles = expectedFileRepository
            .findAllByDailyRunIdOrderByIdAsc(runId)
        if (!run.canCheckSource(checkedAt!!)) return result(run, expectedFiles)
        for (expectedFile in expectedFiles) {
            val availability = availabilityByFileId.get(expectedFile.id)
            if (availability != null) {
                expectedFile.recordAvailability(
                    availability.zipAvailable,
                    availability.checksumAvailable,
                    checkedAt
                )
                continue
            }
            val checkError = checkErrorsByFileId.get(expectedFile.id)
            if (checkError != null) expectedFile.recordCheckError(checkError, checkedAt)
        }

        val readyCount = expectedFiles.stream()
            .filter { file: DailyMarketDataExpectedFile -> file.status == DailyMarketDataExpectedFileStatus.READY }
            .count().toInt()
        val checkErrorCount = expectedFiles.stream()
            .filter { file: DailyMarketDataExpectedFile -> file.status == DailyMarketDataExpectedFileStatus.CHECK_ERROR }
            .count().toInt()
        val missingCount = expectedFiles.size - readyCount - checkErrorCount
        val publicationDetected = availabilityByFileId.values.stream()
            .anyMatch { availability: BinanceKlineFileAvailability -> availability.zipAvailable || availability.checksumAvailable }
        run.recordSourceCheck(
            readyCount,
            missingCount,
            checkErrorCount,
            publicationDetected,
            checkedAt,
            retryInterval
        )
        val filesBySymbolRun = expectedFiles.stream()
            .collect(Collectors.groupingBy(Function { obj: DailyMarketDataExpectedFile -> requireNotNull(obj.symbolRun) }))
        for (entry in filesBySymbolRun.entries) {
            val symbolRun: DailyMarketDataSymbolRun = entry.key!!
            if (!symbolRun.canCheckSource(checkedAt)) continue
            val symbolReadyCount = entry.value!!.stream()
                .filter { file: DailyMarketDataExpectedFile -> file.status == DailyMarketDataExpectedFileStatus.READY }
                .count().toInt()
            val symbolCheckErrorCount = entry.value!!.stream()
                .filter { file: DailyMarketDataExpectedFile -> file.status == DailyMarketDataExpectedFileStatus.CHECK_ERROR }
                .count().toInt()
            val symbolMissingCount = entry.value!!.size - symbolReadyCount - symbolCheckErrorCount
            symbolRun.recordSourceCheck(
                symbolReadyCount,
                symbolMissingCount,
                symbolCheckErrorCount,
                run.sourceCheckAttemptCount,
                run.sourcePublicationStartedAt != null,
                run.sourceDelayWarningAttempts,
                run.sourceStaleAttempts,
                checkedAt,
                run.nextSourceCheckAt
            )
        }
        summarizeRun(run, java.util.List.copyOf<DailyMarketDataSymbolRun>(filesBySymbolRun.keys), checkedAt)
        expectedFileRepository.saveAll<DailyMarketDataExpectedFile>(expectedFiles)
        symbolRunRepository.saveAll<DailyMarketDataSymbolRun>(filesBySymbolRun.keys)
        runRepository.save<DailyMarketDataRun>(run)
        return result(run, expectedFiles)
    }

    private fun summarizeRun(
        run: DailyMarketDataRun,
        symbolRuns: MutableList<DailyMarketDataSymbolRun>,
        summarizedAt: Instant?
    ) { run.summarizeSymbolRuns(DailyMarketDataSymbolRunSummary.from(symbolRuns), summarizedAt) }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    fun current(runId: Long): DailyKlineSourceCheckResult {
        val run = runRepository.findById(runId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Daily market data run not found: " + runId) })
        val expectedFiles = expectedFileRepository
            .findAllByDailyRunIdOrderByIdAsc(runId)
        return result(run, expectedFiles)
    }

    private fun result(
        run: DailyMarketDataRun,
        expectedFiles: MutableList<DailyMarketDataExpectedFile>
    ): DailyKlineSourceCheckResult {
        val missingFiles = expectedFiles.stream()
            .filter { file: DailyMarketDataExpectedFile ->
                file.status != DailyMarketDataExpectedFileStatus.READY
                        && file.status != DailyMarketDataExpectedFileStatus.CHECK_ERROR
            }
            .limit(100)
            .map<String> { file: DailyMarketDataExpectedFile ->
                "%s:%s:%s:%s".format(
                    file.marketSymbol!!.getMarketType().name,
                    file.marketSymbol!!.symbol!!,
                    file.interval,
                    file.status
                )
            }
            .toList()
        val checkErrorFiles = expectedFiles.stream()
            .filter { file: DailyMarketDataExpectedFile -> file.status == DailyMarketDataExpectedFileStatus.CHECK_ERROR }
            .limit(100)
            .map<String> { file: DailyMarketDataExpectedFile ->
                "%s:%s:%s:%s".format(
                    file.marketSymbol!!.getMarketType().name,
                    file.marketSymbol!!.symbol!!,
                    file.interval,
                    file.checkErrorMessage
                )
            }
            .toList()
        return DailyKlineSourceCheckResult(
            run.id,
            run.status,
            run.sourceCheckAttemptCount,
            run.sourceDelayWarningAttempts,
            run.sourceStaleAttempts,
            run.expectedFileCount,
            run.readyFileCount,
            run.missingFileCount,
            run.checkErrorFileCount,
            missingFiles,
            checkErrorFiles
        )
    }
}
