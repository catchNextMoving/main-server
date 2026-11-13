package wcwdfu.weasel.batch.binance.catalog.persistence

import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory
import wcwdfu.weasel.market.symbol.domain.MarketType

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode
import wcwdfu.weasel.market.symbol.domain.*
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import wcwdfu.weasel.market.symbol.infra.MarketSymbolStatusHistoryRepository
import java.time.Instant

@Component
class BinanceSymbolCatalogWriter(
    private val symbolRepository: MarketSymbolRepository,
    private val statusHistoryRepository: MarketSymbolStatusHistoryRepository
) {

    @Transactional
    fun synchronize(
        marketType: MarketType,
        quoteAssets: MutableList<String>,
        observations: MutableList<BinanceSymbolInfo>,
        observedAt: Instant?,
        missingObservationThreshold: Int
    ): BinanceSymbolCatalogSyncResult {
        val existingSymbols = symbolRepository.findAllByExchangeAndMarketType(
            Exchange.BINANCE.name,
            marketType.name
        )
        val existingBySymbol: MutableMap<String, MarketSymbol> = HashMap<String, MarketSymbol>()
        for (existing in existingSymbols) existingBySymbol.put(existing.symbol!!, existing)

        var createdCount = 0
        var updatedCount = 0
        var statusChangedCount = 0
        val lifecycleEvents: MutableList<BinanceSymbolLifecycleEventCandidate> =
            ArrayList<BinanceSymbolLifecycleEventCandidate>()

        for (observation in observations) {
            var symbol = existingBySymbol.remove(observation.symbol)
            val created = symbol == null
            val previousStatus = if (created) null else symbol.status
            if (created) {
                symbol = MarketSymbol(
                    Exchange.BINANCE,
                    marketType,
                    observation.symbol!!,
                    observation.baseAsset,
                    observation.quoteAsset,
                    observation.status!!
                )
            }

            val statusChanged = symbol.observeProviderState(
                observation.baseAsset,
                observation.quoteAsset,
                observation.status,
                observation.providerStatus,
                observation.providerListedAt,
                observation.providerDelistedAt,
                observedAt
            )
            symbol = symbolRepository.save<MarketSymbol>(symbol)

            if (created) {
                createdCount++
                lifecycleEvents.add(
                    BinanceSymbolLifecycleEventCandidate(
                        symbol.id,
                        DailyMarketDataSymbolLifecycleEventType.NEW,
                        observedAt,
                        null
                    )
                )
            } else {
                updatedCount++
            }
            if (created || statusChanged) {
                statusHistoryRepository.save<MarketSymbolStatusHistory>(
                    MarketSymbolStatusHistory(
                        symbol,
                        symbol.status,
                        symbol.providerStatus,
                        observedAt
                    )
                )
                statusChangedCount++
            }
            if (symbol.status == MarketSymbolStatus.DELISTED
                && previousStatus != MarketSymbolStatus.DELISTED
            ) {
                lifecycleEvents.add(
                    BinanceSymbolLifecycleEventCandidate(
                        symbol.id,
                        DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED,
                        observedAt,
                        DailyMarketDataSymbolLifecycleReasonCode.PROVIDER_STATUS_DELISTED
                    )
                )
            }
        }

        var missingCount = 0
        var delistedByAbsenceCount = 0
        for (missing in existingBySymbol.values) {
            if (missing.quoteAsset == null || !quoteAssets.contains(missing.quoteAsset)) continue
            if (missing.status == MarketSymbolStatus.DELISTED) continue
            missingCount++
            val changedToDelisted = missing.recordMissingObservation(
                missingObservationThreshold,
                observedAt!!
            )
            symbolRepository.save<MarketSymbol>(missing)
            if (changedToDelisted) {
                delistedByAbsenceCount++
                statusChangedCount++
                statusHistoryRepository.save<MarketSymbolStatusHistory>(
                    MarketSymbolStatusHistory(
                        missing,
                        missing.status,
                        missing.providerStatus,
                        observedAt
                    )
                )
                lifecycleEvents.add(
                    BinanceSymbolLifecycleEventCandidate(
                        missing.id,
                        DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED,
                        observedAt,
                        DailyMarketDataSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CONFIRMED
                    )
                )
            }
        }

        return BinanceSymbolCatalogSyncResult(
            observations.size,
            createdCount,
            updatedCount,
            statusChangedCount,
            missingCount,
            delistedByAbsenceCount,
            lifecycleEvents
        )
    }
}
