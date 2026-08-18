package wcwdfu.weasel.batch.binance.discovery;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;

@Service
@RequiredArgsConstructor
public class DailySymbolCatalogSynchronizationService {

    private final BinanceSymbolCatalogSyncService catalogSyncService;
    private final DailyKlineSourceManifestService manifestService;
    private final DailySymbolLifecycleEventRecorder lifecycleEventRecorder;

    @Transactional
    public BinanceSymbolCatalogSyncResult synchronize(
        BinanceSymbolCatalogSyncRequest catalogRequest,
        DailyKlineSourceCheckRequest sourceRequest
    ) {
        BinanceSymbolCatalogSyncResult result = catalogSyncService.synchronize(catalogRequest);
        DailyMarketDataRun run = manifestService.getOrCreate(sourceRequest);
        lifecycleEventRecorder.record(run, result.lifecycleEvents());
        return result;
    }
}
