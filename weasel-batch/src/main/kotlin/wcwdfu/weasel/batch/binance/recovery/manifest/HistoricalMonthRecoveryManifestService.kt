package wcwdfu.weasel.batch.binance.recovery.manifest

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.util.concurrent.*
import java.util.function.Supplier
import java.util.function.ToIntFunction

@Service
class HistoricalMonthRecoveryManifestService(
    private val archiveClient: BinanceHistoricalArchiveClient,
    private val manifestWriter: HistoricalMonthRecoveryManifestWriter
) {

    fun prepare(request: HistoricalMonthRecoveryRequest): HistoricalMonthRecoveryManifest {
        var catalogSymbolCount = 0
        var monthSourceSymbolCount = 0
        var createdTaskCount = 0
        var existingTaskCount = 0
        var sourceIncompleteTaskCount = 0
        val taskIds: MutableList<Long> = ArrayList<Long>()

        Executors.newFixedThreadPool(request.sourceCheckWorkerCount).use { executor ->
            for (marketType in request.marketTypes!!) {
                val symbols = resolveSymbols(request, marketType)
                catalogSymbolCount += symbols.size
                val availableIntervalsBySymbol = checkMonthlyFiles(
                    executor,
                    request,
                    marketType,
                    symbols
                )
                for (symbol in symbols) {
                    val availableIntervals = availableIntervalsBySymbol.getOrDefault(symbol, mutableSetOf<String>())
                    if (availableIntervals.isEmpty()) continue
                    monthSourceSymbolCount++
                    val quoteAsset = quoteAsset(symbol, request.quoteAssets!!)
                    val registration = manifestWriter.register(
                        request,
                        marketType,
                        symbol,
                        quoteAsset!!,
                        availableIntervals
                    )
                    if (registration.taskId == null) continue
                    taskIds.add(registration.taskId)
                    if (registration.created) createdTaskCount++
                    else existingTaskCount++
                    if (registration.sourceIncomplete) sourceIncompleteTaskCount++
                }
            }
        }
        val result = HistoricalMonthRecoveryManifest(
            java.util.List.copyOf<Long>(taskIds),
            catalogSymbolCount,
            monthSourceSymbolCount,
            createdTaskCount,
            existingTaskCount,
            sourceIncompleteTaskCount
        )
        log.info(
            "Prepared Binance historical month recovery manifest. targetMonth={}, catalogSymbolCount={}, monthSourceSymbolCount={}, taskCount={}, createdTaskCount={}, existingTaskCount={}, sourceIncompleteTaskCount={}",
            request.targetMonth,
            result.catalogSymbolCount,
            result.monthSourceSymbolCount,
            result.taskIds!!.size,
            result.createdTaskCount,
            result.existingTaskCount,
            result.sourceIncompleteTaskCount
        )
        return result
    }

    private fun resolveSymbols(request: HistoricalMonthRecoveryRequest, marketType: MarketType?): MutableList<String> {
        val symbols = if (request.symbols!!.isEmpty())
            archiveClient.listMonthlyKlineSymbols(marketType)
        else
            LinkedHashSet<String>(request.symbols)
        var stream = symbols!!.stream()
            .map<String> { symbol: String -> symbol.uppercase() }
            .filter { symbol: String ->
                request.quoteAssets!!.stream().anyMatch { suffix: String -> symbol.endsWith(suffix) }
            }
            .sorted(Comparator.naturalOrder<String?>())
        if (request.maxSymbols != null) stream = stream!!.limit(request.maxSymbols.toLong())
        return stream!!.toList()
    }

    private fun checkMonthlyFiles(
        executor: ExecutorService,
        request: HistoricalMonthRecoveryRequest,
        marketType: MarketType?,
        symbols: MutableList<String>
    ): MutableMap<String, MutableSet<String>> {
        val checks: MutableList<Callable<SourceFileCheck>> = ArrayList<Callable<SourceFileCheck>>()
        for (symbol in symbols) {
            for (interval in BinanceJobProperties.TARGET_INTERVALS) {
                checks.add(Callable {
                    SourceFileCheck(
                        symbol,
                        interval,
                        archiveClient.monthlyKlineZipExists(marketType, symbol, interval, request.targetMonth!!)
                    )
                })
            }
        }

        val availableIntervalsBySymbol: MutableMap<String, MutableSet<String>> =
            HashMap<String, MutableSet<String>>()
        try {
            val futures: MutableList<Future<SourceFileCheck>> = executor.invokeAll<SourceFileCheck?>(checks)
            for (future in futures) {
                val result: SourceFileCheck = future.get()!!
                if (!result.available) continue
                availableIntervalsBySymbol.computeIfAbsent(result.symbol!!) { ignored: String -> HashSet<String>() }
                    .add(result.interval!!)
            }
            return availableIntervalsBySymbol
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while checking monthly Binance source files.", e)
        } catch (e: ExecutionException) {
            throw IllegalStateException("Failed to check monthly Binance source files.", e.cause)
        }
    }

    private fun quoteAsset(symbol: String, quoteAssets: MutableList<String>): String? {
        return quoteAssets.stream()
            .filter { suffix: String -> symbol.endsWith(suffix) }
            .max(Comparator.comparingInt<String?>(ToIntFunction { obj: String -> obj.length }))
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Cannot resolve quote asset for symbol: " + symbol) })
    }

    @kotlin.jvm.JvmRecord
    private data class SourceFileCheck(val symbol: String?, val interval: String?, val available: Boolean)
    companion object {
        private val log: Logger = LoggerFactory.getLogger(HistoricalMonthRecoveryManifestService::class.java)
    }
}
