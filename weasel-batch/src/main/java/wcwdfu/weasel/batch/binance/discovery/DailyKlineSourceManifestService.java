package wcwdfu.weasel.batch.binance.discovery;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.dto.DailySymbolSelectionMode;
import wcwdfu.weasel.batch.binance.ingestion.BinanceMarketSymbolResolver;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Service
@RequiredArgsConstructor
public class DailyKlineSourceManifestService {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final MarketSymbolRepository symbolRepository;
    private final BinanceMarketSymbolResolver symbolResolver;
    private final BinancePublicDataUrlBuilder urlBuilder;

    @Transactional
    public DailyMarketDataRun getOrCreate(DailyKlineSourceCheckRequest request) {
        DailyMarketDataRun existing = runRepository
            .findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey())
            .orElse(null);
        if (existing != null) {
            return existing;
        }

        Instant targetEnd = request.targetDay().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);
        List<MarketSymbol> symbols = switch (request.symbolSelectionMode()) {
            case MANUAL_EXPLICIT -> explicitSymbols(request);
            case MANUAL_ALL -> manualAllSymbols(request, targetEnd);
            case AUTOMATIC_ELIGIBLE -> automaticSymbols(request, targetEnd);
        };
        int expectedFileCount = symbols.size() * request.intervals().size();
        if (expectedFileCount == 0) {
            throw new IllegalStateException("No Binance symbols matched the daily source collection scope.");
        }

        DailyMarketDataRun run = runRepository.saveAndFlush(new DailyMarketDataRun(
            request.targetDay(),
            request.scopeKey(),
            request.sourceDelayWarningAttempts(),
            request.sourceStaleAttempts(),
            request.pipelineFailureLimit(),
            expectedFileCount
        ));
        Map<Long, DailyMarketDataSymbolRun> symbolRunsBySymbolId = symbolRunRepository.saveAllAndFlush(
            symbols.stream()
                .map(symbol -> new DailyMarketDataSymbolRun(run, symbol, request.intervals().size()))
                .toList()
        ).stream().collect(Collectors.toMap(
            symbolRun -> symbolRun.getMarketSymbol().getId(),
            Function.identity()
        ));
        List<DailyMarketDataExpectedFile> expectedFiles = new ArrayList<>(expectedFileCount);
        for (MarketSymbol symbol : symbols) {
            DailyMarketDataSymbolRun symbolRun = symbolRunsBySymbolId.get(symbol.getId());
            for (String interval : request.intervals()) {
                String sourceUrl = urlBuilder.buildKlineZipUrl(new BinanceKlineIngestionRequest(
                    symbol.getMarketType(),
                    symbol.getSymbol(),
                    interval,
                    MarketDataPeriodType.DAILY,
                    request.targetDay()
                ));
                expectedFiles.add(new DailyMarketDataExpectedFile(symbolRun, interval, sourceUrl));
            }
        }
        expectedFileRepository.saveAll(expectedFiles);
        return run;
    }

    private List<MarketSymbol> explicitSymbols(DailyKlineSourceCheckRequest request) {
        return request.marketTypes().stream()
            .flatMap(marketType -> request.symbols().stream()
                .map(symbol -> symbolResolver.findOrCreate(marketType, symbol)))
            .distinct()
            .toList();
    }

    private List<MarketSymbol> automaticSymbols(DailyKlineSourceCheckRequest request, Instant targetEnd) {
        Map<MarketType, Instant> observationStartedAt = request.marketTypes().stream()
            .collect(Collectors.toMap(
                Function.identity(),
                marketType -> symbolRepository.findBinanceCatalogObservationStartedAt(marketType.name())
                    .orElse(Instant.MAX)
            ));
        return symbolRepository.findDailyCollectionCandidates(
            request.marketTypes().stream().map(Enum::name).toList(),
            request.symbols().isEmpty() ? List.of("__ALL__") : request.symbols(),
            request.symbols().isEmpty(),
            request.quoteAssets(),
            request.targetDay().atStartOfDay().toInstant(ZoneOffset.UTC),
            targetEnd
        ).stream()
            .filter(symbol -> wasListedBefore(
                symbol,
                targetEnd,
                observationStartedAt.get(symbol.getMarketType())
            ))
            .toList();
    }

    private List<MarketSymbol> manualAllSymbols(DailyKlineSourceCheckRequest request, Instant targetEnd) {
        Map<MarketType, Instant> observationStartedAt = request.marketTypes().stream()
            .collect(Collectors.toMap(
                Function.identity(),
                marketType -> symbolRepository.findBinanceCatalogObservationStartedAt(marketType.name())
                    .orElse(Instant.MAX)
            ));
        return request.marketTypes().stream()
            .flatMap(marketType -> symbolRepository.findAllByExchangeAndMarketType("BINANCE", marketType.name()).stream())
            .filter(symbol -> request.quoteAssets().contains(symbol.getQuoteAsset()))
            .filter(symbol -> wasListedBefore(
                symbol,
                targetEnd,
                observationStartedAt.get(symbol.getMarketType())
            ))
            .sorted(Comparator.comparing(MarketSymbol::getMarketTypeCode).thenComparing(MarketSymbol::getSymbol))
            .toList();
    }

    private boolean wasListedBefore(
        MarketSymbol symbol,
        Instant targetEnd,
        Instant observationStartedAt
    ) {
        if (symbol.getProviderListedAt() != null) {
            return symbol.getProviderListedAt().isBefore(targetEnd);
        }
        if (!targetEnd.isAfter(observationStartedAt)) {
            return true;
        }
        return symbol.getFirstSeenAt().isBefore(targetEnd);
    }
}
