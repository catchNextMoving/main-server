package wcwdfu.weasel.tradingjournal.infra

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.ArrayList
import java.util.HashMap
import java.util.HashSet
import java.util.LinkedHashSet
import java.util.Optional
import java.util.UUID

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.dao.EmptyResultDataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.domain.TradingFill
import wcwdfu.weasel.tradingjournal.infra.EpisodeSnapshotMatcher.EpisodeMatch
import java.math.BigDecimal
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.*
import java.util.function.Function
import java.util.stream.Collectors

@Repository
open class TradingJournalRepository(private val jdbc: JdbcTemplate) {
    fun findStoredCounts(connectionId: Long): StoredCountsRecord = jdbc.queryForObject("""
        select coalesce(fill_count, 0) stored_fills, coalesce(ledger_count + wallet_count, 0) stored_financial_events
        from (select ?::bigint connection_id) requested
        left join trading_storage_summary using(connection_id)
    """.trimIndent(), RowMapper { rs, _ ->
        StoredCountsRecord(rs.getLong("stored_fills"), rs.getLong("stored_financial_events"))
    }, connectionId)!!

    data class StoredCountsRecord(val fills: Long, val financialEvents: Long)

    fun findClosedTradeStatistics(connectionId: Long, from: Instant, to: Instant): List<ClosedTradeStatisticsRecord> {
        val range = JournalAggregateRange.split(from, to)
        val sql = StringBuilder("""
            select direction, sum(trade_count)::bigint trade_count,
                   sum(winning_trade_count)::bigint winning_trade_count,
                   sum(losing_trade_count)::bigint losing_trade_count,
                   sum(breakeven_trade_count)::bigint breakeven_trade_count,
                   sum(incomplete_financial_trade_count)::bigint incomplete_financial_trade_count
            from (
                select direction, trade_count, winning_trade_count, losing_trade_count,
                       breakeven_trade_count, incomplete_financial_trade_count
                from trading_daily_trade_summary
                where connection_id = ? and trading_date >= ? and trading_date < ?
        """.trimIndent())
        val args = mutableListOf<Any>(connectionId, java.sql.Date.valueOf(range.fullFrom), java.sql.Date.valueOf(range.fullTo))
        for (boundary in range.boundaries) {
            sql.append('\n')
            sql.append("""

                union all
                select direction, count(*), count(*) filter (where net_pnl > 0),
                       count(*) filter (where net_pnl < 0), count(*) filter (where net_pnl = 0),
                       count(*) filter (where not financials_complete)
                from trading_position_episode
                where connection_id = ? and status = 'CLOSED' and closed_at >= ? and closed_at < ?
                group by direction
            """.trimIndent())
            args.addAll(listOf(connectionId, Timestamp.from(boundary.from), Timestamp.from(boundary.to)))
        }
        sql.append(") totals group by direction")
        return jdbc.query(sql.toString(), RowMapper { rs, _ ->
            ClosedTradeStatisticsRecord(rs.getString("direction"), rs.getLong("trade_count"), rs.getLong("winning_trade_count"),
                rs.getLong("losing_trade_count"), rs.getLong("breakeven_trade_count"), rs.getLong("incomplete_financial_trade_count"))
        }, *args.toTypedArray())
    }

    data class ClosedTradeStatisticsRecord(
        val direction: String, val tradeCount: Long, val winningTradeCount: Long, val losingTradeCount: Long,
        val breakevenTradeCount: Long, val incompleteFinancialTradeCount: Long
    )

    @Transactional
    fun upsertConnection(
        userAccountId: Long,
        apiKey: ByteArray?,
        apiKeyIv: ByteArray?,
        secret: ByteArray?,
        secretIv: ByteArray?,
        fingerprint: String?,
        accountAlias: String?
    ): Long {
        return jdbc.queryForObject<Long>(
            """insert into trading_exchange_connection (
    user_account_id, exchange, market_type, encrypted_api_key, api_key_iv,
    encrypted_api_secret, api_secret_iv, encryption_key_version, api_key_fingerprint,
    binance_account_alias, status,
    credentials_destroyed_at, created_at, updated_at
) values (?, 'BINANCE', 'USD_M_FUTURES', ?, ?, ?, ?, 'v1', ?, ?, 'ACTIVE', null, current_timestamp, current_timestamp)
on conflict (user_account_id, exchange, market_type) do update set
    encrypted_api_key = excluded.encrypted_api_key,
    api_key_iv = excluded.api_key_iv,
    encrypted_api_secret = excluded.encrypted_api_secret,
    api_secret_iv = excluded.api_secret_iv,
    encryption_key_version = excluded.encryption_key_version,
    api_key_fingerprint = excluded.api_key_fingerprint,
    binance_account_alias = excluded.binance_account_alias,
    status = 'ACTIVE',
    credentials_destroyed_at = null,
    updated_at = current_timestamp
returning id""",
            Long::class.java,
            userAccountId,
            apiKey,
            apiKeyIv,
            secret,
            secretIv,
            fingerprint,
            accountAlias
        )!!
    }

    fun findUnidentifiedActiveConnections(exceptUserAccountId: Long): MutableList<UnidentifiedConnectionRecord> {
        return jdbc.query<UnidentifiedConnectionRecord>(
            """select id, api_key_fingerprint, encrypted_api_key, api_key_iv,
       encrypted_api_secret, api_secret_iv
from trading_exchange_connection
where exchange = 'BINANCE' and market_type = 'USD_M_FUTURES'
  and status = 'ACTIVE' and binance_account_alias is null
  and user_account_id <> ?""", RowMapper { rs: ResultSet?, row: Int ->
                UnidentifiedConnectionRecord(
                    rs!!.getLong("id"), rs.getString("api_key_fingerprint"),
                    rs.getBytes("encrypted_api_key"), rs.getBytes("api_key_iv"),
                    rs.getBytes("encrypted_api_secret"), rs.getBytes("api_secret_iv")
                )
            }, exceptUserAccountId
        )
    }

    fun identifyActiveConnection(connectionId: Long, fingerprint: String?, accountAlias: String?) {
        jdbc.update(
            """update trading_exchange_connection set binance_account_alias = ?, updated_at = current_timestamp
where id = ? and api_key_fingerprint = ? and status = 'ACTIVE'
  and binance_account_alias is null""", accountAlias, connectionId, fingerprint
        )
    }

    fun findConnection(userAccountId: Long): Optional<ConnectionRecord> {
        val results = jdbc.query<ConnectionRecord>(
            """select id, encrypted_api_key, api_key_iv, encrypted_api_secret, api_secret_iv,
       api_key_fingerprint, status, last_synced_at, created_at
from trading_exchange_connection
where user_account_id = ? and exchange = 'BINANCE' and market_type = 'USD_M_FUTURES'""", RowMapper { rs: ResultSet?, row: Int -> connection(rs!!) }, userAccountId
        )
        return results.stream().findFirst()
    }

    fun findConnectionById(connectionId: Long): Optional<ConnectionRecord> {
        val results = jdbc.query<ConnectionRecord>(
            """select id, encrypted_api_key, api_key_iv, encrypted_api_secret, api_secret_iv,
       api_key_fingerprint, status, last_synced_at, created_at
from trading_exchange_connection where id = ?""", RowMapper { rs: ResultSet?, row: Int -> connection(rs!!) }, connectionId
        )
        return results.stream().findFirst()
    }

    fun findUserRole(userAccountId: Long): Optional<String> {
        val roles = jdbc.query<String>(
            "select role from user_account where id = ?",
            RowMapper { rs: ResultSet?, row: Int -> rs!!.getString("role") },
            userAccountId
        )
        return roles.stream().findFirst()
    }

    fun findJournalEntitlement(userAccountId: Long): Optional<JournalEntitlementRecord> {
        return jdbc.query<JournalEntitlementRecord>(
            """select user_account_id, tier, valid_from, valid_until, source,
       updated_by_user_account_id, created_at, updated_at
from trading_journal_entitlement where user_account_id = ?""",
            RowMapper { rs: ResultSet?, row: Int -> this.journalEntitlement(rs!!, row) },
            userAccountId
        ).stream().findFirst()
    }

    fun findJournalEntitlements(userAccountIds: MutableCollection<Long>): MutableList<JournalEntitlementRecord> {
        if (userAccountIds.isEmpty()) return mutableListOf<JournalEntitlementRecord>()
        return NamedParameterJdbcTemplate(jdbc).query<JournalEntitlementRecord>(
            """select user_account_id, tier, valid_from, valid_until, source,
       updated_by_user_account_id, created_at, updated_at
from trading_journal_entitlement where user_account_id in (:userIds)""",
            java.util.Map.of<String?, MutableCollection<Long>?>("userIds", userAccountIds),
            RowMapper { rs: ResultSet?, row: Int -> this.journalEntitlement(rs!!, row) })
    }

    @kotlin.Throws(SQLException::class)
    private fun journalEntitlement(rs: ResultSet, row: Int): JournalEntitlementRecord {
        return JournalEntitlementRecord(
            rs.getLong("user_account_id"), rs.getString("tier"), instant(rs, "valid_from"),
            nullableInstant(rs, "valid_until"), rs.getString("source"),
            rs.getLong("updated_by_user_account_id"), instant(rs, "created_at"),
            instant(rs, "updated_at")
        )
    }

    fun upsertJournalEntitlement(
        userAccountId: Long,
        tier: String?,
        validFrom: Instant,
        validUntil: Instant?,
        source: String?,
        actorUserAccountId: Long
    ): JournalEntitlementRecord {
        jdbc.update(
            """insert into trading_journal_entitlement (
    user_account_id, tier, valid_from, valid_until, source,
    updated_by_user_account_id, created_at, updated_at
) values (?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp)
on conflict (user_account_id) do update set
    tier = excluded.tier,
    valid_from = excluded.valid_from,
    valid_until = excluded.valid_until,
    source = excluded.source,
    updated_by_user_account_id = excluded.updated_by_user_account_id,
    updated_at = current_timestamp""", userAccountId, tier, Timestamp.from(validFrom),
            if (validUntil == null) null else Timestamp.from(validUntil), source, actorUserAccountId
        )
        return findJournalEntitlement(userAccountId).orElseThrow()
    }

    fun disableConnection(userAccountId: Long) {
        jdbc.update(
            """delete from trading_sync_http_checkpoint h using trading_sync_job j, trading_exchange_connection c
where h.sync_job_id = j.id and j.connection_id = c.id and c.user_account_id = ?""", userAccountId
        )
        jdbc.update(
            """update trading_exchange_connection set encrypted_api_key = null, api_key_iv = null,
    encrypted_api_secret = null, api_secret_iv = null, encryption_key_version = null,
    binance_account_alias = null,
    status = 'DISABLED', credentials_destroyed_at = current_timestamp, updated_at = current_timestamp
where user_account_id = ? and exchange = 'BINANCE' and market_type = 'USD_M_FUTURES'""", userAccountId
        )
    }

    @Transactional
    fun createQueuedJob(
        id: UUID?, connectionId: Long, type: String?, from: Instant, to: Instant,
        asOf: Instant, windows: MutableList<DownloadWindow>
    ) {
        createJob(id, connectionId, type, from, to)
        jdbc.update("update trading_sync_job set execution_as_of = ? where id = ?", Timestamp.from(asOf), id)
        createDownloadWindows(id, windows)
    }

    @Transactional
    fun createJob(id: UUID?, connectionId: Long, type: String?, from: Instant, to: Instant) {
        lockConnection(connectionId)
        jdbc.update(
            """insert into trading_sync_job (
    id, connection_id, sync_type, status, requested_from, requested_to, created_at
) values (?, ?, ?, 'QUEUED', ?, ?, current_timestamp)""", id, connectionId, type, Timestamp.from(from), Timestamp.from(to)
        )
    }

    fun createDownloadWindows(jobId: UUID?, windows: MutableList<DownloadWindow>) {
        jdbc.batchUpdate<DownloadWindow>(
            """insert into trading_async_download_window (
    sync_job_id, download_kind, range_start, range_end, status, created_at, updated_at
) values (?, ?, ?, ?, 'REQUESTED', current_timestamp, current_timestamp)
on conflict (sync_job_id, download_kind, range_start, range_end) do nothing""",
            windows,
            windows.size,
            ParameterizedPreparedStatementSetter { ps: PreparedStatement?, window: DownloadWindow ->
                ps!!.setObject(1, jobId)
                ps.setString(2, window.kind)
                ps.setTimestamp(3, Timestamp.from(window.from))
                ps.setTimestamp(4, Timestamp.from(window.to))
            })
    }

    fun findJob(connectionId: Long, jobId: UUID?): Optional<SyncJobRecord> {
        val results = jdbc.query<SyncJobRecord>(
            """select id, sync_type, status, requested_from, requested_to, imported_fill_count,
       imported_ledger_count, imported_deposit_count, imported_withdrawal_count,
       error_code, error_permission_types, created_at, started_at, completed_at
from trading_sync_job where connection_id = ? and id = ?""", RowMapper { rs: ResultSet?, row: Int ->
                SyncJobRecord(
                    rs!!.getObject<UUID?>("id", UUID::class.java),
                    rs.getString("sync_type"),
                    rs.getString("status"),
                    Companion.instant(rs, "requested_from"),
                    Companion.instant(rs, "requested_to"),
                    rs.getInt("imported_fill_count"),
                    rs.getInt("imported_ledger_count"),
                    rs.getInt("imported_deposit_count"),
                    rs.getInt("imported_withdrawal_count"),
                    rs.getString("error_code"),
                    permissionTypes(rs.getString("error_permission_types")),
                    Companion.instant(rs, "created_at"),
                    Companion.nullableInstant(rs, "started_at"),
                    Companion.nullableInstant(rs, "completed_at")
                )
            }, connectionId, jobId
        )
        return results.stream().findFirst()
    }

    fun findActiveJobId(connectionId: Long): Optional<UUID> {
        val ids = jdbc.query<UUID>(
            """select id from trading_sync_job
where connection_id = ? and status in ('QUEUED', 'RUNNING', 'WAITING_RATE_LIMIT')
order by created_at desc limit 1""",
            RowMapper { rs: ResultSet?, row: Int -> rs!!.getObject<UUID?>(1, UUID::class.java) },
            connectionId
        )
        return ids.stream().findFirst()
    }

    fun findLatestFailedFullJobId(connectionId: Long, syncType: String?): Optional<UUID> {
        val ids = jdbc.query<UUID>(
            """select id from trading_sync_job
where connection_id = ? and sync_type = ? and status = 'FAILED'
order by created_at desc limit 1""",
            RowMapper { rs: ResultSet?, row: Int -> rs!!.getObject<UUID?>(1, UUID::class.java) },
            connectionId,
            syncType
        )
        return ids.stream().findFirst()
    }

    fun findWaitingFullJobId(connectionId: Long): Optional<UUID> {
        val ids = jdbc.query<UUID>(
            """select id from trading_sync_job
where connection_id = ? and sync_type in ('INITIAL', 'BACKFILL')
  and status = 'WAITING_QUOTA'
order by created_at desc limit 1""",
            RowMapper { rs: ResultSet?, row: Int -> rs!!.getObject<UUID?>(1, UUID::class.java) },
            connectionId
        )
        return ids.stream().findFirst()
    }

    fun findLastForegroundJobId(connectionId: Long): Optional<UUID> {
        return jdbc.query<UUID>(
            """select id from trading_sync_job where connection_id = ? and history_parent_job_id is null
order by created_at desc, id desc limit 1""",
            RowMapper { rs: ResultSet?, row: Int -> rs!!.getObject<UUID?>(1, UUID::class.java) },
            connectionId
        ).stream().findFirst()
    }

    fun findHistoryBackfill(connectionId: Long): Optional<HistoryBackfillRecord> {
        return jdbc.query<HistoryBackfillRecord>(
            """select j.id, j.status,
    case when j.status = 'WAITING_RATE_LIMIT' then j.rate_limit_retry_at
         when j.status = 'WAITING_QUOTA' then j.archive_retry_at end retry_at,
    (select count(*) from trading_async_download_window w
     where w.sync_job_id = j.id and w.status <> 'IMPORTED') remaining_windows
from trading_sync_job j where j.connection_id = ? and j.history_parent_job_id is not null
    and j.status in ('WAITING_QUOTA', 'QUEUED', 'RUNNING', 'WAITING_RATE_LIMIT', 'FAILED')
order by j.created_at desc, j.id desc limit 1""", RowMapper { rs: ResultSet?, row: Int ->
                HistoryBackfillRecord(
                    rs!!.getObject<UUID?>("id", UUID::class.java),
                    rs.getString("status"),
                    rs.getInt("remaining_windows"),
                    Companion.nullableInstant(rs, "retry_at")
                )
            },
            connectionId
        ).stream().findFirst()
    }

    fun isHistoryBackfill(jobId: UUID?): Boolean {
        return true == jdbc.queryForObject<Boolean>(
            "select history_parent_job_id is not null from trading_sync_job where id = ?", Boolean::class.java, jobId
        )
    }

    fun findArchiveRetryAt(jobId: UUID?): Optional<Instant> {
        return jdbc.query<Instant?>(
            "select archive_retry_at from trading_sync_job where id = ?",
            RowMapper { rs: ResultSet?, row: Int -> Companion.nullableInstant(rs!!, "archive_retry_at") }, jobId
        ).stream()
            .filter { obj: Instant? -> obj != null }.map { requireNotNull(it) }.findFirst()
    }

    @Transactional
    fun claimHistoryJob(jobId: UUID?, connectionId: Long, now: Instant, retryFailed: Boolean): Boolean {
        if ("ACTIVE" != lockConnection(connectionId) || findActiveJobId(connectionId).isPresent()) return false
        val queued = jdbc.update(
            """update trading_sync_job set status = 'QUEUED', completed_at = null,
    error_code = null, error_permission_types = null, rate_limit_retry_at = null,
    execution_as_of = ?, available_at = current_timestamp
where id = ? and connection_id = ? and history_parent_job_id is not null
    and ((status = 'WAITING_QUOTA' and archive_retry_at <= ?) or (status = 'FAILED' and ?))""", Timestamp.from(now), jobId, connectionId, Timestamp.from(now), retryFailed
        ) == 1
        if (queued && retryFailed) resetArchivePollAttempts(jobId)
        return queued
    }

    @kotlin.jvm.JvmRecord
    data class HistoryBackfillRecord(
        val id: UUID?,
        val status: String?,
        val remainingWindows: Int,
        val retryAt: Instant?
    )

    fun findDownloadWindows(jobId: UUID?): MutableList<DownloadWindowRecord> {
        return jdbc.query<DownloadWindowRecord>(
            """select download_kind, range_start, range_end, download_id, status, attempt_count, last_error_code
from trading_async_download_window
where sync_job_id = ? order by range_end desc, download_kind""", RowMapper { rs: ResultSet?, row: Int ->
                DownloadWindowRecord(
                    rs!!.getString("download_kind"),
                    Companion.instant(rs, "range_start"),
                    Companion.instant(rs, "range_end"),
                    rs.getString("download_id"),
                    rs.getString("status"),
                    rs.getInt("attempt_count"),
                    rs.getString("last_error_code")
                )
            }, jobId
        )
    }

    @Transactional
    fun resumeJob(jobId: UUID?, asOf: Instant): Boolean {
        val queued = jdbc.update(
            """update trading_sync_job set status = 'QUEUED', error_code = null,
    error_permission_types = null, completed_at = null, execution_as_of = ?,
    available_at = current_timestamp
where id = ? and status in ('FAILED', 'WAITING_QUOTA')""", Timestamp.from(asOf), jobId
        ) == 1
        if (queued) resetArchivePollAttempts(jobId)
        return queued
    }

    private fun resetArchivePollAttempts(jobId: UUID?) {
        jdbc.update("update trading_async_download_window set poll_attempt_count = 0 where sync_job_id = ?", jobId)
    }

    fun waitForRateLimit(jobId: UUID?, code: String?, retryAt: Instant, asOf: Instant) {
        jdbc.update(
            """update trading_sync_job set status = 'WAITING_RATE_LIMIT', error_code = ?,
    rate_limit_retry_at = ?, rate_limit_as_of = coalesce(?, rate_limit_as_of, requested_to),
    completed_at = null where id = ? and status in ('QUEUED', 'RUNNING')""", code, Timestamp.from(retryAt), Timestamp.from(asOf), jobId
        )
    }

    fun findRateLimitRetryAt(jobId: UUID?): Optional<Instant> {
        return jdbc.query<Instant?>(
            "select rate_limit_retry_at from trading_sync_job where id = ?",
            RowMapper { rs: ResultSet?, row: Int -> Companion.nullableInstant(rs!!, "rate_limit_retry_at") }, jobId
        ).stream()
            .filter { obj: Instant? -> obj != null }.map { requireNotNull(it) }.findFirst()
    }

    fun updateDownload(jobId: UUID?, kind: String?, from: Instant, downloadId: String?, status: String?) {
        jdbc.update(
            """update trading_async_download_window set download_id = coalesce(?, download_id), status = ?,
    attempt_count = attempt_count + 1, updated_at = current_timestamp
where sync_job_id = ? and download_kind = ? and range_start = ?""", downloadId, status, jobId, kind, Timestamp.from(from)
        )
    }

    fun recordArchivePoll(jobId: UUID?, kind: String?, downloadId: String?): Int {
        return jdbc.queryForObject<Int>(
            """update trading_async_download_window set poll_attempt_count = poll_attempt_count + 1,
    updated_at = current_timestamp
where sync_job_id = ? and download_kind = ? and download_id = ? and status = 'POLLING'
returning poll_attempt_count""", Int::class.java, jobId, kind, downloadId
        )!!
    }

    fun addImportedCounts(jobId: UUID?, fills: Int, ledger: Int, deposits: Int, withdrawals: Int) {
        jdbc.update(
            """update trading_sync_job set imported_fill_count = imported_fill_count + ?,
    imported_ledger_count = imported_ledger_count + ?,
    imported_deposit_count = imported_deposit_count + ?,
    imported_withdrawal_count = imported_withdrawal_count + ? where id = ?""", fills, ledger, deposits, withdrawals, jobId
        )
    }

    fun reserveArchiveRequest(connectionId: Long, kind: String?, now: Instant): Boolean {
        val monthStart = now.atZone(ZoneOffset.UTC).withDayOfMonth(1).toLocalDate()
            .atStartOfDay(ZoneOffset.UTC).toInstant()
        val nextMonth = monthStart.atZone(ZoneOffset.UTC).plusMonths(1).toInstant()
        return jdbc.update(
            """insert into trading_archive_request_usage (connection_id, request_kind, requested_at)
select ?, ?, ? where (
    select count(*) from trading_archive_request_usage
    where connection_id = ? and request_kind = ? and requested_at >= ? and requested_at < ?
) < 5""", connectionId, kind, Timestamp.from(now), connectionId, kind,
            Timestamp.from(monthStart), Timestamp.from(nextMonth)
        ) == 1
    }

    fun releaseRejectedArchiveRequest(connectionId: Long, kind: String?, requestedAt: Instant) {
        jdbc.update(
            """delete from trading_archive_request_usage where connection_id = ? and request_kind = ?
    and requested_at = ?""", connectionId, kind, Timestamp.from(requestedAt)
        )
    }

    fun completeJob(
        jobId: UUID?,
        connectionId: Long,
        journalTier: String?,
        historyYears: Int,
        coverageFrom: Instant,
        coverageTo: Instant
    ) {
        jdbc.update(
            """update trading_sync_job set status = 'COMPLETED', error_code = null,
    error_permission_types = null,
    completed_at = current_timestamp where id = ?""", jobId
        )
        jdbc.update(
            """update trading_exchange_connection set last_synced_at = case
        when last_synced_at is null or ? > last_synced_at then ?
        else last_synced_at end,
    last_synced_journal_tier = ?,
    last_synced_history_years = ?,
    journal_coverage_from = case
        when journal_coverage_from is null or ? < journal_coverage_from then ?
        else journal_coverage_from end,
    journal_coverage_to = case
        when journal_coverage_to is null or ? > journal_coverage_to then ?
        else journal_coverage_to end,
    updated_at = current_timestamp where id = ?""", Timestamp.from(coverageTo), Timestamp.from(coverageTo), journalTier, historyYears,
            Timestamp.from(coverageFrom), Timestamp.from(coverageFrom),
            Timestamp.from(coverageTo), Timestamp.from(coverageTo), connectionId
        )
    }

    fun findConnectionCoverage(connectionId: Long): ConnectionCoverageRecord? {
        return jdbc.queryForObject<ConnectionCoverageRecord>(
            """select last_synced_journal_tier, last_synced_history_years,
       journal_coverage_from, journal_coverage_to
from trading_exchange_connection where id = ?""", RowMapper { rs: ResultSet?, row: Int ->
                ConnectionCoverageRecord(
                    rs!!.getString("last_synced_journal_tier"),
                    Companion.nullableInstant(rs, "journal_coverage_from"),
                    Companion.nullableInstant(rs, "journal_coverage_to"),
                    rs.getObject("last_synced_history_years") as Int?
                )
            }, connectionId
        )
    }

    fun failJob(jobId: UUID?, code: String?, enabledPermissions: MutableList<String>) {
        jdbc.update(
            """update trading_sync_job set status = 'FAILED', error_code = ?, error_permission_types = ?,
    completed_at = current_timestamp where id = ?""",
            code,
            if (enabledPermissions.isEmpty()) null else java.lang.String.join(",", enabledPermissions),
            jobId
        )
    }

    private fun permissionTypes(value: kotlin.String?): MutableList<kotlin.String> {
        return if (value == null || value.isJavaBlank()) mutableListOf<kotlin.String>() else java.util.List.of<kotlin.String>(
            *value.split(
                ",".toRegex()
            ).dropLastWhile { it.isEmpty() }.toTypedArray()
        )
    }

    fun resolveMarketSymbolId(symbol: kotlin.String?): Optional<Long> {
        val ids = jdbc.query<Long>(
            """select id from market_symbol
where exchange = 'BINANCE' and market_type = 'USD_M_FUTURES' and symbol = ?""", RowMapper { rs: ResultSet?, row: Int -> rs!!.getLong(1) }, symbol
        )
        return ids.stream().findFirst()
    }

    fun saveFills(connectionId: Long, fills: MutableList<ImportedFill>): Int {
        var imported = 0
        val skippedBySymbol: MutableMap<kotlin.String, Int> = HashMap<kotlin.String, Int>()
        for (fill in fills) {
            val symbolId = resolveMarketSymbolId(fill.symbol)
            if (symbolId.isEmpty()) {
                skippedBySymbol.merge(fill.symbol!!, 1) { a: Int?, b: Int -> Integer.sum(a!!, b) }
                continue
            }
            imported += jdbc.update(
                """insert into trading_fill (
    connection_id, market_symbol_id, exchange_trade_id, exchange_order_id,
    executed_at_epoch_ms, executed_at, side, position_side, price, quantity,
    quote_quantity, commission, commission_asset, realized_pnl, maker, created_at
) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp)
on conflict (connection_id, market_symbol_id, exchange_trade_id) do nothing""", connectionId, symbolId.get(), fill.tradeId, fill.orderId, fill.executedAtEpochMs,
                Timestamp.from(Instant.ofEpochMilli(fill.executedAtEpochMs)), fill.side, fill.positionSide,
                fill.price, fill.quantity, fill.quoteQuantity, fill.commission, fill.commissionAsset,
                fill.realizedPnl, fill.maker
            )
        }
        skippedBySymbol.forEach { (symbol: kotlin.String?, count: Int?) ->
            log.warn(
                "Trading journal fills skipped for unregistered market symbol: connectionId={}, symbol={}, skippedRows={}",
                connectionId, logSafeSymbol(symbol), count
            )
        }
        return imported
    }

    fun findTradedSymbols(connectionId: Long): MutableList<kotlin.String> {
        return jdbc.query<kotlin.String>(
            """select distinct s.symbol from trading_fill f
join market_symbol s on s.id = f.market_symbol_id
where f.connection_id = ?""", RowMapper { rs: ResultSet?, row: Int -> rs!!.getString(1) }, connectionId
        )
    }

    fun saveLedgerEvents(connectionId: Long, events: MutableList<ImportedLedgerEvent>): Int {
        var imported = 0
        for (event in events) {
            val type = when (event.incomeType) {
                "FUNDING_FEE" -> "FUNDING_FEE"
                "TRANSFER" -> "FUTURES_WALLET_TRANSFER"
                else -> "OTHER"
            }
            imported += jdbc.update(
                """insert into trading_ledger_event (
    connection_id, exchange_transaction_id, event_type, income_type, asset, symbol,
    amount, occurred_at_epoch_ms, occurred_at, created_at
) values (?, ?, ?, ?, ?, nullif(?, ''), ?, ?, ?, current_timestamp)
on conflict (connection_id, exchange_transaction_id, income_type, asset) do nothing""", connectionId, event.transactionId, type, event.incomeType, event.asset, event.symbol,
                event.amount, event.occurredAtEpochMs, Timestamp.from(Instant.ofEpochMilli(event.occurredAtEpochMs))
            )
        }
        return imported
    }

    fun saveWalletTransactions(connectionId: Long, events: MutableList<ImportedWalletTransaction>): Int {
        var imported = 0
        for (event in events) {
            val inserted = jdbc.update(
                """insert into trading_wallet_transaction (
    connection_id, direction, exchange_record_id, asset, amount, withdrawal_fee,
    network, status_original, status_normalized, tx_id, occurred_at, completed_at,
    created_at, updated_at
) values (?, ?, ?, ?, ?, ?, nullif(?, ''), ?, ?, nullif(?, ''), ?, ?,
    current_timestamp, current_timestamp)
on conflict (connection_id, direction, exchange_record_id) do nothing""", connectionId, event.direction, event.recordId, event.asset, event.amount,
                event.withdrawalFee, event.network, event.statusOriginal, event.statusNormalized,
                event.txId, Timestamp.from(event.occurredAt),
                if (event.completedAt == null) null else Timestamp.from(event.completedAt)
            )
            imported += inserted
            if (inserted == 0) {
                jdbc.update(
                    """update trading_wallet_transaction set asset = ?, amount = ?, withdrawal_fee = ?,
    network = nullif(?, ''), status_original = ?, status_normalized = ?,
    tx_id = nullif(?, ''), occurred_at = ?, completed_at = ?, updated_at = current_timestamp
where connection_id = ? and direction = ? and exchange_record_id = ?""", event.asset, event.amount, event.withdrawalFee, event.network,
                    event.statusOriginal, event.statusNormalized, event.txId,
                    Timestamp.from(event.occurredAt),
                    if (event.completedAt == null) null else Timestamp.from(event.completedAt),
                    connectionId, event.direction, event.recordId
                )
            }
        }
        return imported
    }

    fun countWalletTransactions(
        connectionId: Long,
        from: Instant?,
        to: Instant,
        direction: kotlin.String?
    ): Long {
        val sql = StringBuilder(
            "select count(*) from trading_wallet_transaction where connection_id = ?"
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId))
        appendWalletFilters(sql, args, from, to, direction)
        val count = jdbc.queryForObject<Long>(sql.toString(), Long::class.java, *args.toTypedArray())
        return if (count == null) 0L else count
    }

    fun findWalletTransactionPage(
        connectionId: Long,
        from: Instant?,
        to: Instant,
        direction: kotlin.String?,
        limit: Int,
        offset: Long
    ): MutableList<WalletTransactionRecord> {
        val sql = StringBuilder(
            "select * from trading_wallet_transaction where connection_id = ?"
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId))
        appendWalletFilters(sql, args, from, to, direction)
        sql.append(" order by occurred_at desc, id desc limit ? offset ?")
        args.add(limit)
        args.add(offset)
        return jdbc.query<WalletTransactionRecord>(sql.toString(), RowMapper { rs: ResultSet?, row: Int ->
            WalletTransactionRecord(
                rs!!.getLong("id"),
                rs.getString("direction"),
                rs.getString("exchange_record_id"),
                rs.getString("asset"),
                rs.getBigDecimal("amount"),
                rs.getBigDecimal("withdrawal_fee"),
                rs.getString("network"),
                rs.getString("status_original"),
                rs.getString("status_normalized"),
                rs.getString("tx_id"),
                Companion.instant(rs, "occurred_at"),
                Companion.nullableInstant(rs, "completed_at")
            )
        }, *args.toTypedArray())
    }

    private fun appendWalletFilters(
        sql: StringBuilder,
        args: MutableList<Any?>,
        from: Instant?,
        to: Instant,
        direction: kotlin.String?
    ) {
        if (from != null) {
            sql.append(" and occurred_at >= ? and occurred_at < ?")
            args.add(Timestamp.from(from))
            args.add(Timestamp.from(to))
        }
        if (direction != null) {
            sql.append(" and direction = ?")
            args.add(direction)
        }
    }

    fun findAllFills(connectionId: Long): MutableList<TradingFill> {
        return jdbc.query<TradingFill>(
            """select f.*, s.symbol from trading_fill f join market_symbol s on s.id = f.market_symbol_id
where f.connection_id = ? order by f.executed_at, f.exchange_trade_id""", RowMapper { rs: ResultSet?, row: Int ->
                TradingFill(
                    rs!!.getLong("id"),
                    rs.getLong("market_symbol_id"),
                    rs.getString("symbol"),
                    rs.getLong("exchange_trade_id"),
                    rs.getLong("exchange_order_id"),
                    rs.getLong("executed_at_epoch_ms"),
                    Companion.instant(rs, "executed_at"),
                    rs.getString("side"),
                    rs.getString("position_side"),
                    rs.getBigDecimal("price"),
                    rs.getBigDecimal("quantity"),
                    rs.getBigDecimal("quote_quantity"),
                    rs.getBigDecimal("commission"),
                    rs.getString("commission_asset"),
                    rs.getBigDecimal("realized_pnl"),
                    rs.getBoolean("maker")
                )
            }, connectionId
        )
    }

    fun findEpisodeSnapshots(connectionId: Long): MutableList<EpisodeSnapshot> {
        val bases: MutableList<EpisodeSnapshotBase> = jdbc.query<EpisodeSnapshotBase>(
            """select id, market_symbol_id, opening_fill_id, position_key, direction,
       memo, important, hidden
from trading_position_episode
where connection_id = ?
order by opened_at, id""", RowMapper { rs: ResultSet?, row: Int ->
                EpisodeSnapshotBase(
                    rs!!.getLong("id"), rs.getLong("market_symbol_id"), rs.getLong("opening_fill_id"),
                    rs.getString("position_key"), rs.getString("direction"), rs.getString("memo"),
                    rs.getBoolean("important"), rs.getBoolean("hidden")
                )
            }, connectionId
        )
        val fillIds: MutableMap<Long, MutableSet<Long>> = HashMap<Long, MutableSet<Long>>()
        jdbc.query(
            """select pe.episode_id, pe.fill_id
from trading_position_event pe
join trading_position_episode e on e.id = pe.episode_id
where e.connection_id = ?
order by pe.episode_id, pe.event_sequence""", RowCallbackHandler { rs: ResultSet ->
                fillIds.computeIfAbsent(rs.getLong("episode_id")) { ignored: Long -> LinkedHashSet<Long>() }
                    .add(rs.getLong("fill_id"))
            }, connectionId
        )
        return bases.stream().map<EpisodeSnapshot> { base: EpisodeSnapshotBase ->
            EpisodeSnapshot(
                base.id, base.marketSymbolId, base.openingFillId, base.positionKey, base.direction,
                base.memo, base.important, base.hidden,
                java.util.Set.copyOf<Long>(fillIds.getOrDefault(base.id, mutableSetOf<Long>()))
            )
        }.toList()
    }

    fun pruneFillsTo(connectionId: Long, retainedFillIds: MutableList<Long>) {
        jdbc.execute(
            """create temporary table trading_retained_fill_id (
    id bigint primary key
) on commit drop"""
        )
        if (!retainedFillIds.isEmpty()) {
            jdbc.batchUpdate<Long>(
                "insert into trading_retained_fill_id (id) values (?)",
                retainedFillIds,
                retainedFillIds.size,
                ParameterizedPreparedStatementSetter { statement: PreparedStatement?, id: Long ->
                    statement!!.setLong(
                        1,
                        id
                    )
                }
            )
        }
        jdbc.update(
            """delete from trading_position_episode e
where e.connection_id = ? and exists (
    select 1 from trading_position_event pe
    where pe.episode_id = e.id
      and not exists (select 1 from trading_retained_fill_id r where r.id = pe.fill_id)
)""", connectionId
        )
        jdbc.update(
            """delete from trading_fill f where f.connection_id = ?
  and not exists (select 1 from trading_retained_fill_id r where r.id = f.id)""", connectionId
        )
    }

    @Transactional
    fun pruneFinancialEvents(
        connectionId: Long,
        cutoff: Instant,
        maximumEvents: Int,
        retainedLedgerEventIds: MutableList<Long>
    ) {
        jdbc.execute(
            """create temporary table trading_retained_ledger_event_id (
    id bigint primary key
) on commit drop"""
        )
        if (!retainedLedgerEventIds.isEmpty()) {
            jdbc.batchUpdate<Long>(
                "insert into trading_retained_ledger_event_id (id) values (?)",
                retainedLedgerEventIds,
                retainedLedgerEventIds.size,
                ParameterizedPreparedStatementSetter { statement: PreparedStatement?, id: Long ->
                    statement!!.setLong(
                        1,
                        id
                    )
                }
            )
        }
        jdbc.update(
            """delete from trading_ledger_event le
where le.connection_id = ? and le.occurred_at < ?
  and not exists (
      select 1 from trading_retained_ledger_event_id retained where retained.id = le.id
  )""", connectionId, Timestamp.from(cutoff)
        )
        jdbc.update(
            "delete from trading_wallet_transaction where connection_id = ? and occurred_at < ?",
            connectionId, Timestamp.from(cutoff)
        )
        val boundary: MutableList<FinancialBoundary> = jdbc.query<FinancialBoundary>(
            """select occurred_at, source_order, source_id from (
    select occurred_at, 0 source_order, id source_id
    from trading_ledger_event le where connection_id = ?
      and not exists (
          select 1 from trading_retained_ledger_event_id retained where retained.id = le.id
      )
    union all
    select occurred_at, 1 source_order, id source_id
    from trading_wallet_transaction where connection_id = ?
) financial_event
order by occurred_at desc, source_order desc, source_id desc
offset ? limit 1""", RowMapper { rs: ResultSet?, row: Int ->
                FinancialBoundary(
                    Companion.instant(rs!!, "occurred_at"), rs.getInt("source_order"), rs.getLong("source_id")
                )
            }, connectionId, connectionId, maximumEvents
        )
        if (boundary.isEmpty()) return
        val firstDropped: FinancialBoundary = boundary.first()
        jdbc.update(
            """delete from trading_ledger_event le where connection_id = ?
  and (occurred_at, 0, id) <= (?, ?, ?)
  and not exists (
      select 1 from trading_retained_ledger_event_id retained where retained.id = le.id
  )""", connectionId, Timestamp.from(firstDropped.occurredAt),
            firstDropped.sourceOrder, firstDropped.sourceId
        )
        jdbc.update(
            """delete from trading_wallet_transaction where connection_id = ?
  and (occurred_at, 1, id) <= (?, ?, ?)""", connectionId, Timestamp.from(firstDropped.occurredAt),
            firstDropped.sourceOrder, firstDropped.sourceId
        )
    }

    @Transactional
    fun pruneFinancialEvents(connectionId: Long, cutoff: Instant, maximumEvents: Int) {
        pruneFinancialEvents(connectionId, cutoff, maximumEvents, mutableListOf<Long>())
    }

    @Transactional
    open fun replaceEpisodes(
        connectionId: Long,
        episodes: MutableList<EpisodeDraft>,
        funding: MutableMap<Int, BigDecimal>
    ) {
        val existing = findEpisodeSnapshots(connectionId)
        val assigned = EpisodeSnapshotMatcher.assign(episodes, existing).assignments
        val reusedEpisodeIds: MutableSet<Long> = HashSet<Long>()
        val preferences: MutableMap<Int, EpisodePreference> = HashMap<Int, EpisodePreference>()
        for (index in episodes.indices) {
            val episode = episodes.get(index)
            val openingFillId: Long = episode.events!!.first().fillId
            val matches = assigned!!.get(index)
            val exact = matches.stream().map<EpisodeSnapshot>(EpisodeMatch::snapshot)
                .filter { snapshot: EpisodeSnapshot -> snapshot.openingFillId == openingFillId }
                .findFirst()
                .orElse(null)
            if (exact != null) reusedEpisodeIds.add(exact.id)
            val primary = if (exact == null) matches.stream()
                .max(
                    Comparator
                        .comparingInt<EpisodeMatch?>(EpisodeMatch::overlap)
                        .thenComparing<Long>(
                            Function { match: EpisodeMatch -> match.snapshot!!.id },
                            Comparator.reverseOrder<Long?>()
                        )
                )
                .map<EpisodeSnapshot>(EpisodeMatch::snapshot)
                .orElse(null) else exact
            var memo = if (primary == null) null else primary.memo
            if ((memo == null || memo.isJavaBlank()) && !matches.isEmpty()) {
                memo = matches.stream().map<EpisodeSnapshot>(EpisodeMatch::snapshot)
                    .map<kotlin.String>(EpisodeSnapshot::memo)
                    .filter { value: kotlin.String? -> value != null && !value.isJavaBlank() }.findFirst().orElse(null)
            }
            preferences.put(
                index, EpisodePreference(
                    memo,
                    matches.stream().map<EpisodeSnapshot>(EpisodeMatch::snapshot).anyMatch(EpisodeSnapshot::important),
                    matches.stream().map<EpisodeSnapshot>(EpisodeMatch::snapshot).anyMatch(EpisodeSnapshot::hidden)
                )
            )
        }
        existing.stream().filter { snapshot: EpisodeSnapshot -> !reusedEpisodeIds.contains(snapshot.id) }
            .forEach { snapshot: EpisodeSnapshot ->
                jdbc.update(
                    "delete from trading_position_episode where id = ? and connection_id = ?",
                    snapshot.id, connectionId
                )
            }
        for (index in episodes.indices) {
            val episode = episodes.get(index)
            val preference: EpisodePreference = preferences.get(index)!!
            val fundingFee = funding.getOrDefault(index, BigDecimal.ZERO)
            val commissions = commissionBreakdown(episode)
            val pnlAsset = settlementAsset(episode.symbol!!)
            val settlementCommission = commissions.getOrDefault(pnlAsset, BigDecimal.ZERO)
            val complete = commissions.keys.stream().allMatch { anObject: kotlin.String? -> pnlAsset.equals(anObject) }
            val net = episode.realizedPnl!!.subtract(settlementCommission).add(fundingFee)
            val outcome = if (episode.closedAt == null)
                null
            else
                if (net.signum() > 0) "PROFIT" else if (net.signum() < 0) "LOSS" else "BREAKEVEN"
            val openingFillId: Long = episode.events!!.first().fillId
            val episodeId = jdbc.queryForObject<Long>(
                """insert into trading_position_episode (
    connection_id, market_symbol_id, opening_fill_id, position_key, direction, status,
    opened_at, closed_at,
    entry_quantity, exit_quantity, realized_pnl, commission, funding_fee, net_pnl,
    funding_allocation_status, pnl_asset, commission_by_asset, financials_complete,
    outcome, memo, important, hidden, reconstruction_version, created_at, updated_at
) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, 1,
    current_timestamp, current_timestamp)
on conflict (connection_id, opening_fill_id, position_key, direction) do update set
    market_symbol_id = excluded.market_symbol_id, status = excluded.status,
    opened_at = excluded.opened_at, closed_at = excluded.closed_at,
    entry_quantity = excluded.entry_quantity, exit_quantity = excluded.exit_quantity,
    realized_pnl = excluded.realized_pnl, commission = excluded.commission,
    funding_fee = excluded.funding_fee, net_pnl = excluded.net_pnl,
    funding_allocation_status = excluded.funding_allocation_status,
    pnl_asset = excluded.pnl_asset, commission_by_asset = excluded.commission_by_asset,
    financials_complete = excluded.financials_complete, outcome = excluded.outcome,
    memo = excluded.memo, important = excluded.important, hidden = excluded.hidden,
    reconstruction_version = excluded.reconstruction_version, updated_at = current_timestamp
returning id""",
                Long::class.java,
                connectionId,
                episode.marketSymbolId,
                openingFillId,
                episode.positionKey,
                episode.direction,
                if (episode.closedAt == null) "OPEN" else "CLOSED",
                Timestamp.from(episode.openedAt),
                if (episode.closedAt == null) null else Timestamp.from(episode.closedAt),
                episode.entryQuantity,
                episode.exitQuantity,
                episode.realizedPnl,
                settlementCommission,
                fundingFee,
                net,
                if (fundingFee.signum() == 0) "NONE" else "ALLOCATED",
                pnlAsset,
                commissionJson(commissions),
                complete,
                outcome,
                preference.memo,
                preference.important,
                preference.hidden
            )
            jdbc.update("delete from trading_position_event where episode_id = ?", episodeId)
            var sequence = 1
            for (event in episode.events) {
                jdbc.update(
                    """insert into trading_position_event (
    episode_id, fill_id, event_sequence, event_type, allocated_quantity,
    allocated_realized_pnl, allocated_commission, position_quantity_after
) values (?, ?, ?, ?, ?, ?, ?, ?)""", episodeId, event.fillId, sequence++, event.type, event.allocatedQuantity,
                    event.allocatedRealizedPnl, event.allocatedCommission, event.positionQuantityAfter
                )
            }
        }
    }

    @Transactional
    fun rebuildSymbolSummary(connectionId: Long) {
        jdbc.update("delete from trading_symbol_summary where connection_id = ?", connectionId)
        jdbc.update(
            """insert into trading_symbol_summary (
    connection_id, market_symbol_id, pnl_asset, closed_episode_count,
    gross_profit, gross_loss, net_pnl, incomplete_financial_episode_count, updated_at
)
select e.connection_id, e.market_symbol_id, e.pnl_asset, count(*),
       sum(case when e.net_pnl > 0 then e.net_pnl else 0 end),
       sum(case when e.net_pnl < 0 then -e.net_pnl else 0 end),
       sum(e.net_pnl),
       count(*) filter (where not e.financials_complete), current_timestamp
from trading_position_episode e
where e.connection_id = ? and e.status = 'CLOSED'
  and e.closed_at is not null and e.pnl_asset is not null
group by e.connection_id, e.market_symbol_id, e.pnl_asset""", connectionId
        )
    }

    fun findSymbolSummaries(connectionId: Long): MutableList<SymbolSummaryRecord> {
        return jdbc.query<SymbolSummaryRecord>(
            """select s.symbol, ss.pnl_asset, ss.closed_episode_count, ss.gross_profit,
       ss.gross_loss, ss.net_pnl, ss.incomplete_financial_episode_count
from trading_symbol_summary ss
join market_symbol s on s.id = ss.market_symbol_id
where ss.connection_id = ?
order by s.symbol, ss.pnl_asset""", RowMapper { rs: ResultSet?, row: Int ->
                SymbolSummaryRecord(
                    rs!!.getString("symbol"), rs.getString("pnl_asset"),
                    rs.getLong("closed_episode_count"), rs.getBigDecimal("gross_profit"),
                    rs.getBigDecimal("gross_loss"), rs.getBigDecimal("net_pnl"),
                    rs.getLong("incomplete_financial_episode_count")
                )
            }, connectionId
        )
    }

    fun findFundingEvents(connectionId: Long): MutableList<LedgerRecord> {
        return jdbc.query<LedgerRecord>(
            """select id, symbol, amount, occurred_at from trading_ledger_event
where connection_id = ? and event_type = 'FUNDING_FEE' order by occurred_at, id""", RowMapper { rs: ResultSet?, row: Int ->
                LedgerRecord(
                    rs!!.getLong("id"), rs.getString("symbol"), rs.getBigDecimal("amount"),
                    Companion.instant(rs, "occurred_at")
                )
            }, connectionId
        )
    }

    fun updateMemo(connectionId: Long, episodeId: Long, memo: kotlin.String?) {
        val changed = jdbc.update(
            """update trading_position_episode set memo = ?, updated_at = current_timestamp
where id = ? and connection_id = ?""", memo, episodeId, connectionId
        )
        if (changed == 0) throw EmptyResultDataAccessException(1)
    }

    fun lockConnection(connectionId: Long): kotlin.String? {
        return jdbc.queryForObject<kotlin.String>(
            "select status from trading_exchange_connection where id = ? for update",
            kotlin.String::class.java, connectionId
        )
    }

    fun findConnectionOwnerId(connectionId: Long): Long {
        val userAccountId = jdbc.queryForObject<Long>(
            "select user_account_id from trading_exchange_connection where id = ?",
            Long::class.java,
            connectionId
        )
        if (userAccountId == null) throw EmptyResultDataAccessException(1)
        return userAccountId
    }

    fun lockUserAccount(userAccountId: Long) {
        jdbc.queryForObject<Long>(
            "select id from user_account where id = ? for update",
            Long::class.java,
            userAccountId
        )
    }

    fun findCoverageDownloadWindows(jobId: UUID?): MutableList<DownloadWindowRecord> {
        return jdbc.query<DownloadWindowRecord>(
            """with recursive lineage as (
    select id, history_parent_job_id, 0 depth from trading_sync_job where id = ?
    union all
    select parent.id, parent.history_parent_job_id, child.depth + 1
    from trading_sync_job parent join lineage child on parent.id = child.history_parent_job_id
), latest as (
    select distinct on (w.download_kind, w.range_start, w.range_end) w.*, l.depth
    from trading_async_download_window w join lineage l on l.id = w.sync_job_id
    order by w.download_kind, w.range_start, w.range_end, l.depth
)
select * from latest order by range_end desc, download_kind""", RowMapper { rs: ResultSet?, row: Int ->
                DownloadWindowRecord(
                    rs!!.getString("download_kind"),
                    Companion.instant(rs, "range_start"),
                    Companion.instant(rs, "range_end"),
                    rs.getString("download_id"),
                    rs.getString("status"),
                    rs.getInt("attempt_count"),
                    rs.getString("last_error_code")
                )
            }, jobId
        )
    }

    fun countImportantEpisodes(connectionId: Long): Long {
        val count = jdbc.queryForObject<Long>(
            "select count(*) from trading_position_episode where connection_id = ? and important",
            Long::class.java,
            connectionId
        )
        return if (count == null) 0L else count
    }

    fun countImportantEpisodesForUser(userAccountId: Long): Long {
        val count = jdbc.queryForObject<Long>(
            """select count(*)
from trading_position_episode e
join trading_exchange_connection c on c.id = e.connection_id
where c.user_account_id = ? and e.important""", Long::class.java, userAccountId
        )
        return if (count == null) 0L else count
    }

    fun updateEpisodeState(
        connectionId: Long,
        episodeId: Long,
        important: Boolean?,
        hidden: Boolean?
    ) {
        val changed = jdbc.update(
            """update trading_position_episode
set important = coalesce(?, important), hidden = coalesce(?, hidden),
    updated_at = current_timestamp
where id = ? and connection_id = ?""", important, hidden, episodeId, connectionId
        )
        if (changed == 0) throw EmptyResultDataAccessException(1)
    }

    fun maxEpisodeId(connectionId: Long): Long {
        val value = jdbc.queryForObject<Long>(
            "select coalesce(max(id), 0) from trading_position_episode where connection_id = ?",
            Long::class.java,
            connectionId
        )
        return if (value == null) 0L else value
    }

    fun findEpisodes(
        connectionId: Long,
        snapshotMaxId: Long,
        from: Instant?,
        to: Instant?,
        cursorOpenedAt: Instant?,
        cursorId: Long?,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        important: Boolean?,
        visibility: kotlin.String?,
        limit: Int
    ): MutableList<EpisodeRecord> {
        val sql: StringBuilder = StringBuilder(EPISODE_SELECT)
        sql.append(" where e.connection_id = ? and e.id <= ?")
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId, snapshotMaxId))
        if (from != null) {
            sql.append(" and e.opened_at >= ?")
            args.add(Timestamp.from(from))
        }
        if (to != null) {
            sql.append(" and e.opened_at < ?")
            args.add(Timestamp.from(to))
        }
        if (cursorOpenedAt != null) {
            sql.append(" and (e.opened_at < ? or (e.opened_at = ? and e.id < ?))")
            args.add(Timestamp.from(cursorOpenedAt))
            args.add(Timestamp.from(cursorOpenedAt))
            args.add(cursorId)
        }
        if (symbol != null) {
            sql.append(" and s.symbol = ?")
            args.add(symbol)
        }
        if (positionSide != null) {
            sql.append(" and e.position_key = ?")
            args.add(positionSide)
        }
        if (outcome != null) {
            sql.append(" and e.outcome = ?")
            args.add(outcome)
        }
        appendEpisodeStateFilters(sql, args, important, visibility)
        sql.append(" order by e.opened_at desc, e.id desc limit ?")
        args.add(limit)
        return jdbc.query<EpisodeRecord>(
            sql.toString(),
            RowMapper { rs: ResultSet?, row: Int -> episode(rs!!) },
            *args.toTypedArray()
        )
    }

    fun findEpisodes(
        connectionId: Long,
        snapshotMaxId: Long,
        from: Instant?,
        to: Instant?,
        cursorOpenedAt: Instant?,
        cursorId: Long?,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        limit: Int
    ): MutableList<EpisodeRecord> {
        return findEpisodes(
            connectionId, snapshotMaxId, from, to, cursorOpenedAt, cursorId,
            symbol, positionSide, outcome, null, "VISIBLE", limit
        )
    }

    @kotlin.jvm.JvmOverloads
    fun countEpisodes(
        connectionId: Long,
        from: Instant?,
        to: Instant?,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        important: Boolean? = null,
        visibility: kotlin.String? = "VISIBLE"
    ): Long {
        val sql: StringBuilder = StringBuilder(
            """select count(*) from trading_position_episode e
join market_symbol s on s.id = e.market_symbol_id
where e.connection_id = ?"""
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId))
        appendEpisodeRange(sql, args, from, to)
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, visibility)
        val value = jdbc.queryForObject<Long>(sql.toString(), Long::class.java, *args.toTypedArray())
        return if (value == null) 0L else value
    }

    fun findEpisodePage(
        connectionId: Long,
        from: Instant?,
        to: Instant?,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        important: Boolean?,
        visibility: kotlin.String?,
        limit: Int,
        offset: Long
    ): MutableList<EpisodeRecord> {
        val sql: StringBuilder = StringBuilder(EPISODE_SELECT)
        sql.append(" where e.connection_id = ?")
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId))
        appendEpisodeRange(sql, args, from, to)
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, visibility)
        sql.append(" order by e.opened_at desc, e.id desc limit ? offset ?")
        args.add(limit)
        args.add(offset)
        return jdbc.query<EpisodeRecord>(
            sql.toString(),
            RowMapper { rs: ResultSet?, row: Int -> episode(rs!!) },
            *args.toTypedArray()
        )
    }

    fun findEpisodePage(
        connectionId: Long,
        from: Instant?,
        to: Instant?,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        limit: Int,
        offset: Long
    ): MutableList<EpisodeRecord> {
        return findEpisodePage(
            connectionId, from, to, symbol, positionSide, outcome, null, "VISIBLE", limit, offset
        )
    }

    fun maxLedgerEventId(connectionId: Long): Long {
        val value = jdbc.queryForObject<Long>(
            "select coalesce(max(id), 0) from trading_ledger_event where connection_id = ?",
            Long::class.java,
            connectionId
        )
        return if (value == null) 0L else value
    }

    fun findLedgerEvents(
        connectionId: Long,
        snapshotMaxId: Long,
        from: Instant?,
        to: Instant?,
        cursorOccurredAt: Instant?,
        cursorId: Long?,
        eventType: kotlin.String?,
        limit: Int
    ): MutableList<LedgerEventRecord> {
        val sql: StringBuilder = StringBuilder(
            """select * from trading_ledger_event where connection_id = ? and id <= ?"""
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId, snapshotMaxId))
        if (from != null) {
            sql.append(" and occurred_at >= ?")
            args.add(Timestamp.from(from))
        }
        if (to != null) {
            sql.append(" and occurred_at < ?")
            args.add(Timestamp.from(to))
        }
        if (cursorOccurredAt != null) {
            sql.append(" and (occurred_at < ? or (occurred_at = ? and id < ?))")
            args.add(Timestamp.from(cursorOccurredAt))
            args.add(Timestamp.from(cursorOccurredAt))
            args.add(cursorId)
        }
        if (eventType != null) {
            sql.append(" and event_type = ?")
            args.add(eventType)
        }
        sql.append(" order by occurred_at desc, id desc limit ?")
        args.add(limit)
        return jdbc.query<LedgerEventRecord>(
            sql.toString(),
            RowMapper { rs: ResultSet?, row: Int -> ledgerEvent(rs!!) },
            *args.toTypedArray()
        )
    }

    fun countLedgerEvents(connectionId: Long, from: Instant?, to: Instant?, eventType: kotlin.String?): Long {
        val sql = StringBuilder(
            "select count(*) from trading_ledger_event where connection_id = ?"
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId))
        appendLedgerRange(sql, args, from, to)
        appendLedgerFilter(sql, args, eventType)
        val value = jdbc.queryForObject<Long>(sql.toString(), Long::class.java, *args.toTypedArray())
        return if (value == null) 0L else value
    }

    fun findLedgerEventPage(
        connectionId: Long,
        from: Instant?,
        to: Instant?,
        eventType: kotlin.String?,
        limit: Int,
        offset: Long
    ): MutableList<LedgerEventRecord> {
        val sql = StringBuilder(
            "select * from trading_ledger_event where connection_id = ?"
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of<Long>(connectionId))
        appendLedgerRange(sql, args, from, to)
        appendLedgerFilter(sql, args, eventType)
        sql.append(" order by occurred_at desc, id desc limit ? offset ?")
        args.add(limit)
        args.add(offset)
        return jdbc.query<LedgerEventRecord>(
            sql.toString(),
            RowMapper { rs: ResultSet?, row: Int -> ledgerEvent(rs!!) },
            *args.toTypedArray()
        )
    }

    fun findEpisode(connectionId: Long, episodeId: Long): Optional<EpisodeRecord> {
        val results = jdbc.query<EpisodeRecord>(
            EPISODE_SELECT + " where e.connection_id = ? and e.id = ?",
            RowMapper { rs: ResultSet?, row: Int -> episode(rs!!) }, connectionId, episodeId
        )
        return results.stream().findFirst()
    }

    fun countHiddenEpisodesByDate(
        connectionId: Long,
        from: Instant?,
        to: Instant?,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        important: Boolean?,
        groupTimeZone: kotlin.String
    ): MutableList<HiddenEpisodeCountRecord> {
        val sql: StringBuilder = StringBuilder(
            """select date(e.opened_at at time zone ?) trading_date, count(*) hidden_count
from trading_position_episode e
join market_symbol s on s.id = e.market_symbol_id
where e.connection_id = ? and e.hidden"""
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of(groupTimeZone, connectionId))
        appendEpisodeRange(sql, args, from, to)
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, "ALL")
        sql.append(" group by trading_date order by trading_date desc")
        return jdbc.query<HiddenEpisodeCountRecord>(sql.toString(), RowMapper { rs: ResultSet?, row: Int ->
            HiddenEpisodeCountRecord(
                rs!!.getObject<LocalDate?>("trading_date", LocalDate::class.java), rs.getLong("hidden_count")
            )
        }, *args.toTypedArray())
    }

    fun episodeCalendar(
        connectionId: Long,
        from: Instant?,
        to: Instant,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        important: Boolean?,
        visibility: kotlin.String?,
        groupTimeZone: kotlin.String
    ): MutableList<EpisodeCalendarRecord> {
        val sql: StringBuilder = StringBuilder(
            """select date(e.opened_at at time zone ?) trading_date, e.pnl_asset,
       count(*) episode_count, coalesce(sum(e.net_pnl), 0) net_pnl
from trading_position_episode e
join market_symbol s on s.id = e.market_symbol_id
where e.connection_id = ?"""
        )
        val args: MutableList<Any?> = ArrayList<Any?>(java.util.List.of(groupTimeZone, connectionId))
        appendEpisodeRange(sql, args, from, to)
        appendEpisodeFilters(sql, args, symbol, positionSide, outcome, important, visibility)
        sql.append(" group by trading_date, e.pnl_asset order by trading_date, e.pnl_asset")
        return jdbc.query<EpisodeCalendarRecord>(sql.toString(), RowMapper { rs: ResultSet?, row: Int ->
            EpisodeCalendarRecord(
                rs!!.getObject<LocalDate?>("trading_date", LocalDate::class.java), rs.getString("pnl_asset"),
                rs.getLong("episode_count"), rs.getBigDecimal("net_pnl")
            )
        }, *args.toTypedArray())
    }

    fun findEpisodeEvents(connectionId: Long, episodeId: Long): MutableList<EventRecord> {
        return jdbc.query<EventRecord>(
            """select pe.event_sequence, pe.event_type, pe.allocated_quantity, pe.position_quantity_after,
       pe.allocated_realized_pnl, pe.allocated_commission,
       f.id fill_id, f.exchange_trade_id, f.exchange_order_id, f.executed_at_epoch_ms,
       f.executed_at, f.side, f.position_side, f.price, f.quantity, f.quote_quantity,
       f.commission, f.commission_asset, f.realized_pnl, f.maker
from trading_position_event pe
join trading_position_episode e on e.id = pe.episode_id
join trading_fill f on f.id = pe.fill_id
where e.connection_id = ? and pe.episode_id = ? order by pe.event_sequence""", RowMapper { rs: ResultSet?, row: Int ->
                EventRecord(
                    rs!!.getInt("event_sequence"),
                    rs.getString("event_type"),
                    rs.getBigDecimal("allocated_quantity"),
                    rs.getBigDecimal("position_quantity_after"),
                    rs.getBigDecimal("allocated_realized_pnl"),
                    rs.getBigDecimal("allocated_commission"),
                    rs.getLong("fill_id"),
                    rs.getLong("exchange_trade_id"),
                    rs.getLong("exchange_order_id"),
                    rs.getLong("executed_at_epoch_ms"),
                    Companion.instant(rs, "executed_at"),
                    rs.getString("side"),
                    rs.getString("position_side"),
                    rs.getBigDecimal("price"),
                    rs.getBigDecimal("quantity"),
                    rs.getBigDecimal("quote_quantity"),
                    rs.getBigDecimal("commission"),
                    rs.getString("commission_asset"),
                    rs.getBigDecimal("realized_pnl"),
                    rs.getBoolean("maker")
                )
            }, connectionId, episodeId
        )
    }

    fun findCandles(
        marketSymbolId: Long,
        timeframe: kotlin.String?,
        executedAt: Instant,
        limit: Int
    ): MutableList<CandleRecord> {
        val candles: MutableList<CandleRecord> = ArrayList<CandleRecord>(
            jdbc.query<CandleRecord>(
                """select open_time, close_time, open_price, high_price, low_price, close_price, volume
from kline_candle
where market_symbol_id = ? and interval_code = ? and open_time <= ?
order by open_time desc limit ?""",
                RowMapper { rs: ResultSet?, row: Int -> candle(rs!!) },
                marketSymbolId,
                timeframe,
                Timestamp.from(executedAt),
                limit
            )
        )
        Collections.reverse(candles)
        return candles
    }

    fun findCandlesAfter(
        marketSymbolId: Long,
        timeframe: kotlin.String?,
        executedAt: Instant,
        finalExitAt: Instant?,
        limit: Int
    ): MutableList<CandleRecord> {
        if (finalExitAt == null) {
            return jdbc.query<CandleRecord>(
                """select open_time, close_time, open_price, high_price, low_price, close_price, volume
from kline_candle
where market_symbol_id = ? and interval_code = ? and open_time > ?
order by open_time asc limit ?""", RowMapper { rs: ResultSet?, row: Int -> candle(rs!!) },
                marketSymbolId, timeframe, Timestamp.from(executedAt), limit
            )
        }
        return jdbc.query<CandleRecord>(
            """select open_time, close_time, open_price, high_price, low_price, close_price, volume
from kline_candle
where market_symbol_id = ? and interval_code = ? and open_time > ? and open_time <= ?
order by open_time asc limit ?""", RowMapper { rs: ResultSet?, row: Int -> candle(rs!!) },
            marketSymbolId, timeframe, Timestamp.from(executedAt), Timestamp.from(finalExitAt), limit
        )
    }

    @kotlin.Throws(SQLException::class)
    private fun candle(rs: ResultSet): CandleRecord {
        return CandleRecord(
            instant(rs, "open_time"), instant(rs, "close_time"), rs.getBigDecimal("open_price"),
            rs.getBigDecimal("high_price"), rs.getBigDecimal("low_price"),
            rs.getBigDecimal("close_price"), rs.getBigDecimal("volume")
        )
    }

    fun dailyTradeFinancials(connectionId: Long, from: Instant, to: Instant): MutableList<DailyFinancialRecord> {
        return jdbc.query<DailyFinancialRecord>(
            """select date_trunc('day', f.executed_at) trading_day,
       sum(f.realized_pnl) realized_pnl,
       sum(case when f.commission_asset = s.quote_asset then f.commission else 0 end) commission
from trading_fill f join market_symbol s on s.id = f.market_symbol_id
where f.connection_id = ? and f.executed_at >= ? and f.executed_at < ?
group by date_trunc('day', f.executed_at) order by trading_day""", RowMapper { rs: ResultSet?, row: Int ->
                DailyFinancialRecord(
                    Companion.instant(rs!!, "trading_day"),
                    rs.getBigDecimal("realized_pnl"),
                    rs.getBigDecimal("commission"),
                    BigDecimal.ZERO
                )
            }, connectionId, Timestamp.from(from), Timestamp.from(to)
        )
    }

    fun dailyFunding(connectionId: Long, from: Instant, to: Instant): MutableList<DailyFinancialRecord> {
        return jdbc.query<DailyFinancialRecord>(
            """select date_trunc('day', occurred_at) trading_day, sum(amount) funding_fee
from trading_ledger_event
where connection_id = ? and event_type = 'FUNDING_FEE'
  and occurred_at >= ? and occurred_at < ?
group by date_trunc('day', occurred_at) order by trading_day""", RowMapper { rs: ResultSet?, row: Int ->
                DailyFinancialRecord(
                    Companion.instant(rs!!, "trading_day"), BigDecimal.ZERO, BigDecimal.ZERO,
                    rs.getBigDecimal("funding_fee")
                )
            }, connectionId, Timestamp.from(from), Timestamp.from(to)
        )
    }

    fun dailyTransfers(connectionId: Long, from: Instant, to: Instant): MutableList<DailyTransferRecord> {
        return jdbc.query<DailyTransferRecord>(
            """select date_trunc('day', occurred_at) trading_day,
       sum(case when amount > 0 then amount else 0 end) deposits,
       sum(case when amount < 0 then -amount else 0 end) withdrawals
from trading_ledger_event
where connection_id = ? and event_type = 'FUTURES_WALLET_TRANSFER'
  and occurred_at >= ? and occurred_at < ?
group by date_trunc('day', occurred_at) order by trading_day""", RowMapper { rs: ResultSet?, row: Int ->
                DailyTransferRecord(
                    Companion.instant(rs!!, "trading_day"), rs.getBigDecimal("deposits"),
                    rs.getBigDecimal("withdrawals")
                )
            }, connectionId, Timestamp.from(from), Timestamp.from(to)
        )
    }

    @kotlin.Throws(SQLException::class)
    private fun episode(rs: ResultSet): EpisodeRecord {
        return EpisodeRecord(
            rs.getLong("id"), rs.getLong("market_symbol_id"), rs.getString("symbol"),
            rs.getString("position_key"), rs.getString("direction"), rs.getString("status"),
            instant(rs, "opened_at"), nullableInstant(rs, "closed_at"), rs.getBigDecimal("entry_quantity"),
            rs.getBigDecimal("exit_quantity"), rs.getBigDecimal("average_entry_price"),
            rs.getBigDecimal("average_exit_price"), rs.getInt("fill_count"),
            rs.getBigDecimal("realized_pnl"), rs.getBigDecimal("commission"),
            rs.getBigDecimal("funding_fee"), rs.getBigDecimal("net_pnl"), rs.getString("pnl_asset"),
            rs.getString("commission_by_asset"), rs.getBoolean("financials_complete"),
            rs.getString("funding_allocation_status"), rs.getString("outcome"), rs.getString("memo"),
            rs.getBoolean("important"), rs.getBoolean("hidden"),
            rs.getBigDecimal("initial_entry_price"), rs.getBigDecimal("final_exit_price")
        )
    }

    @kotlin.Throws(SQLException::class)
    private fun ledgerEvent(rs: ResultSet): LedgerEventRecord {
        return LedgerEventRecord(
            rs.getLong("id"), rs.getLong("exchange_transaction_id"), rs.getString("event_type"),
            rs.getString("income_type"), rs.getString("asset"), rs.getString("symbol"),
            rs.getBigDecimal("amount"), rs.getLong("occurred_at_epoch_ms"), instant(rs, "occurred_at")
        )
    }

    private fun appendEpisodeFilters(
        sql: StringBuilder,
        args: MutableList<Any?>,
        symbol: kotlin.String?,
        positionSide: kotlin.String?,
        outcome: kotlin.String?,
        important: Boolean?,
        visibility: kotlin.String?
    ) {
        if (symbol != null) {
            sql.append(" and s.symbol = ?")
            args.add(symbol)
        }
        if (positionSide != null) {
            sql.append(" and e.position_key = ?")
            args.add(positionSide)
        }
        if (outcome != null) {
            sql.append(" and e.outcome = ?")
            args.add(outcome)
        }
        appendEpisodeStateFilters(sql, args, important, visibility)
    }

    private fun appendEpisodeStateFilters(
        sql: StringBuilder,
        args: MutableList<Any?>,
        important: Boolean?,
        visibility: kotlin.String?
    ) {
        if (important != null) {
            sql.append(" and e.important = ?")
            args.add(important)
        }
        if ("VISIBLE" == visibility) sql.append(" and not e.hidden")
        if ("HIDDEN" == visibility) sql.append(" and e.hidden")
    }

    private fun appendEpisodeRange(sql: StringBuilder, args: MutableList<Any?>, from: Instant?, to: Instant?) {
        if (from == null) return
        sql.append(" and e.opened_at >= ? and e.opened_at < ?")
        args.add(Timestamp.from(from))
        args.add(Timestamp.from(to))
    }

    private fun appendLedgerRange(sql: StringBuilder, args: MutableList<Any?>, from: Instant?, to: Instant?) {
        if (from == null) return
        sql.append(" and occurred_at >= ? and occurred_at < ?")
        args.add(Timestamp.from(from))
        args.add(Timestamp.from(to))
    }

    private fun appendLedgerFilter(sql: StringBuilder, args: MutableList<Any?>, eventType: kotlin.String?) {
        if (eventType == null) return
        sql.append(" and event_type = ?")
        args.add(eventType)
    }

    @kotlin.Throws(SQLException::class)
    private fun connection(rs: ResultSet): ConnectionRecord {
        return ConnectionRecord(
            rs.getLong("id"), rs.getBytes("encrypted_api_key"), rs.getBytes("api_key_iv"),
            rs.getBytes("encrypted_api_secret"), rs.getBytes("api_secret_iv"),
            rs.getString("api_key_fingerprint"), rs.getString("status"),
            nullableInstant(rs, "last_synced_at"), instant(rs, "created_at")
        )
    }

    private fun commissionBreakdown(episode: EpisodeDraft): MutableMap<kotlin.String, BigDecimal> {
        val result: MutableMap<kotlin.String, BigDecimal> = TreeMap<kotlin.String, BigDecimal>()
        for (event in episode.events!!) {
            val asset = jdbc.queryForObject<kotlin.String>(
                "select commission_asset from trading_fill where id = ?", kotlin.String::class.java, event.fillId
            )
            result.merge(
                requireNotNull(asset),
                event.allocatedCommission!!
            ) { obj: BigDecimal?, augend: BigDecimal -> obj!!.add(augend) }
        }
        return result
    }

    private fun settlementAsset(symbol: kotlin.String): kotlin.String {
        if (symbol.endsWith("USDC")) return "USDC"
        if (symbol.endsWith("FDUSD")) return "FDUSD"
        return "USDT"
    }

    private fun commissionJson(commissions: MutableMap<kotlin.String, BigDecimal>): kotlin.String? {
        return commissions.entries.stream()
            .map<kotlin.String> { entry: MutableMap.MutableEntry<kotlin.String, BigDecimal>? ->
                "\"" + entry!!.key.replace(
                    "\"",
                    ""
                ) + "\":\"" + entry.value.toPlainString() + "\""
            }
            .collect(Collectors.joining(",", "{", "}"))
    }

    @kotlin.jvm.JvmRecord
    data class ConnectionRecord(
        val id: Long,
        val encryptedApiKey: ByteArray?,
        val apiKeyIv: ByteArray?,
        val encryptedSecret: ByteArray?,
        val secretIv: ByteArray?,
        val fingerprint: kotlin.String?,
        val status: kotlin.String?,
        val lastSyncedAt: Instant?,
        val createdAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class UnidentifiedConnectionRecord(
        val id: Long, val fingerprint: kotlin.String?, val encryptedApiKey: ByteArray?, val apiKeyIv: ByteArray?,
        val encryptedSecret: ByteArray?, val secretIv: ByteArray?
    )

    @kotlin.jvm.JvmRecord
    data class JournalEntitlementRecord(
        val userAccountId: Long,
        val tier: kotlin.String?,
        val validFrom: Instant?,
        val validUntil: Instant?,
        val source: kotlin.String?,
        val updatedByUserAccountId: Long,
        val createdAt: Instant?,
        val updatedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class SyncJobRecord(
        val id: UUID?,
        val type: kotlin.String?,
        val status: kotlin.String?,
        val from: Instant?,
        val to: Instant?,
        val importedFills: Int,
        val importedLedgerEvents: Int,
        val importedDeposits: Int,
        val importedWithdrawals: Int,
        val errorCode: kotlin.String?,
        val enabledPermissions: MutableList<kotlin.String>?,
        val createdAt: Instant?,
        val startedAt: Instant?,
        val completedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class ConnectionCoverageRecord(
        val lastSyncedJournalTier: kotlin.String?,
        val coverageFrom: Instant?,
        val coverageTo: Instant?,
        val historyYears: Int?
    ) {
        constructor(lastSyncedJournalTier: kotlin.String?, coverageFrom: Instant?, coverageTo: Instant?) : this(
            lastSyncedJournalTier,
            coverageFrom,
            coverageTo,
            null
        )
    }

    @Transactional
    fun completePartiallyAndDeferHistory(
        jobId: UUID?, connectionId: Long, coverageFrom: Instant?,
        coverageTo: Instant, retryAt: Instant
    ): UUID? {
        lockConnection(connectionId)
        val existing = jdbc.query<UUID>(
            "select id from trading_sync_job where history_parent_job_id = ?",
            RowMapper { rs: ResultSet?, row: Int -> rs!!.getObject<UUID?>(1, UUID::class.java) }, jobId
        )
        if (!existing.isEmpty()) return existing.first()
        jdbc.update(
            """update trading_sync_job set status = 'PARTIALLY_COMPLETED', error_code = null,
    error_permission_types = null, archive_retry_at = ?,
    completed_at = current_timestamp where id = ? and connection_id = ?""", Timestamp.from(retryAt), jobId, connectionId
        )
        val historyId = UUID.randomUUID()
        val inserted = jdbc.update(
            """insert into trading_sync_job (id, connection_id, sync_type, status, requested_from, requested_to,
                             history_parent_job_id, archive_retry_at, created_at)
select ?, ?, 'BACKFILL', 'WAITING_QUOTA', min(range_start), max(range_end), ?, ?, current_timestamp
from trading_async_download_window where sync_job_id = ? and status <> 'IMPORTED'
having count(*) > 0""", historyId, connectionId, jobId, Timestamp.from(retryAt), jobId
        )
        check(inserted == 1) { "Partial sync has no pending history windows." }
        jdbc.update(
            """insert into trading_async_download_window (sync_job_id, download_kind, range_start, range_end,
    download_id, status, attempt_count, poll_attempt_count, next_poll_at, expires_at, last_error_code, created_at, updated_at)
select ?, download_kind, range_start, range_end, download_id, status, attempt_count, poll_attempt_count,
    next_poll_at, expires_at, last_error_code, current_timestamp, current_timestamp
from trading_async_download_window where sync_job_id = ? and status <> 'IMPORTED'""", historyId, jobId
        )
        if (coverageFrom != null) {
            jdbc.update(
                """update trading_exchange_connection set last_synced_at = case
        when last_synced_at is null or ? > last_synced_at then ?
        else last_synced_at end,
    journal_coverage_from = case
        when journal_coverage_from is null or ? < journal_coverage_from then ?
        else journal_coverage_from end,
    journal_coverage_to = case
        when journal_coverage_to is null or ? > journal_coverage_to then ?
        else journal_coverage_to end,
    updated_at = current_timestamp where id = ?""", Timestamp.from(coverageTo), Timestamp.from(coverageTo),
                Timestamp.from(coverageFrom), Timestamp.from(coverageFrom),
                Timestamp.from(coverageTo), Timestamp.from(coverageTo), connectionId
            )
        }
        return historyId
    }

    @kotlin.jvm.JvmRecord
    data class DownloadWindow(val kind: kotlin.String?, val from: Instant?, val to: Instant?)

    @kotlin.jvm.JvmRecord
    data class DownloadWindowRecord(
        val kind: kotlin.String?,
        val from: Instant?,
        val to: Instant?,
        val downloadId: kotlin.String?,
        val status: kotlin.String?,
        val attemptCount: Int,
        val errorCode: kotlin.String?
    )

    @kotlin.jvm.JvmRecord
    data class ImportedFill(
        val tradeId: Long,
        val orderId: Long,
        val symbol: kotlin.String?,
        val side: kotlin.String?,
        val positionSide: kotlin.String?,
        val price: BigDecimal?,
        val quantity: BigDecimal?,
        val quoteQuantity: BigDecimal?,
        val commission: BigDecimal?,
        val commissionAsset: kotlin.String?,
        val realizedPnl: BigDecimal?,
        val executedAtEpochMs: Long,
        val maker: Boolean
    )

    @kotlin.jvm.JvmRecord
    data class ImportedLedgerEvent(
        val transactionId: Long,
        val incomeType: kotlin.String?,
        val asset: kotlin.String?,
        val symbol: kotlin.String?,
        val amount: BigDecimal?,
        val occurredAtEpochMs: Long
    )

    @kotlin.jvm.JvmRecord
    data class ImportedWalletTransaction(
        val direction: kotlin.String?,
        val recordId: kotlin.String?,
        val asset: kotlin.String?,
        val amount: BigDecimal?,
        val withdrawalFee: BigDecimal?,
        val network: kotlin.String?,
        val statusOriginal: kotlin.String?,
        val statusNormalized: kotlin.String?,
        val txId: kotlin.String?,
        val occurredAt: Instant?,
        val completedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class WalletTransactionRecord(
        val id: Long,
        val direction: kotlin.String?,
        val recordId: kotlin.String?,
        val asset: kotlin.String?,
        val amount: BigDecimal?,
        val withdrawalFee: BigDecimal?,
        val network: kotlin.String?,
        val statusOriginal: kotlin.String?,
        val statusNormalized: kotlin.String?,
        val txId: kotlin.String?,
        val occurredAt: Instant?,
        val completedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    private data class FinancialBoundary(val occurredAt: Instant?, val sourceOrder: Int, val sourceId: Long)

    @kotlin.jvm.JvmRecord
    private data class EpisodeSnapshotBase(
        val id: Long,
        val marketSymbolId: Long,
        val openingFillId: Long,
        val positionKey: kotlin.String?,
        val direction: kotlin.String?,
        val memo: kotlin.String?,
        val important: Boolean,
        val hidden: Boolean
    )

    @kotlin.jvm.JvmRecord
    private data class EpisodePreference(val memo: kotlin.String?, val important: Boolean, val hidden: Boolean)

    @kotlin.jvm.JvmRecord
    data class EpisodeSnapshot(
        val id: Long,
        val marketSymbolId: Long,
        val openingFillId: Long,
        val positionKey: kotlin.String?,
        val direction: kotlin.String?,
        val memo: kotlin.String?,
        val important: Boolean,
        val hidden: Boolean,
        val fillIds: MutableSet<Long>?
    )

    @kotlin.jvm.JvmRecord
    data class LedgerRecord(
        val id: Long,
        val symbol: kotlin.String?,
        val amount: BigDecimal?,
        val occurredAt: Instant?
    ) {
        constructor(symbol: kotlin.String?, amount: BigDecimal?, occurredAt: Instant?) : this(
            0L,
            symbol,
            amount,
            occurredAt
        )
    }

    @kotlin.jvm.JvmRecord
    data class LedgerEventRecord(
        val id: Long,
        val transactionId: Long,
        val eventType: kotlin.String?,
        val incomeType: kotlin.String?,
        val asset: kotlin.String?,
        val symbol: kotlin.String?,
        val amount: BigDecimal?,
        val occurredAtEpochMs: Long,
        val occurredAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class EpisodeRecord(
        val id: Long,
        val marketSymbolId: Long,
        val symbol: kotlin.String?,
        val positionKey: kotlin.String?,
        val direction: kotlin.String?,
        val status: kotlin.String?,
        val openedAt: Instant?,
        val closedAt: Instant?,
        val entryQuantity: BigDecimal?,
        val exitQuantity: BigDecimal?,
        val averageEntryPrice: BigDecimal?,
        val averageExitPrice: BigDecimal?,
        val fillCount: Int,
        val realizedPnl: BigDecimal?,
        val commission: BigDecimal?,
        val fundingFee: BigDecimal?,
        val netPnl: BigDecimal?,
        val pnlAsset: kotlin.String?,
        val commissionByAsset: kotlin.String?,
        val financialsComplete: Boolean,
        val fundingAllocationStatus: kotlin.String?,
        val outcome: kotlin.String?,
        val memo: kotlin.String?,
        val important: Boolean,
        val hidden: Boolean,
        val initialEntryPrice: BigDecimal?,
        val finalExitPrice: BigDecimal?
    ) {
        @kotlin.jvm.JvmOverloads
        constructor(
            id: Long,
            marketSymbolId: Long,
            symbol: kotlin.String?,
            positionKey: kotlin.String?,
            direction: kotlin.String?,
            status: kotlin.String?,
            openedAt: Instant?,
            closedAt: Instant?,
            entryQuantity: BigDecimal?,
            exitQuantity: BigDecimal?,
            averageEntryPrice: BigDecimal?,
            averageExitPrice: BigDecimal?,
            fillCount: Int,
            realizedPnl: BigDecimal?,
            commission: BigDecimal?,
            fundingFee: BigDecimal?,
            netPnl: BigDecimal?,
            pnlAsset: kotlin.String?,
            commissionByAsset: kotlin.String?,
            financialsComplete: Boolean,
            fundingAllocationStatus: kotlin.String?,
            outcome: kotlin.String?,
            memo: kotlin.String?,
            important: Boolean = false,
            hidden: Boolean = false
        ) : this(
            id, marketSymbolId, symbol, positionKey, direction, status, openedAt, closedAt,
            entryQuantity, exitQuantity, averageEntryPrice, averageExitPrice, fillCount,
            realizedPnl, commission, fundingFee, netPnl, pnlAsset, commissionByAsset,
            financialsComplete, fundingAllocationStatus, outcome, memo, important, hidden, null, null
        )
    }

    @kotlin.jvm.JvmRecord
    data class HiddenEpisodeCountRecord(val date: LocalDate?, val count: Long)

    @kotlin.jvm.JvmRecord
    data class EpisodeCalendarRecord(
        val date: LocalDate?,
        val pnlAsset: kotlin.String?,
        val count: Long,
        val netPnl: BigDecimal?
    )

    @kotlin.jvm.JvmRecord
    data class EventRecord(
        val sequence: Int,
        val type: kotlin.String?,
        val allocatedQuantity: BigDecimal?,
        val positionQuantityAfter: BigDecimal?,
        val allocatedRealizedPnl: BigDecimal?,
        val allocatedCommission: BigDecimal?,
        val fillId: Long,
        val tradeId: Long,
        val orderId: Long,
        val executedAtEpochMs: Long,
        val executedAt: Instant?,
        val side: kotlin.String?,
        val positionSide: kotlin.String?,
        val price: BigDecimal?,
        val quantity: BigDecimal?,
        val quoteQuantity: BigDecimal?,
        val commission: BigDecimal?,
        val commissionAsset: kotlin.String?,
        val realizedPnl: BigDecimal?,
        val maker: Boolean
    )

    @kotlin.jvm.JvmRecord
    data class CandleRecord(
        val openTime: Instant?,
        val closeTime: Instant?,
        val open: BigDecimal?,
        val high: BigDecimal?,
        val low: BigDecimal?,
        val close: BigDecimal?,
        val volume: BigDecimal?
    )

    @kotlin.jvm.JvmRecord
    data class DailyFinancialRecord(
        val day: Instant?, val realizedPnl: BigDecimal?, val commission: BigDecimal?, val fundingFee: BigDecimal?
    )

    @kotlin.jvm.JvmRecord
    data class DailyTransferRecord(val day: Instant?, val deposits: BigDecimal?, val withdrawals: BigDecimal?)

    @kotlin.jvm.JvmRecord
    data class SymbolSummaryRecord(
        val symbol: kotlin.String?,
        val pnlAsset: kotlin.String?,
        val closedEpisodeCount: Long,
        val grossProfit: BigDecimal?,
        val grossLoss: BigDecimal?,
        val netPnl: BigDecimal?,
        val incompleteFinancialEpisodeCount: Long
    )

    companion object {
        private val log: Logger = LoggerFactory.getLogger(TradingJournalRepository::class.java)

        private val EPISODE_SELECT: kotlin.String = """select e.*, s.symbol,
       episode_stats.average_entry_price,
       episode_stats.average_exit_price,
       episode_stats.initial_entry_price,
       episode_stats.final_exit_price,
       episode_stats.fill_count
from trading_position_episode e
join market_symbol s on s.id = e.market_symbol_id
left join lateral (
    select
        sum(case when pe.event_type in ('INITIAL_ENTRY', 'SCALE_IN')
                 then pe.allocated_quantity * f.price else 0 end)
            / nullif(sum(case when pe.event_type in ('INITIAL_ENTRY', 'SCALE_IN')
                              then pe.allocated_quantity else 0 end), 0) average_entry_price,
        sum(case when pe.event_type in ('PARTIAL_EXIT', 'FINAL_EXIT')
                 then pe.allocated_quantity * f.price else 0 end)
            / nullif(sum(case when pe.event_type in ('PARTIAL_EXIT', 'FINAL_EXIT')
                              then pe.allocated_quantity else 0 end), 0) average_exit_price,
        (array_agg(f.price order by pe.event_sequence)
            filter (where pe.event_type = 'INITIAL_ENTRY'))[1] initial_entry_price,
        (array_agg(f.price order by pe.event_sequence desc)
            filter (where pe.event_type = 'FINAL_EXIT'))[1] final_exit_price,
        count(*) fill_count
    from trading_position_event pe
    join trading_fill f on f.id = pe.fill_id
    where pe.episode_id = e.id
) episode_stats on true"""

        private fun logSafeSymbol(symbol: kotlin.String?): kotlin.String {
            val safe: kotlin.String = symbol.toString().replace("[^A-Za-z0-9._-]".toRegex(), "_")
            return if (safe.length <= 64) safe else safe.substring(0, 64)
        }

        @kotlin.Throws(SQLException::class)
        private fun instant(rs: ResultSet, column: kotlin.String?): Instant? {
            return rs.getTimestamp(column).toInstant()
        }

        @kotlin.Throws(SQLException::class)
        private fun nullableInstant(rs: ResultSet, column: kotlin.String?): Instant? {
            val value = rs.getTimestamp(column)
            return if (value == null) null else value.toInstant()
        }
    }
}
