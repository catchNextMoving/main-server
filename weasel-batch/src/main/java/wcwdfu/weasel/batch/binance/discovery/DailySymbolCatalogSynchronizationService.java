package wcwdfu.weasel.batch.binance.discovery;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogObservation;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;

@Service
@RequiredArgsConstructor
public class DailySymbolCatalogSynchronizationService {

    private final BinanceSymbolCatalogObservationService observationService;
    private final DailySymbolCatalogPersistenceService persistenceService;

    public BinanceSymbolCatalogSyncResult synchronize(
        BinanceSymbolCatalogSyncRequest catalogRequest,
        DailyKlineSourceCheckRequest sourceRequest
    ) {
        List<BinanceSymbolCatalogObservation> observations = observationService.observe(catalogRequest);
        return persistenceService.synchronize(catalogRequest, sourceRequest, observations);
    }
}
