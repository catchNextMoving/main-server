package wcwdfu.weasel.tradingjournal.infra.binance

import wcwdfu.weasel.common.text.isJavaBlank

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.ArrayList
import java.util.HexFormat
import java.util.TreeMap
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatusCode
import org.springframework.http.client.ClientHttpResponse
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedWalletTransaction
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.function.Predicate
import java.util.function.Supplier
import java.util.stream.Collectors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class BinanceWalletUserDataClient @kotlin.jvm.JvmOverloads constructor(
    baseUrl: String, requestTimeout: Duration, clock: Clock, limiter: BinanceRequestWeightLimiter? = null,
    checkpoints: BinanceSyncRequestCheckpoint? = null
) {
    private val restClient: RestClient
    private val clock: Clock
    private val limiter: BinanceRequestWeightLimiter?
    private val checkpoints: BinanceSyncRequestCheckpoint?

    @Autowired
    constructor(
        @Value("\${app.trading-journal.wallet-base-url:https://api.binance.com}") baseUrl: String,
        @Value("\${app.trading-journal.request-timeout:20s}") requestTimeout: Duration,
        limiter: BinanceRequestWeightLimiter?,
        checkpoints: BinanceSyncRequestCheckpoint?
    ) : this(baseUrl, requestTimeout, Clock.systemUTC(), limiter, checkpoints)

    init {
        require(!(limiter != null && requestTimeout.compareTo(limiter.requestLease()) >= 0)) { "Binance HTTP timeout must be shorter than the request lease." }
        this.clock = clock
        this.limiter = limiter
        this.checkpoints = checkpoints
        val factory = JdkClientHttpRequestFactory()
        factory.setReadTimeout(requestTimeout)
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build()
    }

    fun validateReadOnlyPermission(credentials: BinanceUsdmUserDataClient.Credentials) {
        val response: JsonNode?
        try {
            response = signedGet(
                "/sapi/v1/account/apiRestrictions",
                java.util.Map.of<String, String>("recvWindow", "5000"),
                credentials
            )
        } catch (exception: RestClientException) {
            throw BinanceJournalClientException("BINANCE_API_KEY_PERMISSION_CHECK_FAILED", exception)
        }
        if (response == null) throw BinanceJournalClientException("BINANCE_API_KEY_PERMISSIONS_INVALID")
        for (required in mutableListOf<String>("enableWithdrawals", "enableSpotAndMarginTrading", "enableFutures")) {
            if (!response.has(required) || !response.path(required).isBoolean()) {
                throw BinanceJournalClientException("BINANCE_API_KEY_PERMISSIONS_INVALID")
            }
        }
        for (permission in WRITE_PERMISSIONS) {
            if (response.has(permission) && !response.path(permission).isBoolean()) {
                throw BinanceJournalClientException("BINANCE_API_KEY_PERMISSIONS_INVALID")
            }
        }
        val enabled: MutableList<String> = WRITE_PERMISSIONS.stream()
            .filter { permission: String -> response.path(permission).asBoolean(false) }
            .toList()
        if (!enabled.isEmpty()) throw BinanceUnsafeApiKeyPermissionsException(enabled)
        if (!response.path("enableReading").asBoolean(false)) {
            throw BinanceJournalClientException("BINANCE_WALLET_READING_REQUIRED")
        }
    }

    fun deposits(
        from: Instant,
        to: Instant,
        credentials: BinanceUsdmUserDataClient.Credentials
    ): MutableList<ImportedWalletTransaction>? {
        return history("DEPOSIT", "/sapi/v1/capital/deposit/hisrec", from, to, credentials)
    }

    fun withdrawals(
        from: Instant,
        to: Instant,
        credentials: BinanceUsdmUserDataClient.Credentials
    ): MutableList<ImportedWalletTransaction>? {
        return history("WITHDRAWAL", "/sapi/v1/capital/withdraw/history", from, to, credentials)
    }

    private fun history(
        direction: String?,
        path: String?,
        from: Instant,
        to: Instant,
        credentials: BinanceUsdmUserDataClient.Credentials
    ): MutableList<ImportedWalletTransaction>? {
        val result: MutableList<ImportedWalletTransaction> = ArrayList<ImportedWalletTransaction>()
        var offset = 0
        while (true) {
            val parameters: MutableMap<String, String> = TreeMap<String, String>()
            parameters.put("startTime", from.toEpochMilli().toString())
            parameters.put("endTime", to.toEpochMilli().toString())
            parameters.put("offset", offset.toString())
            parameters.put("limit", PAGE_LIMIT.toString())
            parameters.put("recvWindow", "5000")
            if ("DEPOSIT" == direction) parameters.put("includeSource", "false")
            val response = signedGet(path, parameters, credentials)
            if (response == null || !response.isArray()) {
                throw BinanceJournalClientException("BINANCE_WALLET_RESPONSE_INVALID")
            }
            val page: MutableList<ImportedWalletTransaction> = ArrayList<ImportedWalletTransaction>()
            response.forEach({ node: JsonNode -> page.add(parse(direction, node)) })
            result.addAll(page)
            if (page.size < PAGE_LIMIT) return java.util.List.copyOf<ImportedWalletTransaction>(result)
            offset += PAGE_LIMIT
        }
    }

    private fun parse(direction: String?, node: JsonNode): ImportedWalletTransaction {
        val recordId = requiredText(node, "id")
        val asset = requiredText(node, "coin")
        val amount = BigDecimal(requiredText(node, "amount"))
        val status = node.path("status").asInt(Int.MIN_VALUE)
        if (status == Int.MIN_VALUE) throw BinanceJournalClientException("BINANCE_WALLET_FIELD_MISSING")
        val network = optionalText(node, "network")
        val txId = optionalText(node, "txId")
        if ("DEPOSIT" == direction) {
            val occurredAt = Instant.ofEpochMilli(requiredLong(node, "insertTime"))
            val completedAt = optionalEpochMillis(node, "completeTime")
            return ImportedWalletTransaction(
                direction, recordId, asset, amount, null, network, status.toString(),
                depositStatus(status), txId, occurredAt, completedAt
            )
        }
        val occurredAt = parseUtc(requiredText(node, "applyTime"))
        val completed = optionalText(node, "completeTime")
        return ImportedWalletTransaction(
            direction, recordId, asset, amount, optionalDecimal(node, "transactionFee"), network,
            status.toString(), withdrawalStatus(status), txId, occurredAt,
            if (completed == null) null else parseUtc(completed)
        )
    }

    private fun depositStatus(status: Int): String {
        return when (status) {
            0 -> "PENDING"
            1 -> "COMPLETED"
            2 -> "REJECTED"
            6 -> "CREDITED_LOCKED"
            7 -> "WRONG_DEPOSIT"
            8 -> "AWAITING_CONFIRMATION"
            else -> "UNKNOWN"
        }
    }

    private fun withdrawalStatus(status: Int): String {
        return when (status) {
            0 -> "EMAIL_SENT"
            2 -> "AWAITING_APPROVAL"
            3 -> "REJECTED"
            4 -> "PROCESSING"
            6 -> "COMPLETED"
            else -> "UNKNOWN"
        }
    }

    private fun signedGet(
        path: String?,
        parameters: MutableMap<String, String>?,
        credentials: BinanceUsdmUserDataClient.Credentials
    ): JsonNode? {
        return if (checkpoints == null)
            sendSignedGet(path, parameters, credentials)
        else
            checkpoints.read(path!!, parameters, Supplier { sendSignedGet(path, parameters, credentials) })
    }

    private fun sendSignedGet(
        path: String?,
        parameters: MutableMap<String, String>?,
        credentials: BinanceUsdmUserDataClient.Credentials
    ): JsonNode? {
        if (checkpoints != null) checkpoints.beforeRequest()
        val permit = if (limiter == null) null else limiter.reserve(path!!)
        val signed: MutableMap<String, String> = TreeMap<String, String>(parameters)
        signed.put("timestamp", clock.millis().toString())
        val query = signed.entries.stream()
            .map<String> { entry: MutableMap.MutableEntry<String, String>? ->
                encode(entry!!.key) + "=" + encode(
                    entry.value
                )
            }
            .collect(Collectors.joining("&"))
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

    private fun requiredText(node: JsonNode?, field: String?): String {
        val value = optionalText(node, field)
        if (value == null) throw BinanceJournalClientException("BINANCE_WALLET_FIELD_MISSING")
        return value
    }

    private fun optionalText(node: JsonNode?, field: String?): String? {
        val value = if (node == null) null else node.get(field)
        if (value == null || value.isNull() || value.asText().isJavaBlank()) return null
        return value.asText()
    }

    private fun requiredLong(node: JsonNode?, field: String?): Long {
        val value = if (node == null) null else node.get(field)
        if (value == null || value.isNull() || !value.canConvertToLong()) {
            throw BinanceJournalClientException("BINANCE_WALLET_FIELD_MISSING")
        }
        return value.asLong()
    }

    private fun optionalEpochMillis(node: JsonNode?, field: String?): Instant? {
        val value = if (node == null) null else node.get(field)
        return if (value == null || value.isNull() || !value.canConvertToLong())
            null
        else
            Instant.ofEpochMilli(value.asLong())
    }

    private fun optionalDecimal(node: JsonNode?, field: String?): BigDecimal? {
        val value = optionalText(node, field)
        return if (value == null) null else BigDecimal(value)
    }

    private fun parseUtc(value: String): Instant? {
        return LocalDateTime.parse(value, BINANCE_TIME).toInstant(ZoneOffset.UTC)
    }

    private fun encode(value: String): String? {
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

    companion object {
        const val PAGE_LIMIT: Int = 1000
        private val BINANCE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val WRITE_PERMISSIONS: MutableList<String> = mutableListOf<String>(
            "enableWithdrawals", "enableSpotAndMarginTrading", "enableFutures", "enableMargin",
            "enableInternalTransfer", "permitsUniversalTransfer", "enableVanillaOptions",
            "enableFixApiTrade", "enablePortfolioMarginTrading"
        )
    }
}
