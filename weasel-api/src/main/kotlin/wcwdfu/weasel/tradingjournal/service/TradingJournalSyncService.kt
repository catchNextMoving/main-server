package wcwdfu.weasel.tradingjournal.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.ArrayList
import java.util.Comparator
import java.util.HashSet
import java.util.UUID
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedWalletTransaction
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindowRecord
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceJournalClientException
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUnsafeApiKeyPermissionsException
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.InstantRange
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceWalletUserDataClient
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import wcwdfu.weasel.tradingjournal.infra.binance.*
import wcwdfu.weasel.tradingjournal.security.TradingCredentialCipher
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import java.time.Duration
import java.time.Instant
import java.time.Period
import java.time.ZoneOffset
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer
import java.util.function.Function
import java.util.function.Supplier

@Service
class TradingJournalSyncService(
    private val repository: TradingJournalRepository,
    private val cipher: TradingCredentialCipher,
    private val client: BinanceUsdmUserDataClient,
    private val walletClient: BinanceWalletUserDataClient,
    private val policyService: TradingJournalPolicyService,
    private val retentionService: TradingJournalRetentionService,
    private val execution: TradingJournalExecution,
    @param:Value("\${app.trading-journal.archive-poll-attempts:60}") private val pollAttempts: Int,
    @param:Value("\${app.trading-journal.archive-poll-interval:10s}") private val pollInterval: Duration,
    private val checkpoints: BinanceSyncRequestCheckpoint
) {
    fun connect(userAccountId: Long, apiKey: String?, apiSecret: String?): Long {
        execution.requireAccepting()
        if (apiKey == null || apiKey.isJavaBlank() || apiSecret == null || apiSecret.isJavaBlank()) {
            throw TradingJournalApiException(
                HttpStatus.BAD_REQUEST, "TRADING_INVALID_CREDENTIALS",
                "API key and secret are required."
            )
        }
        val credentials = BinanceUsdmUserDataClient.Credentials(apiKey.trim { it <= ' ' }, apiSecret.trim { it <= ' ' })
        val encryptedKey = cipher.encrypt(credentials.apiKey!!)
        val encryptedSecret = cipher.encrypt(credentials.apiSecret!!)
        validatePermission(credentials)
        val accountAlias: String?
        try {
            client.validateCredentials(credentials)
            accountAlias = client.accountAlias(credentials)
        } catch (exception: BinanceRateLimitException) {
            throw exception
        } catch (exception: RuntimeException) {
            throw TradingJournalApiException(
                HttpStatus.BAD_GATEWAY, "BINANCE_CREDENTIAL_VALIDATION_FAILED",
                "Binance rejected the read-only account connection.", java.util.Map.of<String, Any?>(), exception
            )
        }
        identifyExistingConnections(userAccountId)
        try {
            return repository.upsertConnection(
                userAccountId, encryptedKey.ciphertext, encryptedKey.iv, encryptedSecret.ciphertext,
                encryptedSecret.iv, cipher.fingerprint(credentials.apiKey), accountAlias
            )
        } catch (exception: DuplicateKeyException) {
            throw TradingJournalApiException(
                HttpStatus.CONFLICT,
                "TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED",
                "This Binance account is already connected to another CatchNext account.",
                java.util.Map.of<String, Any?>(),
                exception
            )
        }
    }

    private fun identifyExistingConnections(userAccountId: Long) {
        for (connection in repository.findUnidentifiedActiveConnections(userAccountId)) {
            try {
                val apiKey = cipher.decrypt(connection.encryptedApiKey!!, connection.apiKeyIv!!)
                val apiSecret = cipher.decrypt(connection.encryptedSecret!!, connection.secretIv!!)
                val alias = client.accountAlias(BinanceUsdmUserDataClient.Credentials(apiKey, apiSecret))
                repository.identifyActiveConnection(connection.id, connection.fingerprint, alias)
            } catch (exception: BinanceRateLimitException) {
                throw exception
            } catch (exception: RuntimeException) {
                throw TradingJournalApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE",
                    "An existing Binance connection could not be verified. Try again later or contact support.",
                    java.util.Map.of<String, Any?>(), exception
                )
            }
        }
    }

    fun start(userAccountId: Long, now: Instant): UUID {
        execution.requireAccepting()
        val connection = requireConnection(userAccountId)
        val policy = policyService.resolve(userAccountId)
        repository.findActiveJobId(connection.id).ifPresent(Consumer { activeId: UUID ->
            throw TradingJournalApiException(
                HttpStatus.CONFLICT,
                "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running.",
                java.util.Map.of<String, Any?>("syncId", activeId.toString()),
                null
            )
        })
        validatePermission(decrypt(connection))
        val historyPending = repository.findHistoryBackfill(connection.id).isPresent()
        val initial = connection.lastSyncedAt == null && !historyPending
        val coverage = repository.findConnectionCoverage(connection.id)
        val cutoff = policyService.cutoff(policy, now)
        val upgradeBackfill =
            !initial && !historyPending && policy.tier == JournalTier.PAID && (coverage!!.coverageFrom == null || coverage.coverageFrom.isAfter(
                cutoff
            ))
                    && ((JournalTier.PAID.name != coverage.lastSyncedJournalTier) || coverage.historyYears == null || coverage.historyYears < policy.historyYears)
        val fullSync = initial || upgradeBackfill
        val type = if (initial) "INITIAL" else if (upgradeBackfill) "BACKFILL" else "INCREMENTAL"
        if (fullSync) {
            val failedJobId = repository.findLatestFailedFullJobId(connection.id, type)
            if (failedJobId.isPresent()) {
                val jobId = failedJobId.get()
                val existingWindows = repository.findDownloadWindows(jobId)
                val coversPolicy = existingWindows.stream()
                    .map<Instant>(DownloadWindowRecord::from)
                    .min(Comparator { obj: Instant?, otherInstant: Instant -> obj!!.compareTo(otherInstant) })
                    .map<Boolean>(Function { oldest: Instant ->
                        !oldest.isAfter(
                            policyService.cutoff(
                                policy,
                                now
                            )
                        )
                    })
                    .orElse(false)
                if (coversPolicy) {
                    if (!repository.resumeJob(jobId, now)) {
                        val activeId = repository.findActiveJobId(connection.id).orElse(jobId)
                        throw TradingJournalApiException(
                            HttpStatus.CONFLICT,
                            "TRADING_SYNC_ALREADY_RUNNING",
                            "A trading journal sync is already running.",
                            java.util.Map.of<String, Any?>("syncId", activeId.toString()),
                            null
                        )
                    }
                    return jobId
                }
            }
        }
        val recentStart = if (connection.lastSyncedAt == null)
            now.minus(Duration.ofDays(89))
        else
            connection.lastSyncedAt.minus(Duration.ofMinutes(5))
        val from = if (fullSync || recentStart.isBefore(cutoff)) cutoff else recentStart
        val to = if (upgradeBackfill && coverage.coverageFrom != null)
            coverage.coverageFrom.minusMillis(1)
        else
            now
        val jobId = UUID.randomUUID()
        val windows = windows(from!!, to, fullSync)
        try { repository.createQueuedJob(jobId, connection.id, type, from, to, now, windows) } catch (exception: DataIntegrityViolationException) {
            throw TradingJournalApiException(
                HttpStatus.CONFLICT, "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running.", java.util.Map.of<String, Any?>(), exception
            )
        }
        return jobId
    }

    fun retryHistory(userAccountId: Long, now: Instant): UUID? {
        execution.requireAccepting()
        val connection = requireConnection(userAccountId)
        val history = repository.findHistoryBackfill(connection.id).orElseThrow<TradingJournalApiException>(Supplier {
            TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_HISTORY_NOT_PENDING",
                "There is no pending history backfill."
            )
        })
        if ("WAITING_QUOTA" == history.status && history.retryAt != null && now.isBefore(history.retryAt)) {
            throw TradingJournalApiException(
                HttpStatus.CONFLICT, "TRADING_HISTORY_NOT_DUE",
                "History backfill will resume after the monthly archive quota resets.",
                java.util.Map.of<String, Any?>("retryAt", history.retryAt.toString()), null
            )
        }
        validatePermission(decrypt(connection))
        if (!repository.claimHistoryJob(history.id, connection.id, now, true)) {
            throw TradingJournalApiException(
                HttpStatus.CONFLICT, "TRADING_SYNC_ALREADY_RUNNING",
                "A trading journal sync is already running."
            )
        }
        return history.id
    }

    fun requireConnection(userAccountId: Long): ConnectionRecord {
        val connection = repository.findConnection(userAccountId).orElseThrow<TradingJournalApiException>(Supplier {
            TradingJournalApiException(
                HttpStatus.NOT_FOUND, "TRADING_CONNECTION_NOT_FOUND",
                "Binance USD-M connection was not found."
            )
        })
        if ("ACTIVE" != connection.status) {
            throw TradingJournalApiException(
                HttpStatus.CONFLICT, "TRADING_CONNECTION_NOT_ACTIVE",
                "Binance USD-M connection is not active."
            )
        }
        return connection
    }

    fun windows(from: Instant, to: Instant, initial: Boolean): MutableList<DownloadWindow> {
        val result: MutableList<DownloadWindow> = ArrayList<DownloadWindow>()
        var cursor = from
        do {
            val boundary = if (initial)
                cursor.atZone(ZoneOffset.UTC).plus(Period.ofYears(1)).toInstant()
            else
                to
            val end = if (boundary.isBefore(to)) boundary.minusMillis(1) else to
            result.add(DownloadWindow("TRADE", cursor, end))
            result.add(DownloadWindow("INCOME", cursor, end))
            cursor = end.plusMillis(1)
        } while (!cursor.isAfter(to))
        cursor = from
        do {
            val boundary = cursor.plus(Duration.ofDays(89))
            val end = if (boundary.isBefore(to)) boundary.minusMillis(1) else to
            result.add(DownloadWindow("DEPOSIT", cursor, end))
            result.add(DownloadWindow("WITHDRAWAL", cursor, end))
            cursor = end.plusMillis(1)
        } while (!cursor.isAfter(to))
        result.sortWith(compareByDescending<DownloadWindow> { it.to }.thenBy { it.kind })
        return result
    }

    fun run(job: Claim) {
        execution.check()
        checkpoints.inJob(job.id, Runnable {
            runWithCheckpoints(
                job.id, job.connectionId,
                executionWindows(job), policyService.resolve(job.userAccountId),
                "INCREMENTAL" != job.type, job.asOf!!
            )
        })
    }

    private fun executionWindows(job: Claim): MutableList<DownloadWindowRecord> {
        val existing = repository.findDownloadWindows(job.id)
        if (!existing.isEmpty()) return existing
        // Legacy registration could crash between inserting the job and its windows.
        val record = repository.findJob(job.connectionId, job.id).orElseThrow()
        val restored = windows(record.from!!, record.to!!, "INCREMENTAL" != job.type)
        execution.write(Runnable { repository.createDownloadWindows(job.id, restored) })
        return repository.findDownloadWindows(job.id)
    }

    private fun runWithCheckpoints(
        jobId: UUID?, connectionId: Long, windows: MutableList<DownloadWindowRecord>,
        policy: JournalPolicy, fullSync: Boolean, syncAt: Instant
    ) {
        var stage = "IMPORT"
        try {
            val connection = repository.findConnectionById(connectionId).orElseThrow()
            if ("ACTIVE" != connection.status) throw BinanceJournalClientException("TRADING_CONNECTION_NOT_ACTIVE")
            val credentials = decrypt(connection)
            val historyOnly = repository.isHistoryBackfill(jobId)
            walletClient.validateReadOnlyPermission(credentials)
            var quotaReached = false
            var archiveRetryAt: Instant? = null
            var partialCoverageFrom: Instant? = null
            for (window in windows) {
                execution.check()
                if ("IMPORTED" == window.status) continue
                if ("DEPOSIT" == window.kind || "WITHDRAWAL" == window.kind) {
                    if (quotaReached && (partialCoverageFrom == null
                                || window.to!!.isBefore(partialCoverageFrom))
                    ) continue
                    walletClient.validateReadOnlyPermission(credentials)
                    importWalletWindow(jobId, connectionId, window, credentials)
                    continue
                }
                if (quotaReached) continue
                walletClient.validateReadOnlyPermission(credentials)
                // The archive API has a small monthly request quota. Recent incremental data
                // is available from paginated REST endpoints instead.
                if (!fullSync && !window.from!!.isBefore(syncAt.minus(Duration.ofDays(89)))) {
                    updateDownload(jobId, window.kind, window.from, null, "REQUESTING")
                    var ledger = 0
                    if ("INCOME" == window.kind) {
                        ledger = saveLedgerEvents(
                            connectionId,
                            client.income(BinanceUsdmUserDataClient.InstantRange(window.from, window.to), credentials)
                        )
                    }
                    // TRADE rows are reconciled below with a wider lookback and symbol discovery.
                    addImportedCounts(jobId, 0, ledger, 0, 0)
                    updateDownload(jobId, window.kind, window.from, null, "IMPORTED")
                    continue
                }
                var id = window.downloadId
                if (("POLLING" != window.status) || id == null || id.isJavaBlank()) {
                    if ("REQUESTING" == window.status || "REQUEST_UNCERTAIN" == window.status) {
                        throw BinanceJournalClientException("BINANCE_ARCHIVE_REQUEST_UNCERTAIN")
                    }
                    val requestedAt = Instant.now()
                    val submissionRecorded = AtomicBoolean()
                    try {
                        id = client.requestArchive(
                            window.kind, window.from!!.toEpochMilli(), window.to!!.toEpochMilli(), credentials,
                            Runnable {
                                execution.write(Runnable {
                                    if (!repository.reserveArchiveRequest(connectionId, window.kind, requestedAt)) {
                                        throw ArchiveQuotaReachedException()
                                    }
                                    repository.updateDownload(jobId, window.kind, window.from, null, "REQUESTING")
                                    submissionRecorded.set(true)
                                })
                            }
                        )
                    } catch (exception: ArchiveQuotaReachedException) {
                        quotaReached = true
                        archiveRetryAt = nextArchiveMonth(requestedAt)
                        partialCoverageFrom =
                            contiguousImportedArchiveFrom(repository.findCoverageDownloadWindows(jobId))
                        continue
                    } catch (exception: BinanceRateLimitException) {
                        if (submissionRecorded.get()) {
                            if (!exception.isDefinitelyNotExecuted) {
                                updateDownload(jobId, window.kind, window.from, null, "REQUEST_UNCERTAIN")
                                throw BinanceJournalClientException("BINANCE_ARCHIVE_REQUEST_UNCERTAIN", exception)
                            }
                            releaseRejectedArchiveRequest(connectionId, window.kind, requestedAt)
                            updateDownload(jobId, window.kind, window.from, null, "REQUESTED")
                        }
                        throw exception
                    } catch (exception: ExecutionStoppedException) {
                        throw exception
                    } catch (exception: RuntimeException) {
                        if (submissionRecorded.get()) updateDownload(
                            jobId,
                            window.kind,
                            window.from,
                            null,
                            "REQUEST_UNCERTAIN"
                        )
                        throw exception
                    }
                    updateDownload(jobId, window.kind, window.from, id, "POLLING")
                }
                val archive = awaitArchive(jobId, window.kind, id, credentials)
                var fills = 0
                var ledger = 0
                if ("TRADE" == window.kind) fills = saveFills(connectionId, client.parseTradeArchive(archive!!)) else {
                    ledger = saveLedgerEvents(connectionId, client.parseIncomeArchive(archive!!))
                }
                addImportedCounts(jobId, fills, ledger, 0, 0)
                updateDownload(jobId, window.kind, window.from, id, "IMPORTED")
            }
            var coverageTo = windows.stream().map<Instant>(DownloadWindowRecord::to)
                .max(Comparator { obj: Instant, otherInstant: Instant -> obj.compareTo(otherInstant) })
                .orElse(Instant.now())
            if (connection.lastSyncedAt != null && connection.lastSyncedAt.isAfter(coverageTo)) {
                coverageTo = connection.lastSyncedAt
            }
            val coverageFrom = windows.stream().map<Instant>(DownloadWindowRecord::from)
                .min(Comparator { obj: Instant, otherInstant: Instant -> obj.compareTo(otherInstant) })
                .orElse(coverageTo)
            val retentionAt = syncAt
            if (quotaReached && partialCoverageFrom == null) {
                completePartiallyAndDeferHistory(jobId, connectionId, null, coverageTo, archiveRetryAt)
                return
            }
            stage = "RECONCILE"
            walletClient.validateReadOnlyPermission(credentials)
            val recentGap = !historyOnly && fullSync && coverageTo.isBefore(retentionAt)
                    && !coverageTo.isBefore(retentionAt.minus(Duration.ofDays(89)))
            val gapFrom = coverageTo.minus(Duration.ofMinutes(5))
            if (recentGap) {
                val ledger = saveLedgerEvents(
                    connectionId,
                    client.income(BinanceUsdmUserDataClient.InstantRange(gapFrom, retentionAt), credentials)
                )
                val deposits = saveWalletTransactions(
                    connectionId,
                    walletClient.deposits(gapFrom, retentionAt, credentials)!!
                )
                val withdrawals = saveWalletTransactions(
                    connectionId,
                    walletClient.withdrawals(gapFrom, retentionAt, credentials)!!
                )
                addImportedCounts(jobId, 0, ledger, deposits, withdrawals)
            }
            var recentFrom = if (recentGap) gapFrom else if (fullSync)
                retentionAt.minus(Duration.ofDays(7))
            else
                coverageFrom.minus(Duration.ofDays(7))
            val restCutoff = retentionAt.minus(Duration.ofDays(89))
            if (recentFrom.isBefore(restCutoff)) recentFrom = restCutoff
            if (recentFrom.isBefore(policyService.cutoff(policy, retentionAt))) {
                recentFrom = policyService.cutoff(policy, retentionAt)
            }
            if (!historyOnly && !recentFrom.isAfter(retentionAt)) {
                val symbols: MutableSet<String> = HashSet<String>(repository.findTradedSymbols(connectionId))
                val recent = BinanceUsdmUserDataClient.InstantRange(recentFrom, retentionAt)
                symbols.addAll(client.tradedSymbols(recent, credentials))
                var recovered = 0
                for (symbol in symbols) {
                    walletClient.validateReadOnlyPermission(credentials)
                    recovered += saveFills(connectionId, client.trades(symbol, recent, credentials))
                }
                addImportedCounts(jobId, recovered, 0, 0, 0)
                if (recovered > 0) log.info(
                    "Trading journal recent fills reconciled. syncId={} recovered={}",
                    jobId, recovered
                )
            }
            if (recentGap) coverageTo = retentionAt
            stage = "REBUILD"
            walletClient.validateReadOnlyPermission(credentials)
            execution.check()
            execution.write(Runnable { retentionService.applyAndRebuild(connectionId, policy, retentionAt) })
            stage = "COMPLETE"
            walletClient.validateReadOnlyPermission(credentials)
            if (quotaReached) {
                completePartiallyAndDeferHistory(jobId, connectionId, partialCoverageFrom, coverageTo, archiveRetryAt)
            } else {
                completeJob(
                    jobId, connectionId, policy.tier!!.name, policy.historyYears,
                    coverageFrom, coverageTo
                )
            }
        } catch (exception: ExecutionStoppedException) {
            throw exception
        } catch (exception: ArchivePendingException) {
            execution.defer(Instant.now().plus(pollInterval))
        } catch (exception: BinanceRateLimitException) {
            waitForRateLimit(jobId, exception.code, exception.retryAt, syncAt)
            log.info(
                "Trading journal sync waiting for Binance budget. syncId={} code={} retryAt={}",
                jobId, exception.code, exception.retryAt
            )
        } catch (exception: DataAccessException) {
            throw exception
        } catch (exception: RuntimeException) {
            if (execution.isDraining || Thread.currentThread().isInterrupted()) throw ExecutionStoppedException()
            val code = if (exception is BinanceJournalClientException)
                exception.code
            else
                "TRADING_SYNC_FAILED"
            if ("IMPORT" == stage || "RECONCILE" == stage
                || exception is BinanceJournalClientException
            ) {
                log.error(
                    "Trading journal sync failed during {}. syncId={} code={} exceptionType={}",
                    stage, jobId, code, exception.javaClass.getName()
                )
            } else {
                log.error(
                    "Trading journal sync failed during {}. syncId={} code={}",
                    stage, jobId, code, exception
                )
            }
            val enabledPermissions = if (exception is BinanceUnsafeApiKeyPermissionsException)
                exception.enabledPermissions
            else mutableListOf<String>()
            failJob(jobId, code, enabledPermissions!!)
        }
    }

    private fun updateDownload(jobId: UUID?, kind: String?, from: Instant?, id: String?, status: String?) {
        execution.write(Runnable { repository.updateDownload(jobId, kind, from!!, id, status) })
    }

    private fun saveFills(connectionId: Long, fills: MutableList<ImportedFill>): Int {
        return execution.write<Int>(Supplier { repository.saveFills(connectionId, fills) })
    }

    private fun saveLedgerEvents(connectionId: Long, events: MutableList<ImportedLedgerEvent>): Int {
        return execution.write<Int>(Supplier { repository.saveLedgerEvents(connectionId, events) })
    }

    private fun saveWalletTransactions(connectionId: Long, transactions: MutableList<ImportedWalletTransaction>): Int {
        return execution.write<Int>(Supplier { repository.saveWalletTransactions(connectionId, transactions) })
    }

    private fun addImportedCounts(jobId: UUID?, fills: Int, ledger: Int, deposits: Int, withdrawals: Int) {
        execution.write(Runnable { repository.addImportedCounts(jobId, fills, ledger, deposits, withdrawals) })
    }

    private fun releaseRejectedArchiveRequest(connectionId: Long, kind: String?, at: Instant?) {
        execution.write(Runnable { repository.releaseRejectedArchiveRequest(connectionId, kind, at!!) })
    }

    private fun completePartiallyAndDeferHistory(
        jobId: UUID?, connectionId: Long, from: Instant?,
        to: Instant?, retryAt: Instant?
    ) {
        execution.write(Runnable {
            clearCheckpoints(jobId)
            repository.completePartiallyAndDeferHistory(jobId, connectionId, from, to!!, retryAt!!)
        })
    }

    private fun completeJob(jobId: UUID?, connectionId: Long, tier: String?, years: Int, from: Instant?, to: Instant?) {
        execution.write(Runnable {
            clearCheckpoints(jobId)
            repository.completeJob(jobId, connectionId, tier, years, from!!, to!!)
        })
    }

    private fun waitForRateLimit(jobId: UUID?, code: String?, retryAt: Instant?, asOf: Instant?) {
        execution.write(Runnable { repository.waitForRateLimit(jobId, code, retryAt!!, asOf!!) })
    }

    private fun failJob(jobId: UUID?, code: String?, permissions: MutableList<String>) {
        execution.write(Runnable { repository.failJob(jobId, code, permissions) })
    }

    private class ArchiveQuotaReachedException : RuntimeException()

    private fun clearCheckpoints(jobId: UUID?) { checkpoints.clear(jobId) }

    private fun contiguousImportedArchiveFrom(windows: MutableList<DownloadWindowRecord>): Instant? {
        val trades: MutableList<DownloadWindowRecord> = windows.stream()
            .filter { window: DownloadWindowRecord -> "TRADE" == window.kind }
            .sorted(Comparator.comparing<DownloadWindowRecord, Instant>(DownloadWindowRecord::to).reversed())
            .toList()
        var expectedEnd: Instant? = if (trades.isEmpty()) null else trades.first().to
        var coveredFrom: Instant? = null
        for (trade in trades) {
            if (trade.to != expectedEnd || "IMPORTED" != trade.status) break
            val incomeImported = windows.stream().anyMatch { window: DownloadWindowRecord ->
                "INCOME" == window.kind && "IMPORTED" == window.status
                        && window.from == trade.from && window.to == trade.to
            }
            if (!incomeImported) break
            coveredFrom = trade.from
            expectedEnd = coveredFrom!!.minusMillis(1)
        }
        return coveredFrom
    }

    private fun importWalletWindow(
        jobId: UUID?,
        connectionId: Long,
        window: DownloadWindowRecord,
        credentials: BinanceUsdmUserDataClient.Credentials?
    ) {
        updateDownload(jobId, window.kind, window.from, null, "REQUESTING")
        val transactions = if ("DEPOSIT" == window.kind)
            walletClient.deposits(window.from!!, window.to!!, credentials!!)
        else
            walletClient.withdrawals(window.from!!, window.to!!, credentials!!)
        val imported = saveWalletTransactions(connectionId, transactions!!)
        addImportedCounts(
            jobId, 0, 0, if ("DEPOSIT" == window.kind) imported else 0,
            if ("WITHDRAWAL" == window.kind) imported else 0
        )
        updateDownload(jobId, window.kind, window.from, null, "IMPORTED")
    }

    private fun awaitArchive(
        jobId: UUID?,
        kind: String?,
        id: String?,
        credentials: BinanceUsdmUserDataClient.Credentials?
    ): ByteArray? {
        execution.check()
        walletClient.validateReadOnlyPermission(credentials!!)
        val status = client.archiveStatus(kind, id!!, credentials)
        val attempts = execution.write<Int>(Supplier { repository.recordArchivePoll(jobId, kind, id) })
        if (status.ready()) return client.downloadArchive(status.url)
        if (attempts >= pollAttempts) throw BinanceJournalClientException("BINANCE_ARCHIVE_POLL_TIMEOUT")
        throw ArchivePendingException()
    }

    private class ArchivePendingException : RuntimeException()

    private fun decrypt(connection: ConnectionRecord): BinanceUsdmUserDataClient.Credentials {
        if (connection.encryptedApiKey == null || connection.encryptedSecret == null) {
            throw TradingJournalApiException(
                HttpStatus.CONFLICT, "TRADING_CREDENTIALS_DESTROYED",
                "Connection credentials have been destroyed."
            )
        }
        return BinanceUsdmUserDataClient.Credentials(
            cipher.decrypt(connection.encryptedApiKey, connection.apiKeyIv!!),
            cipher.decrypt(connection.encryptedSecret, connection.secretIv!!)
        )
    }

    private fun unsafePermissions(exception: BinanceUnsafeApiKeyPermissionsException): TradingJournalApiException {
        return TradingJournalApiException(
            HttpStatus.UNPROCESSABLE_ENTITY, exception.code,
            "Turn off trading, withdrawal, and transfer permissions in Binance, then register or retry this API key.",
            java.util.Map.of<String, Any?>("enabledPermissions", exception.enabledPermissions), exception
        )
    }

    private fun validatePermission(credentials: BinanceUsdmUserDataClient.Credentials?) {
        try { walletClient.validateReadOnlyPermission(credentials!!) } catch (exception: BinanceUnsafeApiKeyPermissionsException) {
            throw unsafePermissions(exception)
        } catch (exception: BinanceJournalClientException) {
            throw TradingJournalApiException(
                HttpStatus.BAD_GATEWAY, exception.code,
                "Binance API key permissions could not be verified.", java.util.Map.of<String, Any?>(), exception
            )
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(TradingJournalSyncService::class.java)

        fun nextArchiveMonth(quotaAttemptAt: Instant): Instant {
            return quotaAttemptAt.atZone(ZoneOffset.UTC).withDayOfMonth(1).toLocalDate()
                .plusMonths(1).atStartOfDay(ZoneOffset.UTC).toInstant()
        }
    }
}
