package wcwdfu.weasel.batch.binance.audit.execution

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditMarketResult
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditRequest
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditResult
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.stream.Collectors

@Service
class HistoricalDayAuditService(
    private val archiveClient: BinanceHistoricalArchiveClient,
    private val candlePresenceReader: HistoricalDayCandlePresenceReader
) {

    fun audit(request: HistoricalDayAuditRequest): HistoricalDayAuditResult {
        val databaseSymbols = candlePresenceReader.findPresentSymbols(request.targetDay!!)
        val marketResults: MutableList<HistoricalDayAuditMarketResult> = ArrayList<HistoricalDayAuditMarketResult>()
        Executors.newFixedThreadPool(request.workerCount).use { executor ->
            for (marketType in request.marketTypes!!) {
                val archiveCatalog = archiveClient.listMonthlyKlineSymbols(marketType)!!.stream()
                    .filter { symbol: String -> hasQuoteAsset(symbol, request.quoteAssets!!) }
                    .collect(Collectors.toUnmodifiableSet())
                val archiveAvailable = findArchiveAvailableSymbols(
                    executor,
                    marketType,
                    archiveCatalog,
                    request
                )
                val databasePresentCount = archiveAvailable.stream()
                    .map<HistoricalSymbolKey> { symbol: String -> HistoricalSymbolKey(marketType, symbol) }
                    .filter { o: HistoricalSymbolKey -> databaseSymbols.contains(o) }
                    .count().toInt()
                val result = HistoricalDayAuditMarketResult(
                    marketType,
                    archiveCatalog.size,
                    archiveAvailable.size,
                    databasePresentCount,
                    archiveAvailable.size - databasePresentCount
                )
                marketResults.add(result)
                log.info(
                    "Historical Binance day audit market summary. targetDay={}, marketType={}, archiveCatalogSymbolCount={}, archiveAvailableSymbolCount={}, databasePresentSymbolCount={}, missingSymbolCount={}",
                    request.targetDay,
                    result.marketType,
                    result.archiveCatalogSymbolCount,
                    result.archiveAvailableSymbolCount,
                    result.databasePresentSymbolCount,
                    result.missingSymbolCount
                )
            }
        }
        val result =
            HistoricalDayAuditResult(request.targetDay, java.util.List.copyOf<HistoricalDayAuditMarketResult>(marketResults))
        log.info(
            "Historical Binance day audit completed. targetDay={}, archiveCatalogSymbolCount={}, archiveAvailableSymbolCount={}, databasePresentSymbolCount={}, missingSymbolCount={}",
            result.targetDay,
            result.archiveCatalogSymbolCount(),
            result.archiveAvailableSymbolCount(),
            result.databasePresentSymbolCount(),
            result.missingSymbolCount()
        )
        return result
    }

    private fun findArchiveAvailableSymbols(
        executor: ExecutorService,
        marketType: MarketType?,
        symbols: MutableSet<String>,
        request: HistoricalDayAuditRequest
    ): MutableSet<String> {
        val checks = symbols.stream()
            .map<Callable<String?>?> { symbol: String ->
                Callable {
                    if (archiveClient.dailyKlineZipExists(
                            marketType,
                            symbol,
                            request.targetDay
                        )
                    ) symbol else null
                }
            }
            .toList()
        try {
            val futures = executor.invokeAll<String?>(checks)
            val available: MutableSet<String> = HashSet<String>()
            for (future in futures) {
                val symbol = future.get()
                if (symbol != null) available.add(symbol)
            }
            return java.util.Set.copyOf<String>(available)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while auditing Binance historical symbols.", e)
        } catch (e: ExecutionException) {
            throw IllegalStateException("Failed to audit Binance historical symbols.", e.cause)
        }
    }

    private fun hasQuoteAsset(symbol: String, quoteAssets: MutableList<String>): Boolean {
        val normalized: String = symbol.uppercase()
        return quoteAssets.stream().anyMatch { suffix: String -> normalized.endsWith(suffix) }
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(HistoricalDayAuditService::class.java) }
}
