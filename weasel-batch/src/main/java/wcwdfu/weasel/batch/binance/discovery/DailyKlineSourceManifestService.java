package wcwdfu.weasel.batch.binance.discovery;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.BinanceKlineIngestionRequest;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Service
public class DailyKlineSourceManifestService {

    private final DailyMarketDataRunRepository runRepository;
    private final DailyMarketDataExpectedFileRepository expectedFileRepository;
    private final DailyMarketDataSymbolRunRepository symbolRunRepository;
    private final MarketSymbolRepository symbolRepository;
    private final BinancePublicDataUrlBuilder urlBuilder;

    public DailyKlineSourceManifestService(
        DailyMarketDataRunRepository runRepository,
        DailyMarketDataExpectedFileRepository expectedFileRepository,
        DailyMarketDataSymbolRunRepository symbolRunRepository,
        MarketSymbolRepository symbolRepository,
        BinancePublicDataUrlBuilder urlBuilder
    ) {
        this.runRepository = runRepository;
        this.expectedFileRepository = expectedFileRepository;
        this.symbolRunRepository = symbolRunRepository;
        this.symbolRepository = symbolRepository;
        this.urlBuilder = urlBuilder;
    }

    @Transactional
    public DailyMarketDataRun getOrCreate(DailyKlineSourceCheckRequest request) {
        DailyMarketDataRun existing = runRepository
            .findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey())
            .orElse(null);
        if (existing != null) {
            return existing;
        }

        List<MarketSymbol> symbols = symbolRepository.findDailyCollectionCandidates(
            request.marketTypes().stream().map(Enum::name).toList(),
            request.symbols().isEmpty() ? List.of("__ALL__") : request.symbols(),
            request.symbols().isEmpty(),
            request.quoteAssets(),
            request.targetDay().atStartOfDay().toInstant(ZoneOffset.UTC),
            request.targetDay().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)
        );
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
}
