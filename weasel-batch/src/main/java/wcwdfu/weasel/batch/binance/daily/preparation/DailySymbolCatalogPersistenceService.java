package wcwdfu.weasel.batch.binance.daily.preparation;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservation;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogWriter;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;

@Service
@RequiredArgsConstructor
public class DailySymbolCatalogPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(DailySymbolCatalogPersistenceService.class);

    private final BinanceSymbolCatalogWriter catalogWriter;
    private final DailyKlineSourceManifestService manifestService;
    private final DailySymbolLifecycleEventRecorder lifecycleEventRecorder;

    @Transactional
    public BinanceSymbolCatalogSyncResult synchronize(
        BinanceSymbolCatalogSyncRequest catalogRequest,
        DailyKlineSourceCheckRequest sourceRequest,
        List<BinanceSymbolCatalogObservation> observationsByMarket
    ) {
        BinanceSymbolCatalogSyncResult total = BinanceSymbolCatalogSyncResult.empty();
        for (BinanceSymbolCatalogObservation observation : observationsByMarket) {
            BinanceSymbolCatalogSyncResult result = catalogWriter.synchronize(
                observation.marketType(),
                catalogRequest.quoteAssets(),
                observation.symbols(),
                observation.observedAt(),
                catalogRequest.missingObservationThreshold()
            );
            total = total.plus(result);
            log.info(
                "Synchronized Binance symbol catalog. marketType={}, quoteAssets={}, observedSymbolCount={}, createdSymbolCount={}, updatedSymbolCount={}, statusChangedSymbolCount={}, missingSymbolCount={}, delistedByAbsenceCount={}",
                observation.marketType(),
                catalogRequest.quoteAssets(),
                result.observedSymbolCount(),
                result.createdSymbolCount(),
                result.updatedSymbolCount(),
                result.statusChangedSymbolCount(),
                result.missingSymbolCount(),
                result.delistedByAbsenceCount()
            );
        }
        DailyMarketDataRun run = manifestService.getOrCreate(sourceRequest);
        lifecycleEventRecorder.record(run, total.lifecycleEvents());
        return total;
    }
}
