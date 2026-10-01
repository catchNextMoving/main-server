package wcwdfu.weasel.tradingjournal.infra.binance;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.tradingjournal.service.TradingJournalExecution;

/** Durable pagination progress for a sync suspended between individual HTTP requests. */
@Component
public class BinanceSyncRequestCheckpoint {

    private final ThreadLocal<UUID> currentJob = new ThreadLocal<>();
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TradingJournalExecution execution;

    public BinanceSyncRequestCheckpoint(JdbcTemplate jdbc, ObjectMapper mapper, TradingJournalExecution execution) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.execution = execution;
    }

    public void inJob(UUID jobId, Runnable action) {
        if (currentJob.get() != null) throw new IllegalStateException("Nested Binance sync checkpoint scope.");
        currentJob.set(jobId);
        try {
            action.run();
        } finally {
            currentJob.remove();
        }
    }

    public JsonNode read(String path, Map<String, String> parameters, Supplier<JsonNode> fetch) {
        beforeRequest();
        UUID jobId = currentJob.get();
        if (jobId == null || !isHistory(path)) return fetch.get();
        String key = digest(path + new java.util.TreeMap<>(parameters));
        var cached = jdbc.query("""
            select response_json from trading_sync_http_checkpoint where sync_job_id = ? and request_hash = ?
            """, (rs, row) -> rs.getString(1), jobId, key);
        if (!cached.isEmpty()) return mapper.readTree(cached.getFirst());
        JsonNode response = fetch.get();
        if (response == null || !response.isArray()) return response;
        // Keep only fields required to resume parsing. In particular, Wallet
        // addresses/tags and arbitrary provider payloads must not enter the DB.
        var safe = mapper.createArrayNode();
        for (JsonNode row : response) {
            var item = mapper.createObjectNode();
            for (String field : fields(path)) {
                if (row.has(field)) item.set(field, row.get(field));
            }
            safe.add(item);
        }
        execution.write(() -> jdbc.update("""
            insert into trading_sync_http_checkpoint(sync_job_id, request_hash, response_json)
            values (?, ?, ?) on conflict do nothing
            """, jobId, key, safe.toString()));
        return response;
    }

    public void beforeRequest() {
        execution.check();
    }

    private List<String> fields(String path) {
        return switch (path) {
            case "/fapi/v1/allOrders" -> List.of("symbol", "executedQty");
            case "/fapi/v1/income" -> List.of("tranId", "incomeType", "asset", "symbol", "income", "time");
            case "/fapi/v1/userTrades" -> List.of("id", "orderId", "symbol", "side", "positionSide", "price",
                "qty", "quoteQty", "commission", "commissionAsset", "realizedPnl", "time", "maker");
            default -> List.of("id", "coin", "amount", "status", "network", "txId", "insertTime",
                "completeTime", "applyTime", "transactionFee");
        };
    }

    public void clear(UUID jobId) {
        jdbc.update("delete from trading_sync_http_checkpoint where sync_job_id = ?", jobId);
    }

    @Scheduled(fixedDelay = 3_600_000)
    public void purgeAbandonedCheckpoints() {
        jdbc.update("""
            delete from trading_sync_http_checkpoint h using trading_sync_job j
            where h.sync_job_id = j.id and h.created_at < current_timestamp - interval '7 days'
                and j.status in ('FAILED', 'COMPLETED', 'PARTIALLY_COMPLETED', 'WAITING_QUOTA')
            """);
    }

    private boolean isHistory(String path) {
        return switch (path) {
            case "/fapi/v1/userTrades", "/fapi/v1/allOrders", "/fapi/v1/income",
                "/sapi/v1/capital/deposit/hisrec", "/sapi/v1/capital/withdraw/history" -> true;
            default -> false; // Never cache permissions, credentials, or archive creation/status.
        };
    }

    private String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
