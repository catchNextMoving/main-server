package wcwdfu.weasel.batch.binance.catalog.persistence

import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.time.Clock
import java.time.Instant
import java.util.function.Function
import java.util.function.Supplier

@Component
class BinanceMarketSymbolResolver(
    private val marketSymbolRepository: MarketSymbolRepository,
    private val clock: Clock
) {

    fun findOrCreate(marketType: MarketType, symbol: String): MarketSymbol {
        val normalizedSymbol: String = symbol.uppercase()
        return marketSymbolRepository
            .findByExchangeAndMarketTypeAndSymbol(
                Exchange.BINANCE.name,
                marketType.name,
                normalizedSymbol
            )
            .orElseGet(Supplier {
                marketSymbolRepository.saveAndFlush<MarketSymbol>(
                    MarketSymbol(
                        Exchange.BINANCE,
                        marketType,
                        normalizedSymbol,
                        null,
                        null,
                        MarketSymbolStatus.UNKNOWN
                    )
                )
            })
    }

    fun findOrCreateHistorical(marketType: MarketType, symbol: String, quoteAsset: String): MarketSymbol {
        val normalizedSymbol: String = symbol.uppercase()
        val normalizedQuoteAsset: String = quoteAsset.uppercase()
        require(
            !(!normalizedSymbol.endsWith(normalizedQuoteAsset)
                    || normalizedSymbol.length == normalizedQuoteAsset.length)
        ) { "Historical symbol does not match quote asset: " + normalizedSymbol }
        val baseAsset: String = normalizedSymbol.substring(0, normalizedSymbol.length - normalizedQuoteAsset.length)
        return marketSymbolRepository
            .findByExchangeAndMarketTypeAndSymbol(
                Exchange.BINANCE.name,
                marketType.name,
                normalizedSymbol
            )
            .map<MarketSymbol>(Function { existing: MarketSymbol ->
                if (existing.baseAsset == null || existing.quoteAsset == null) {
                    existing.updateMetadata(baseAsset, normalizedQuoteAsset, existing.status)
                    return@Function marketSymbolRepository.saveAndFlush<MarketSymbol>(existing)
                }
                existing
            })
            .orElseGet(Supplier {
                marketSymbolRepository.saveAndFlush<MarketSymbol>(
                    MarketSymbol(
                        Exchange.BINANCE,
                        marketType,
                        normalizedSymbol,
                        baseAsset,
                        normalizedQuoteAsset,
                        MarketSymbolStatus.UNKNOWN
                    )
                )
            })
    }

    fun findOrCreate(symbolInfo: BinanceSymbolInfo): MarketSymbol {
        val observedAt = Instant.now(clock)
        return marketSymbolRepository
            .findByExchangeAndMarketTypeAndSymbol(
                Exchange.BINANCE.name,
                symbolInfo.marketType!!.name,
                symbolInfo.symbol
            )
            .map<MarketSymbol>(Function { existing: MarketSymbol ->
                if (symbolInfo.baseAsset == null || symbolInfo.quoteAsset == null) return@Function existing
                existing.observeProviderState(
                    symbolInfo.baseAsset,
                    symbolInfo.quoteAsset,
                    symbolInfo.status,
                    symbolInfo.providerStatus,
                    symbolInfo.providerListedAt,
                    symbolInfo.providerDelistedAt,
                    observedAt
                )
                marketSymbolRepository.saveAndFlush<MarketSymbol>(existing)
            })
            .orElseGet(Supplier {
                val created = MarketSymbol(
                    Exchange.BINANCE,
                    symbolInfo.marketType,
                    symbolInfo.symbol!!,
                    symbolInfo.baseAsset,
                    symbolInfo.quoteAsset,
                    symbolInfo.status!!
                )
                created.observeProviderState(
                    symbolInfo.baseAsset,
                    symbolInfo.quoteAsset,
                    symbolInfo.status,
                    symbolInfo.providerStatus,
                    symbolInfo.providerListedAt,
                    symbolInfo.providerDelistedAt,
                    observedAt
                )
                marketSymbolRepository.saveAndFlush<MarketSymbol>(created)
            })
    }
}
