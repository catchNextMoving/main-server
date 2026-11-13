package wcwdfu.weasel.batch.binance.daily.preparation

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.time.Instant
import java.time.ZoneOffset
import java.util.function.Function
import java.util.stream.Collectors

@Service
class DailyKlineSourceManifestService(
    private val runRepository: DailyMarketDataRunRepository,
    private val expectedFileRepository: DailyMarketDataExpectedFileRepository,
    private val symbolRunRepository: DailyMarketDataSymbolRunRepository,
    private val symbolRepository: MarketSymbolRepository,
    private val symbolResolver: BinanceMarketSymbolResolver,
    private val urlBuilder: BinancePublicDataUrlBuilder
) {

    @Transactional
    fun getOrCreate(request: DailyKlineSourceCheckRequest): DailyMarketDataRun {
        val existing = runRepository
            .findByTargetDayAndScopeKey(request.targetDay, request.scopeKey())
            .orElse(null)
        if (existing != null) return existing

        val targetEnd = request.targetDay!!.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        val symbols = when (requireNotNull(request.symbolSelectionMode)) {
            DailySymbolSelectionMode.MANUAL_EXPLICIT -> explicitSymbols(request)
            DailySymbolSelectionMode.MANUAL_ALL -> manualAllSymbols(request, targetEnd)
            DailySymbolSelectionMode.AUTOMATIC_ELIGIBLE -> automaticSymbols(request, targetEnd)
        }
        val expectedFileCount = symbols.size * request.intervals!!.size
        check(expectedFileCount != 0) { "No Binance symbols matched the daily source collection scope." }

        val run: DailyMarketDataRun = runRepository.saveAndFlush<DailyMarketDataRun>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataRun(
                request.targetDay,
                request.scopeKey(),
                request.sourceDelayWarningAttempts,
                request.sourceStaleAttempts,
                request.pipelineFailureLimit,
                expectedFileCount
            )
        )
        val symbolRunsBySymbolId = symbolRunRepository.saveAllAndFlush<DailyMarketDataSymbolRun>(
            symbols.stream()
                .map<DailyMarketDataSymbolRun> { symbol: MarketSymbol ->
                    DailyMarketDataSymbolRun(
                        run,
                        symbol,
                        request.intervals.size
                    )
                }
                .toList()
        ).stream().collect(
            Collectors.toMap(
                Function { symbolRun: DailyMarketDataSymbolRun -> symbolRun.marketSymbol!!.id },
                Function.identity<DailyMarketDataSymbolRun?>()
            )
        )
        val expectedFiles: MutableList<DailyMarketDataExpectedFile> =
            ArrayList<DailyMarketDataExpectedFile>(expectedFileCount)
        for (symbol in symbols) {
            val symbolRun: DailyMarketDataSymbolRun = symbolRunsBySymbolId.get(symbol.id)!!
            for (interval in request.intervals) {
                val sourceUrl = urlBuilder.buildKlineZipUrl(
                    BinanceKlineIngestionRequest(
                        symbol.getMarketType(),
                        symbol.symbol,
                        interval,
                        MarketDataPeriodType.DAILY,
                        request.targetDay
                    )
                )
                expectedFiles.add(DailyMarketDataExpectedFile(symbolRun, interval, sourceUrl))
            }
        }
        expectedFileRepository.saveAll<DailyMarketDataExpectedFile>(expectedFiles)
        return run
    }

    private fun explicitSymbols(request: DailyKlineSourceCheckRequest): MutableList<MarketSymbol> {
        return request.marketTypes!!.stream()
            .flatMap<MarketSymbol?> { marketType: MarketType ->
                request.symbols!!.stream()
                    .map<MarketSymbol> { symbol: String -> symbolResolver.findOrCreate(marketType, symbol) }
            }
            .distinct()
            .toList()
    }

    private fun automaticSymbols(
        request: DailyKlineSourceCheckRequest,
        targetEnd: Instant
    ): MutableList<MarketSymbol> {
        val observationStartedAt = request.marketTypes!!.stream()
            .collect(
                Collectors.toMap(
                    Function.identity<MarketType?>(),
                    Function { marketType: MarketType ->
                        symbolRepository.findBinanceCatalogObservationStartedAt(marketType.name)
                            .orElse(Instant.MAX)
                    }
                ))
        return symbolRepository.findDailyCollectionCandidates(
            request.marketTypes.stream().map<String> { obj: MarketType -> obj.name }.toList(),
            if (request.symbols!!.isEmpty()) mutableListOf<String>("__ALL__") else request.symbols,
            request.symbols.isEmpty(),
            request.quoteAssets!!,
            request.targetDay!!.atStartOfDay().toInstant(ZoneOffset.UTC),
            targetEnd
        ).stream()
            .filter { symbol: MarketSymbol ->
                wasListedBefore(
                    symbol,
                    targetEnd,
                    observationStartedAt.get(symbol.getMarketType())!!
                )
            }
            .toList()
    }

    private fun manualAllSymbols(
        request: DailyKlineSourceCheckRequest,
        targetEnd: Instant
    ): MutableList<MarketSymbol> {
        val observationStartedAt = request.marketTypes!!.stream()
            .collect(
                Collectors.toMap(
                    Function.identity<MarketType?>(),
                    Function { marketType: MarketType ->
                        symbolRepository.findBinanceCatalogObservationStartedAt(marketType.name)
                            .orElse(Instant.MAX)
                    }
                ))
        return request.marketTypes.stream()
            .flatMap<MarketSymbol?> { marketType: MarketType ->
                symbolRepository.findAllByExchangeAndMarketType(
                    "BINANCE",
                    marketType.name
                ).stream()
            }
            .filter { symbol: MarketSymbol -> request.quoteAssets!!.contains(symbol.quoteAsset) }
            .filter { symbol: MarketSymbol ->
                wasListedBefore(
                    symbol,
                    targetEnd,
                    observationStartedAt.get(symbol.getMarketType())!!
                )
            }
            .sorted(
                compareBy<MarketSymbol> { it.marketTypeCode }.thenBy { it.symbol }
            )
            .toList()
    }

    private fun wasListedBefore(
        symbol: MarketSymbol,
        targetEnd: Instant,
        observationStartedAt: Instant
    ): Boolean {
        if (symbol.providerListedAt != null) return symbol.providerListedAt!!.isBefore(targetEnd)
        if (!targetEnd.isAfter(observationStartedAt)) return true
        return symbol.firstSeenAt!!.isBefore(targetEnd)
    }
}
