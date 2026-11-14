package wcwdfu.weasel.batch.binance.infra.exchange

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

@Component
class BinanceExchangeInfoClient(
    private val objectMapper: ObjectMapper,
    private val limiter: BinanceRequestWeightLimiter
) {
    private val httpClient: HttpClient

    init {
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    }

    fun listTradingSymbols(
        marketType: MarketType,
        quoteAssets: MutableCollection<String>
    ): MutableList<BinanceSymbolInfo> {
        return listSymbols(marketType, quoteAssets).stream()
            .filter { symbol: BinanceSymbolInfo -> symbol.status == MarketSymbolStatus.TRADING }
            .toList()
    }

    fun listSymbols(marketType: MarketType, quoteAssets: MutableCollection<String>): MutableList<BinanceSymbolInfo> {
        require(marketType != MarketType.COIN_M_FUTURES) { "symbols=ALL is not supported for COIN_M_FUTURES yet." }

        val normalizedQuoteAssets = normalizeQuoteAssets(quoteAssets)
        val root = fetchExchangeInfo(marketType)
        val symbols = root.path("symbols")
        check(symbols.isArray()) { "Unexpected Binance exchangeInfo response. marketType=" + marketType }

        val results: MutableList<BinanceSymbolInfo> = ArrayList<BinanceSymbolInfo>()
        for (symbolNode in symbols) {
            val providerStatus: String = symbolNode.path("status").asString("").trim { it <= ' ' }.uppercase()
            val symbol = symbolNode.path("symbol").asString("")
            val baseAsset = symbolNode.path("baseAsset").asString(null)
            val quoteAsset = symbolNode.path("quoteAsset").asString(null)
            if (marketType == MarketType.USD_M_FUTURES && !isPerpetualContract(symbolNode)) continue
            if (symbol.isJavaBlank() || quoteAsset == null || quoteAsset.isJavaBlank()) continue
            if (!normalizedQuoteAssets.isEmpty()
                && !normalizedQuoteAssets.contains(quoteAsset.uppercase())
            ) { continue }
            results.add(
                BinanceSymbolInfo(
                    marketType,
                    symbol.uppercase(),
                    if (baseAsset == null) null else baseAsset.uppercase(),
                    quoteAsset.uppercase(),
                    mapStatus(providerStatus),
                    providerStatus,
                    readEpochMillis(symbolNode, "onboardDate"),
                    if (isDelistedStatus(providerStatus)) readEpochMillis(symbolNode, "deliveryDate") else null
                )
            )
        }
        return results
    }

    fun mapStatus(providerStatus: String): MarketSymbolStatus {
        return when (providerStatus) {
            "TRADING" -> MarketSymbolStatus.TRADING
            "BREAK" -> MarketSymbolStatus.BREAK
            "HALT", "SETTLING", "PRE_SETTLE" -> MarketSymbolStatus.HALT
            "CLOSE", "CLOSED", "EXPIRED", "DELISTED" -> MarketSymbolStatus.DELISTED
            else -> MarketSymbolStatus.UNKNOWN
        }
    }

    private fun isDelistedStatus(providerStatus: String): Boolean {
        return mapStatus(providerStatus) == MarketSymbolStatus.DELISTED
    }

    private fun readEpochMillis(node: JsonNode, fieldName: String?): Instant? {
        val value = node.path(fieldName)
        if (!value.canConvertToLong()) return null
        val epochMillis = value.asLong()
        return if (epochMillis > 0) Instant.ofEpochMilli(epochMillis) else null
    }

    private fun isPerpetualContract(symbolNode: JsonNode): Boolean {
        return "PERPETUAL" == symbolNode.path("contractType").asString("")
    }

    private fun fetchExchangeInfo(marketType: MarketType): JsonNode {
        val url: String = when (marketType) {
            MarketType.SPOT -> SPOT_EXCHANGE_INFO_URL
            MarketType.USD_M_FUTURES -> USD_M_FUTURES_EXCHANGE_INFO_URL
            MarketType.COIN_M_FUTURES -> throw IllegalArgumentException(
                "exchangeInfo is not supported for COIN_M_FUTURES yet."
            )
        }

        try {
            val permit = limiter.reserve(URI.create(url).getPath())
            val request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build()
            val response = httpClient.send<String?>(request, HttpResponse.BodyHandlers.ofString())
            limiter.observe(
                permit, response.statusCode(),
                response.headers().firstValue(permit.rule!!.header).orElse(null),
                response.headers().firstValue("Retry-After").orElse(null)
            )
            check(!(response.statusCode() < 200 || response.statusCode() >= 300)) {
                ("Failed to fetch Binance exchangeInfo. status="
                        + response.statusCode() + ", url=" + url)
            }
            return objectMapper.readTree(response.body())
        } catch (e: IOException) {
            throw IllegalStateException("Failed to fetch Binance exchangeInfo. url=" + url, e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while fetching Binance exchangeInfo. url=" + url, e)
        }
    }

    private fun normalizeQuoteAssets(quoteAssets: MutableCollection<String>): MutableSet<String> {
        val results: MutableSet<String> = HashSet<String>()
        for (quoteAsset in quoteAssets) {
            if (quoteAsset != null && !quoteAsset.isJavaBlank()) {
                results.add(quoteAsset.trim { it <= ' ' }.uppercase())
            }
        }
        return results
    }

    companion object {
        private const val SPOT_EXCHANGE_INFO_URL = "https://api.binance.com/api/v3/exchangeInfo"
        private const val USD_M_FUTURES_EXCHANGE_INFO_URL = "https://fapi.binance.com/fapi/v1/exchangeInfo"
    }
}
