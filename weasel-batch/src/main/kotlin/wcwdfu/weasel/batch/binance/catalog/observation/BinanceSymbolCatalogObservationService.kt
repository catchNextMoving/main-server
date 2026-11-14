package wcwdfu.weasel.batch.binance.catalog.observation

import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.infra.exchange.BinanceExchangeInfoClient
import java.time.Clock
import java.time.Instant

@Service
class BinanceSymbolCatalogObservationService(
    private val exchangeInfoClient: BinanceExchangeInfoClient,
    private val clock: Clock
) {

    fun observe(request: BinanceSymbolCatalogSyncRequest): MutableList<BinanceSymbolCatalogObservation>? {
        val observationsByMarket: MutableList<BinanceSymbolCatalogObservation> =
            ArrayList<BinanceSymbolCatalogObservation>()
        for (marketType in request.marketTypes!!) {
            val observations = exchangeInfoClient.listSymbols(
                marketType,
                request.quoteAssets!!
            )
            check(!observations.isEmpty()) {
                ("Binance exchangeInfo returned no symbols for the configured catalog scope. marketType="
                        + marketType + ", quoteAssets=" + request.quoteAssets)
            }
            observationsByMarket.add(
                BinanceSymbolCatalogObservation(
                    marketType,
                    observations,
                    Instant.now(clock)
                )
            )
        }
        return java.util.List.copyOf<BinanceSymbolCatalogObservation>(observationsByMarket)
    }
}
