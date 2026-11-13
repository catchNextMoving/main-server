package wcwdfu.weasel.tradingjournal.infra.binance

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.min
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.ArrayList
import java.util.HashSet
import java.util.HexFormat
import java.util.LinkedHashMap

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatusCode
import org.springframework.http.client.ClientHttpResponse
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.function.Predicate
import java.util.function.Supplier
import java.util.stream.Collectors
import java.util.zip.ZipInputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class BinanceUsdmUserDataClient @kotlin.jvm.JvmOverloads constructor(
    baseUrl: String, requestTimeout: Duration, clock: Clock, limiter: BinanceRequestWeightLimiter? = null,
    checkpoints: BinanceSyncRequestCheckpoint? = null
) {
    private val restClient: RestClient
    private val clock: Clock
    private val baseUrl: String?
    private val limiter: BinanceRequestWeightLimiter?
    private val checkpoints: BinanceSyncRequestCheckpoint?

    @Autowired
    constructor(
        @Value("\${app.trading-journal.binance-base-url:https://fapi.binance.com}") baseUrl: String,
        @Value("\${app.trading-journal.request-timeout:20s}") requestTimeout: Duration,
        limiter: BinanceRequestWeightLimiter?,
        checkpoints: BinanceSyncRequestCheckpoint?
    ) : this(baseUrl, requestTimeout, Clock.systemUTC(), limiter, checkpoints)

    init {
        require(!(limiter != null && requestTimeout.compareTo(limiter.requestLease()) >= 0)) { "Binance HTTP timeout must be shorter than the request lease." }
        this.baseUrl = baseUrl
        this.clock = clock
        this.limiter = limiter
        this.checkpoints = checkpoints
        val factory = JdkClientHttpRequestFactory()
        factory.setReadTimeout(requestTimeout)
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build()
    }

    fun validateCredentials(credentials: Credentials) {
        signedGet("/fapi/v3/account", java.util.Map.of<String, String>("recvWindow", "5000"), credentials)
    }

    fun accountAlias(credentials: Credentials): String? {
        val balances = signedGet("/fapi/v3/balance", java.util.Map.of<String, String>("recvWindow", "5000"), credentials)
        if (balances == null || !balances.isArray() || balances.size() == 0) {
            throw BinanceJournalClientException("BINANCE_ACCOUNT_ALIAS_MISSING")
        }
        var alias: String? = null
        for (balance in balances) {
            val value = text(balance, "accountAlias")
            if (value == null || value.isJavaBlank() || value.length > 100) {
                throw BinanceJournalClientException("BINANCE_ACCOUNT_ALIAS_MISSING")
            }
            if (alias != null && alias != value) {
                throw BinanceJournalClientException("BINANCE_ACCOUNT_ALIAS_INCONSISTENT")
            }
            alias = value
        }
        return alias
    }

    fun requestArchive(kind: String?, fromEpochMs: Long, toEpochMs: Long, credentials: Credentials): String =
        requestArchive(kind, fromEpochMs, toEpochMs, credentials, Runnable {})

    fun requestArchive(
        kind: String?, fromEpochMs: Long, toEpochMs: Long, credentials: Credentials,
        beforeSend: Runnable
    ): String {
        val response = signedGet(
            archivePath(kind), java.util.Map.of<String, String>(
                "startTime", fromEpochMs.toString(),
                "endTime", toEpochMs.toString(),
                "recvWindow", "5000"
            ), credentials, beforeSend
        )
        val id = text(response, "downloadId", "id")
        if (id == null || id.isJavaBlank()) throw BinanceJournalClientException("BINANCE_ARCHIVE_ID_MISSING")
        return id
    }

    fun archiveStatus(kind: String?, id: String, credentials: Credentials): ArchiveStatus {
        val response = signedGet(
            archivePath(kind) + "/id", java.util.Map.of<String, String>(
                "downloadId", id,
                "recvWindow", "5000"
            ), credentials
        )
        val status = text(response, "status")
        val url = text(response, "url", "downloadLink", "link")
        return ArchiveStatus(if (status == null) "processing" else status, url)
    }

    fun downloadArchive(url: String?): ByteArray? {
        if (checkpoints != null) checkpoints.beforeRequest()
        val uri = URI.create(url)
        if (!isTrustedArchiveUri(uri)) throw BinanceJournalClientException("BINANCE_ARCHIVE_URL_REJECTED")
        return restClient.get().uri(uri).retrieve().body<ByteArray>(ByteArray::class.java)
    }

    fun isTrustedArchiveUri(uri: URI): Boolean {
        val base = URI.create(baseUrl)
        val host = uri.getHost()
        val sameHost = host != null && host.equals(base.getHost(), ignoreCase = true)
        val binanceHost = host != null && ("binance.com".equals(host, ignoreCase = true)
                || host.lowercase().endsWith(".binance.com")
                )
        val archiveHost = host != null && BINANCE_ARCHIVE_HOSTS.contains(
            host.lowercase()
        )
        return ("https".equals(uri.getScheme(), ignoreCase = true) && (sameHost || binanceHost || archiveHost))
                || ("http".equals(uri.getScheme(), ignoreCase = true) && sameHost)
    }

    fun parseTradeArchive(archive: ByteArray): MutableList<ImportedFill> {
        return csvRows(archive, ArchiveKind.TRADE).stream().map<ImportedFill> { row: MutableMap<String, String>? ->
            ImportedFill(
                number(row!!, "id", "tradeId", "Trade Id").longValueExact(),
                number(row, "orderId", "Order Id").longValueExact(),
                required(row, "symbol", "Symbol"),
                required(row, "side", "Side").uppercase(),
                value(row, mutableListOf<String>("positionSide", "Position Side"), "BOTH")!!
                    .uppercase(),
                number(row, "price", "Price"),
                number(row, "qty", "quantity", "Quantity"),
                number(row, "quoteQty", "quoteQuantity", "Amount"),
                monetaryNumber(row, "commission", "Fee"),
                monetaryAsset(row, "commissionAsset", "Fee"),
                number(row, "realizedPnl", "Realized Profit"),
                epochMillis(row, "time", "executedAtEpochMs", "Time(UTC)"),
                value(row, mutableListOf<String>("maker", "isMaker", "Maker"), "false").toBoolean()
            )
        }.toList()
    }

    fun parseIncomeArchive(archive: ByteArray): MutableList<ImportedLedgerEvent> {
        return csvRows(archive, ArchiveKind.INCOME).stream()
            .map<ImportedLedgerEvent> { row: MutableMap<String, String>? ->
                ImportedLedgerEvent(
                    number(row!!, "tranId", "transactionId", "Transaction ID").longValueExact(),
                    required(row, "incomeType", "type"),
                    required(row, "asset", "Asset"),
                    value(row, mutableListOf<String>("symbol", "Symbol"), ""),
                    number(row, "income", "amount", "Amount"),
                    epochMillis(row, "time", "occurredAtEpochMs", "Date(UTC)")
                )
            }.toList()
    }

    // Binance limits time-filtered userTrades and allOrders requests to seven days and 1,000 rows.
    // Split full pages by time rather than accepting a truncated response as a complete history.
    fun tradedSymbols(range: InstantRange, credentials: Credentials): MutableSet<String> {
        val symbols: MutableSet<String> = HashSet<String>()
        forEachSevenDayRange(
            range,
            RangeConsumer { from: Long, to: Long -> collectTradedSymbols(from, to, credentials, symbols) })
        return symbols
    }

    fun trades(symbol: String, range: InstantRange, credentials: Credentials): MutableList<ImportedFill> {
        val result: MutableList<ImportedFill> = ArrayList<ImportedFill>()
        forEachSevenDayRange(
            range,
            RangeConsumer { from: Long, to: Long -> collectTrades(symbol, from, to, credentials, result) })
        return result
    }

    fun income(range: InstantRange, credentials: Credentials): MutableList<ImportedLedgerEvent> {
        val result: MutableList<ImportedLedgerEvent> = ArrayList<ImportedLedgerEvent>()
        forEachSevenDayRange(range, RangeConsumer { from: Long, to: Long ->
            var page = 1
            while (true) {
                val rows = requireArray(signedGet(
                    "/fapi/v1/income", java.util.Map.of<String, String>(
                        "startTime", from.toString(), "endTime", to.toString(),
                        "page", page.toString(), "limit", "1000", "recvWindow", "5000"
                    ), credentials
                ))
                for (row in rows) result.add(
                    ImportedLedgerEvent(
                        longField(row, "tranId"), stringField(row, "incomeType"), stringField(row, "asset"),
                        if (text(row, "symbol") == null) "" else text(row, "symbol"),
                        decimalField(row, "income"), longField(row, "time")
                    )
                )
                if (rows.size() < 1000) break
                page++
            }
        })
        return result
    }

    private fun collectTradedSymbols(from: Long, to: Long, credentials: Credentials, symbols: MutableSet<String>) {
        val rows = requireArray(signedGet(
            "/fapi/v1/allOrders", java.util.Map.of<String, String>(
                "startTime", from.toString(), "endTime", to.toString(),
                "limit", "1000", "recvWindow", "5000"
            ), credentials
        ))
        if (rows.size() == 1000) {
            splitRange(
                from,
                to,
                RangeConsumer { start: Long, end: Long -> collectTradedSymbols(start, end, credentials, symbols) })
            return
        }
        for (row in rows) { if (decimalField(row, "executedQty").signum() > 0) symbols.add(stringField(row, "symbol")) }
    }

    private fun collectTrades(
        symbol: String,
        from: Long,
        to: Long,
        credentials: Credentials,
        result: MutableList<ImportedFill>
    ) {
        val rows = requireArray(signedGet(
            "/fapi/v1/userTrades", java.util.Map.of<String, String>(
                "symbol", symbol, "startTime", from.toString(), "endTime", to.toString(),
                "limit", "1000", "recvWindow", "5000"
            ), credentials
        ))
        if (rows.size() == 1000) {
            splitRange(
                from,
                to,
                RangeConsumer { start: Long, end: Long -> collectTrades(symbol, start, end, credentials, result) })
            return
        }
        for (row in rows) result.add(
            ImportedFill(
                longField(row, "id"), longField(row, "orderId"), stringField(row, "symbol"),
                stringField(row, "side"), stringField(row, "positionSide"),
                decimalField(row, "price"), decimalField(row, "qty"), decimalField(row, "quoteQty"),
                decimalField(row, "commission"), stringField(row, "commissionAsset"),
                decimalField(row, "realizedPnl"), longField(row, "time"), booleanField(row, "maker")
            )
        )
    }

    private fun forEachSevenDayRange(range: InstantRange, consumer: RangeConsumer) {
        var cursor = range.from!!.toEpochMilli()
        val end = range.to!!.toEpochMilli()
        while (cursor <= end) {
            val boundary: Long = min(end, cursor + Duration.ofDays(7).toMillis() - 1)
            consumer.accept(cursor, boundary)
            cursor = boundary + 1
        }
    }

    private fun splitRange(from: Long, to: Long, consumer: RangeConsumer) {
        if (from == to) throw BinanceJournalClientException("BINANCE_RECENT_HISTORY_PAGE_OVERFLOW")
        val middle = from + (to - from) / 2
        consumer.accept(from, middle)
        consumer.accept(middle + 1, to)
    }

    private fun requireArray(rows: JsonNode?): JsonNode {
        if (rows == null || !rows.isArray()) throw BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID")
        return rows
    }

    private fun stringField(row: JsonNode?, field: String): String {
        val value = text(row, field)
        if (value == null || value.isJavaBlank()) throw BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID")
        return value
    }

    private fun longField(row: JsonNode?, field: String): Long {
        try { return stringField(row, field).toLong() } catch (exception: NumberFormatException) {
            throw BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID", exception)
        }
    }

    private fun decimalField(row: JsonNode?, field: String): BigDecimal {
        try { return BigDecimal(stringField(row, field)) } catch (exception: NumberFormatException) {
            throw BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID", exception)
        }
    }

    private fun booleanField(row: JsonNode?, field: String): Boolean { return stringField(row, field).toBoolean() }

    @kotlin.jvm.JvmRecord
    data class InstantRange(val from: Instant?, val to: Instant?)

    private fun interface RangeConsumer { fun accept(from: Long, to: Long) }

    private fun signedGet(
        path: String?,
        parameters: MutableMap<String, String>?,
        credentials: Credentials
    ): JsonNode? {
        return if (checkpoints == null)
            signedGet(path, parameters, credentials, Runnable {})
        else
            checkpoints.read(path!!, parameters, Supplier { signedGet(path, parameters, credentials, Runnable {}) })
    }

    private fun signedGet(
        path: String?, parameters: MutableMap<String, String>?, credentials: Credentials,
        beforeSend: Runnable
    ): JsonNode? {
        if (checkpoints != null) checkpoints.beforeRequest()
        // Admission precedes monthly quota reservation and signing. Never wait on
        // a permit with an already-expired Binance recvWindow signature.
        val permit = if (limiter == null) null else limiter.reserve(path!!)
        try { beforeSend.run() } catch (exception: RuntimeException) {
            if (permit != null) {
                try { limiter!!.cancelUnsent(permit) } catch (cancellationFailure: RuntimeException) {
                    // Retain the original local failure; stale weight expires conservatively.
                    exception.addSuppressed(cancellationFailure)
                }
            }
            throw exception
        }
        val signed: MutableMap<String, String> = TreeMap<String, String>(parameters)
        signed.put("timestamp", clock.millis().toString())
        val query = query(signed)
        val signature = hmac(query, credentials.apiSecret!!)
        return restClient.get()
            .uri(path + "?" + query + "&signature=" + signature)
            .header("X-MBX-APIKEY", credentials.apiKey!!)
            .header(HttpHeaders.ACCEPT, "application/json")
            .retrieve()
            .onStatus(
                Predicate { status: HttpStatusCode -> true },
                RestClient.ResponseSpec.ErrorHandler { request: HttpRequest?, response: ClientHttpResponse ->
                    if (permit != null) limiter!!.observe(
                        permit, response.getStatusCode().value(),
                        response.getHeaders().getFirst(permit.rule!!.header!!),
                        response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)
                    )
                    if (response.getStatusCode().isError()) {
                        throw RestClientResponseException(
                            "Binance request failed", response.getStatusCode().value(),
                            response.getStatusText(), response.getHeaders(), response.getBody().readAllBytes(),
                            StandardCharsets.UTF_8
                        )
                    }
                })
            .body<JsonNode>(JsonNode::class.java)
    }

    private fun archivePath(kind: String?): String {
        return if ("TRADE" == kind) "/fapi/v1/trade/asyn" else "/fapi/v1/income/asyn"
    }

    private fun query(values: MutableMap<String, String>): String {
        return values.entries.stream()
            .map<String> { entry: MutableMap.MutableEntry<String, String>? ->
                encode(entry!!.key) + "=" + encode(
                    entry.value
                )
            }
            .collect(Collectors.joining("&"))
    }

    private fun encode(value: String): String {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
    }

    private fun hmac(query: String, secret: String): String? {
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
            return HexFormat.of().formatHex(mac.doFinal(query.toByteArray(StandardCharsets.UTF_8)))
        } catch (exception: GeneralSecurityException) {
            throw BinanceJournalClientException("BINANCE_SIGNATURE_FAILED", exception)
        }
    }

    private fun csvRows(archive: ByteArray, kind: ArchiveKind?): MutableList<MutableMap<String, String>> {
        try {
            val csv = unzipIfNeeded(archive)
            val content: String = String(csv, StandardCharsets.UTF_8).replace("\r\n", "\n")
            val lines: Array<String?> = content.split("\n".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
            if (lines.size == 0) throw BinanceJournalClientException("BINANCE_ARCHIVE_INVALID")
            val headers =
                splitCsv(lines[0]!!).stream().map<String> { value: String -> this.normalizeHeader(value) }.toList()
            if (!validArchiveHeaders(headers, kind)) throw BinanceJournalClientException("BINANCE_ARCHIVE_INVALID")
            val rows: MutableList<MutableMap<String, String>> = ArrayList<MutableMap<String, String>>()
            for (index in 1..<lines.size) {
                if (lines[index]!!.isJavaBlank()) continue
                val values = splitCsv(lines[index]!!)
                val row: MutableMap<String, String> = LinkedHashMap<String, String>()
                for (column in headers.indices) {
                    row.put(headers.get(column), if (column < values.size) values.get(column) else "")
                }
                rows.add(row)
            }
            return rows
        } catch (exception: IOException) {
            throw BinanceJournalClientException("BINANCE_ARCHIVE_INVALID", exception)
        }
    }

    private fun validArchiveHeaders(headers: MutableList<String>, kind: ArchiveKind?): Boolean {
        if (kind == ArchiveKind.TRADE) {
            return hasHeader(headers, "id", "tradeId", "Trade Id")
                    && hasHeader(headers, "orderId", "Order Id")
                    && hasHeader(headers, "symbol", "Symbol")
                    && hasHeader(headers, "side", "Side")
                    && hasHeader(headers, "price", "Price")
                    && hasHeader(headers, "qty", "quantity", "Quantity")
                    && hasHeader(headers, "quoteQty", "quoteQuantity", "Amount")
                    && hasHeader(headers, "commission", "Fee")
                    && hasHeader(headers, "commissionAsset", "Fee")
                    && hasHeader(headers, "realizedPnl", "Realized Profit")
                    && hasHeader(headers, "time", "executedAtEpochMs", "Time(UTC)")
        }
        return hasHeader(headers, "tranId", "transactionId", "Transaction ID")
                && hasHeader(headers, "incomeType", "type")
                && hasHeader(headers, "asset", "Asset")
                && hasHeader(headers, "income", "amount", "Amount")
                && hasHeader(headers, "time", "occurredAtEpochMs", "Date(UTC)")
    }

    private fun hasHeader(headers: MutableList<String>, vararg names: String?): Boolean {
        for (name in names) { if (headers.contains(name)) return true }
        return false
    }

    private enum class ArchiveKind { TRADE, INCOME }

    @kotlin.Throws(IOException::class)
    private fun unzipIfNeeded(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return bytes
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            ByteArrayOutputStream().use { output ->
                val entry = zip.nextEntry
                if (entry == null || entry.isDirectory()) throw IOException("Archive contains no CSV entry.")
                zip.transferTo(output)
                return output.toByteArray()
            }
        }
    }

    private fun splitCsv(line: String): MutableList<String> {
        val values: MutableList<String> = ArrayList<String>()
        val current = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val character = line.get(index)
            if (character == '"') {
                if (quoted && index + 1 < line.length && line.get(index + 1) == '"') {
                    current.append('"')
                    index++
                } else quoted = !quoted
            } else if (character == ',' && !quoted) {
                values.add(current.toString())
                current.setLength(0)
            } else current.append(character)
            index++
        }
        values.add(current.toString())
        return values
    }

    private fun number(row: MutableMap<String, String>, vararg names: String?): BigDecimal {
        return BigDecimal(required(row, *names))
    }

    private fun monetaryNumber(
        row: MutableMap<String, String>,
        directName: String?,
        compositeName: String
    ): BigDecimal {
        val direct = row.get(directName)
        if (direct != null && !direct.isJavaBlank()) return BigDecimal(direct)
        val composite: String = required(row, compositeName).trim { it <= ' ' }
        val separator: Int = composite.indexOf(' ')
        return BigDecimal(if (separator < 0) composite else composite.substring(0, separator))
    }

    private fun monetaryAsset(row: MutableMap<String, String>, directName: String?, compositeName: String): String {
        val direct = row.get(directName)
        if (direct != null && !direct.isJavaBlank()) return direct
        val composite: String = required(row, compositeName).trim { it <= ' ' }
        val separator: Int = composite.lastIndexOf(' ')
        if (separator < 0 || separator == composite.length - 1) {
            throw BinanceJournalClientException("BINANCE_ARCHIVE_FIELD_MISSING")
        }
        return composite.substring(separator + 1)
    }

    private fun epochMillis(row: MutableMap<String, String>, vararg names: String?): Long {
        val value: String = required(row, *names).trim { it <= ' ' }
        if (value.matches("\\d+".toRegex())) return BigDecimal(value).longValueExact()
        return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()
    }

    private fun required(row: MutableMap<String, String>, vararg names: String?): String {
        for (name in names) {
            val value = row.get(name)
            if (value != null && !value.isJavaBlank()) return value
        }
        throw BinanceJournalClientException("BINANCE_ARCHIVE_FIELD_MISSING")
    }

    private fun value(row: MutableMap<String, String>, name: String?, fallback: String?): String? {
        val value = row.get(name)
        return if (value == null || value.isJavaBlank()) fallback else value
    }

    private fun value(row: MutableMap<String, String>, names: MutableList<String>, fallback: String?): String? {
        for (name in names) {
            val value = row.get(name)
            if (value != null && !value.isJavaBlank()) return value
        }
        return fallback
    }

    private fun normalizeHeader(value: String): String {
        return value.replace("\uFEFF", "").trim { it <= ' ' }
    }

    private fun text(node: JsonNode?, vararg fields: String?): String? {
        for (field in fields) {
            val value = if (node == null) null else node.get(field)
            if (value != null && !value.isNull()) return value.asText()
        }
        return null
    }

    @kotlin.jvm.JvmRecord
    data class Credentials(val apiKey: String?, val apiSecret: String?)

    @kotlin.jvm.JvmRecord
    data class ArchiveStatus(val status: String?, val url: String?) {
        fun ready(): Boolean {
            return url != null && !url.isJavaBlank() && ("completed".equals(status, ignoreCase = true) || "ready".equals(
                status,
                ignoreCase = true
            ))
        }
    }

    companion object {
        private val BINANCE_ARCHIVE_HOSTS: MutableSet<String> = mutableSetOf<String>(
            "d11ggcthlh2gdm.cloudfront.net"
        )
    }
}
