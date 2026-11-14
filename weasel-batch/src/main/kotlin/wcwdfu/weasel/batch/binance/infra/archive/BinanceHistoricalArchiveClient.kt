package wcwdfu.weasel.batch.binance.infra.archive

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component
import org.w3c.dom.Document
import org.xml.sax.InputSource
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.time.YearMonth
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

@Component
class BinanceHistoricalArchiveClient(
    private val urlBuilder: BinancePublicDataUrlBuilder,
    private val httpClient: HttpClient
) {
    @Autowired
    constructor(urlBuilder: BinancePublicDataUrlBuilder) : this(
        urlBuilder,
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    )

    fun listMonthlyKlineSymbols(marketType: MarketType?): MutableSet<String>? {
        val symbols: MutableSet<String> = LinkedHashSet<String>()
        var marker: String? = null
        do {
            val page = fetchSymbolPage(marketType, marker)
            symbols.addAll(page.symbols!!)
            marker = page.nextMarker
        } while (marker != null)
        return java.util.Set.copyOf<String>(symbols)
    }

    fun dailyKlineZipExists(marketType: MarketType?, symbol: String?, targetDay: LocalDate?): Boolean {
        val url = urlBuilder.buildDailyKlineZipUrl(marketType, symbol, "1d", targetDay)
        return klineZipExists(url)
    }

    fun monthlyKlineZipExists(
        marketType: MarketType?,
        symbol: String?,
        interval: String?,
        targetMonth: YearMonth
    ): Boolean {
        val url = urlBuilder.buildMonthlyKlineZipUrl(marketType, symbol, interval, targetMonth)
        return klineZipExists(url)
    }

    private fun klineZipExists(url: String?): Boolean {
        var lastFailure: RuntimeException? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                val request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build()
                val response = httpClient.send<Void?>(request, HttpResponse.BodyHandlers.discarding())
                if (response.statusCode() >= 200 && response.statusCode() < 300) return true
                if (response.statusCode() == 404) return false
                check(isRetryable(response.statusCode())) { "Failed to check Binance historical ZIP. status=" + response.statusCode() }
                lastFailure = IllegalStateException(
                    "Retryable Binance historical ZIP response. status=" + response.statusCode()
                )
            } catch (e: IOException) {
                lastFailure = IllegalStateException("Failed to check Binance historical ZIP.", e)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("Interrupted while checking Binance historical ZIP.", e)
            }
        }
        throw if (lastFailure == null) IllegalStateException("Failed to check Binance historical ZIP.") else lastFailure
    }

    private fun fetchSymbolPage(marketType: MarketType?, marker: String?): ArchiveSymbolPage {
        val url = urlBuilder.buildMonthlyKlineSymbolListingUrl(marketType!!, marker)
        try {
            val request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build()
            val response = httpClient.send<String?>(request, HttpResponse.BodyHandlers.ofString())
            check(!(response.statusCode() < 200 || response.statusCode() >= 300)) { "Failed to list Binance historical symbols. status=" + response.statusCode() }
            return parseSymbolPage(response.body()!!, urlBuilder.monthlyKlineSymbolPrefix(marketType))
        } catch (e: IOException) {
            throw IllegalStateException("Failed to list Binance historical symbols.", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while listing Binance historical symbols.", e)
        }
    }

    fun parseSymbolPage(body: String, expectedPrefix: String?): ArchiveSymbolPage {
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            val document = factory.newDocumentBuilder().parse(InputSource(StringReader(body)))

            val symbols: MutableSet<String> = LinkedHashSet<String>()
            val prefixes = document.getElementsByTagName("CommonPrefixes")
            for (index in 0..<prefixes.getLength()) {
                val children = prefixes.item(index).getChildNodes()
                for (childIndex in 0..<children.getLength()) {
                    if ("Prefix" != children.item(childIndex).getNodeName()) continue
                    val symbol = extractSymbol(children.item(childIndex).getTextContent(), expectedPrefix)
                    if (symbol != null) symbols.add(symbol)
                }
            }

            val truncated: Boolean = textContent(document, "IsTruncated").toBoolean()
            val nextMarker = if (truncated) textContent(document, "NextMarker") else null
            check(!(truncated && (nextMarker == null || nextMarker.isJavaBlank()))) { "Truncated Binance symbol listing did not contain NextMarker." }
            return ArchiveSymbolPage(java.util.Set.copyOf<String>(symbols), blankToNull(nextMarker))
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("Failed to parse Binance historical symbol listing.", e)
        }
    }

    private fun extractSymbol(value: String?, expectedPrefix: String?): String? {
        if (value == null || !value.startsWith(expectedPrefix!!) || !value.endsWith("/")) return null
        val symbol: String = value.substring(expectedPrefix.length, value.length - 1)
        return if (symbol.isJavaBlank() || symbol.contains("/")) null else symbol
    }

    private fun textContent(document: Document, tagName: String?): String? {
        val nodes = document.getElementsByTagName(tagName)
        return if (nodes.getLength() == 0) null else nodes.item(0).getTextContent()
    }

    private fun blankToNull(value: String?): String? { return if (value == null || value.isJavaBlank()) null else value }

    private fun isRetryable(statusCode: Int): Boolean { return statusCode == 429 || statusCode >= 500 }

    @kotlin.jvm.JvmRecord
    data class ArchiveSymbolPage(val symbols: MutableSet<String>?, val nextMarker: String?)
    companion object { private const val MAX_ATTEMPTS = 3 }
}
