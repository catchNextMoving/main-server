package wcwdfu.weasel.batch.binance.daily.preparation

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.ArrayList
import java.util.HashMap
import java.util.Objects

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.infra.archive.BinanceKlineFileAvailability
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataClient
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFileStatus
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import java.time.Clock
import java.time.Instant
import java.util.*
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.function.Supplier

@Service
class DailyKlineSourceReadinessService(
    private val manifestService: DailyKlineSourceManifestService,
    private val expectedFileRepository: DailyMarketDataExpectedFileRepository,
    private val publicDataClient: BinancePublicDataClient,
    private val checkWriter: DailyKlineSourceCheckWriter,
    private val clock: Clock
) {

    fun check(request: DailyKlineSourceCheckRequest): DailyKlineSourceCheckResult? {
        val run = manifestService.getOrCreate(request)
        val checkedAt = Instant.now(clock)
        if (!run.canCheckSource(checkedAt)) return checkWriter.current(run.id!!)

        val files = expectedFileRepository
            .findAllByDailyRunIdOrderByIdAsc(run.id)
        val tasks: MutableList<Callable<FileAvailabilityResult>> = ArrayList<Callable<FileAvailabilityResult>>()
        for (file in files) {
            if (!file.symbolRun!!.canCheckSource(checkedAt)
                || file.status == DailyMarketDataExpectedFileStatus.READY
            ) { continue }
            tasks.add(Callable {
                checkFile(
                    file.id,
                    Supplier {
                        publicDataClient.checkDailyKlineFile(
                            file.marketSymbol!!.getMarketType(),
                            file.marketSymbol!!.symbol!!,
                            file.interval,
                            request.targetDay
                        )
                    }
                )
            })
        }

        if (tasks.isEmpty()) return checkWriter.current(run.id!!)

        val fileCheckResults = executeChecks(
            tasks,
            request.sourceCheckWorkerCount
        )
        val result = checkWriter.record(
            run.id,
            fileCheckResults.availabilityByFileId!!,
            fileCheckResults.checkErrorsByFileId!!,
            checkedAt,
            request.sourceCheckRetryInterval!!
        )
        log.info(
            "Checked Binance daily kline source readiness. targetDay={}, scopeKey={}, status={}, attempt={}, delayWarningThreshold={}, staleThreshold={}, expectedFileCount={}, readyFileCount={}, missingFileCount={}, checkErrorFileCount={}",
            request.targetDay,
            request.scopeKey(),
            result.status,
            result.sourceCheckAttemptCount,
            result.sourceDelayWarningAttempts,
            result.sourceStaleAttempts,
            result.expectedFileCount,
            result.readyFileCount,
            result.missingFileCount,
            result.checkErrorFileCount
        )
        return result
    }

    private fun checkFile(
        fileId: Long?,
        check: Supplier<BinanceKlineFileAvailability>
    ): FileAvailabilityResult {
        try {
            val availability = Objects.requireNonNull<BinanceKlineFileAvailability?>(
                check.get(),
                "Binance source check returned null availability."
            )
            return FileAvailabilityResult(fileId, availability, null)
        } catch (e: RuntimeException) {
            val message: String? = if (e.message == null || e.message!!.isJavaBlank())
                e.javaClass.getSimpleName()
            else
                e.javaClass.getSimpleName() + ": " + e.message
            return FileAvailabilityResult(fileId, null, message)
        }
    }

    private fun executeChecks(
        tasks: MutableList<Callable<FileAvailabilityResult>>?,
        workerCount: Int
    ): FileCheckResults {
        try {
            Executors.newFixedThreadPool(workerCount).use { executor ->
                val futures: MutableList<Future<FileAvailabilityResult>> =
                    executor.invokeAll<FileAvailabilityResult?>(tasks)
                val availabilityByFileId: MutableMap<Long, BinanceKlineFileAvailability> =
                    HashMap<Long, BinanceKlineFileAvailability>()
                val checkErrorsByFileId: MutableMap<Long, String> = HashMap<Long, String>()
                for (future in futures) {
                    val result: FileAvailabilityResult = future.get()!!
                    if (result.availability != null) availabilityByFileId.put(result.fileId!!, result.availability) else {
                        checkErrorsByFileId.put(result.fileId!!, result.checkErrorMessage!!)
                    }
                }
                return FileCheckResults(availabilityByFileId, checkErrorsByFileId)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while checking Binance daily source readiness.", e)
        } catch (e: ExecutionException) {
            throw IllegalStateException("Failed to check Binance daily source readiness.", e.cause)
        }
    }

    @kotlin.jvm.JvmRecord
    private data class FileAvailabilityResult(
        val fileId: Long?,
        val availability: BinanceKlineFileAvailability?,
        val checkErrorMessage: String?
    )

    @kotlin.jvm.JvmRecord
    private data class FileCheckResults(
        val availabilityByFileId: MutableMap<Long, BinanceKlineFileAvailability>?,
        val checkErrorsByFileId: MutableMap<Long, String>?
    )

    companion object { private val log: Logger = LoggerFactory.getLogger(DailyKlineSourceReadinessService::class.java) }
}
