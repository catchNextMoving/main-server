package wcwdfu.weasel.tradingjournal.infra.binance

import java.util.HexFormat
import java.util.UUID

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.tradingjournal.service.TradingJournalExecution
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.sql.ResultSet
import java.util.*
import java.util.function.Supplier

/** Durable pagination progress for a sync suspended between individual HTTP requests.  */
@Component
class BinanceSyncRequestCheckpoint(
    private val jdbc: JdbcTemplate,
    private val mapper: ObjectMapper,
    private val execution: TradingJournalExecution
) {
    private val currentJob = ThreadLocal<UUID?>()

    fun inJob(jobId: UUID?, action: Runnable) {
        check(currentJob.get() == null) { "Nested Binance sync checkpoint scope." }
        currentJob.set(jobId)
        try { action.run() } finally {
            currentJob.remove()
        }
    }

    fun read(path: String, parameters: MutableMap<String, String>?, fetch: Supplier<JsonNode?>): JsonNode? {
        beforeRequest()
        val jobId = currentJob.get()
        if (jobId == null || !isHistory(path)) return fetch.get()
        val key = digest(path + TreeMap<String, String>(parameters))
        val cached = jdbc.query<String>(
            """select response_json from trading_sync_http_checkpoint where sync_job_id = ? and request_hash = ?""", RowMapper { rs: ResultSet?, row: Int -> rs!!.getString(1) }, jobId, key
        )
        if (!cached.isEmpty()) return mapper.readTree(cached.first())
        val response = fetch.get()
        if (response == null || !response.isArray()) return response
        // Keep only fields required to resume parsing. In particular, Wallet
        // addresses/tags and arbitrary provider payloads must not enter the DB.
        val safe = mapper.createArrayNode()
        for (row in response) {
            val item = mapper.createObjectNode()
            for (field in fields(path)) { if (row.has(field)) item.set(field, row.get(field)) }
            safe.add(item)
        }
        execution.write<Int?>(Supplier {
            jdbc.update(
                """insert into trading_sync_http_checkpoint(sync_job_id, request_hash, response_json)
values (?, ?, ?) on conflict do nothing""", jobId, key, safe.toString()
            )
        })
        return response
    }

    fun beforeRequest() { execution.check() }

    private fun fields(path: String): MutableList<String> {
        return when (path) {
            "/fapi/v1/allOrders" -> mutableListOf<String>("symbol", "executedQty")
            "/fapi/v1/income" -> mutableListOf<String>("tranId", "incomeType", "asset", "symbol", "income", "time")
            "/fapi/v1/userTrades" -> mutableListOf<String>(
                "id", "orderId", "symbol", "side", "positionSide", "price",
                "qty", "quoteQty", "commission", "commissionAsset", "realizedPnl", "time", "maker"
            )

            else -> mutableListOf<String>(
                "id", "coin", "amount", "status", "network", "txId", "insertTime",
                "completeTime", "applyTime", "transactionFee"
            )
        }
    }

    fun clear(jobId: UUID?) { jdbc.update("delete from trading_sync_http_checkpoint where sync_job_id = ?", jobId) }

    @Scheduled(fixedDelay = 3600000)
    fun purgeAbandonedCheckpoints() {
        jdbc.update(
            """delete from trading_sync_http_checkpoint h using trading_sync_job j
where h.sync_job_id = j.id and h.created_at < current_timestamp - interval '7 days'
    and j.status in ('FAILED', 'COMPLETED', 'PARTIALLY_COMPLETED', 'WAITING_QUOTA')"""
        )
    }

    private fun isHistory(path: String): Boolean {
        return when (path) {
            "/fapi/v1/userTrades", "/fapi/v1/allOrders", "/fapi/v1/income", "/sapi/v1/capital/deposit/hisrec", "/sapi/v1/capital/withdraw/history" -> true
            else -> false
        }
    }

    private fun digest(value: String): String? {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                    .digest(value.toByteArray(StandardCharsets.UTF_8))
            )
        } catch (exception: NoSuchAlgorithmException) {
            throw IllegalStateException(exception)
        }
    }
}
