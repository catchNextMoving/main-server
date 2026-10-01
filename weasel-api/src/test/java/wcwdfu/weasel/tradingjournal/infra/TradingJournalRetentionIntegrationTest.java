package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator;
import wcwdfu.weasel.tradingjournal.domain.TradingJournalFillRetentionPolicy;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.tradingjournal.service.TradingJournalRetentionService;

@Tag("medium")
class TradingJournalRetentionIntegrationTest {

    @Test
    void archiveQuotaIsPerConnectionKindAndUtcMonth() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            Instant september = Instant.parse("2026-09-30T23:00:00Z");
            for (int index = 0; index < 5; index++) {
                assertThat(repository.reserveArchiveRequest(connectionId, "TRADE", september)).isTrue();
            }
            assertThat(repository.reserveArchiveRequest(connectionId, "TRADE", september)).isFalse();
            assertThat(repository.reserveArchiveRequest(connectionId, "INCOME", september)).isTrue();
            assertThat(repository.reserveArchiveRequest(connectionId, "TRADE",
                Instant.parse("2026-10-01T00:00:00Z"))).isTrue();
        });
    }

    @Test
    void resumedDownloadWindowsStartWithTheNewestRange() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            UUID jobId = UUID.randomUUID();
            Instant oldest = Instant.parse("2020-09-21T00:00:00Z");
            Instant newest = Instant.parse("2026-09-21T00:00:00Z");
            repository.createJob(jobId, connectionId, "INITIAL", oldest, newest);
            repository.createDownloadWindows(jobId, List.of(
                new DownloadWindow("TRADE", oldest, Instant.parse("2021-09-20T23:59:59.999Z")),
                new DownloadWindow("TRADE", Instant.parse("2025-09-21T00:00:00Z"), newest)
            ));

            assertThat(repository.findDownloadWindows(jobId))
                .extracting(window -> window.from())
                .containsExactly(Instant.parse("2025-09-21T00:00:00Z"), oldest);
        });
    }

    @Test
    void partialRunFinishesAndOnlyPendingWindowsBecomeSeparateHistoryWork() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            UUID jobId = UUID.randomUUID();
            Instant from = Instant.parse("2021-09-21T00:00:00Z");
            Instant to = Instant.parse("2026-09-21T00:00:00Z");
            repository.createJob(jobId, connectionId, "INITIAL", Instant.parse("2020-09-21T00:00:00Z"), to);
            Instant oldest = Instant.parse("2020-09-21T00:00:00Z");
            repository.createDownloadWindows(jobId, List.of(
                new DownloadWindow("TRADE", from, to),
                new DownloadWindow("TRADE", oldest, from.minusMillis(1)),
                new DownloadWindow("INCOME", oldest, from.minusMillis(1))));
            repository.updateDownload(jobId, "TRADE", from, "done", "IMPORTED");
            repository.updateDownload(jobId, "INCOME", oldest, "already-requested", "POLLING");
            jdbc.update("update trading_sync_job set status = 'RUNNING' where id = ?", jobId);

            Instant retryAt = Instant.parse("2026-10-01T00:00:00Z");
            UUID historyId = repository.completePartiallyAndDeferHistory(jobId, connectionId, from, to, retryAt);

            assertThat(repository.findJob(connectionId, jobId).orElseThrow()).satisfies(job -> {
                assertThat(job.status()).isEqualTo("PARTIALLY_COMPLETED");
                assertThat(job.completedAt()).isNotNull();
            });
            assertThat(repository.findWaitingFullJobId(connectionId)).contains(historyId);
            assertThat(repository.findLastForegroundJobId(connectionId)).contains(jobId);
            assertThat(repository.findHistoryBackfill(connectionId).orElseThrow()).satisfies(history -> {
                assertThat(history.remainingWindows()).isEqualTo(2);
                assertThat(history.retryAt()).isEqualTo(retryAt);
            });
            assertThat(repository.findDownloadWindows(historyId)).hasSize(2).anySatisfy(window -> {
                assertThat(window.downloadId()).isEqualTo("already-requested");
                assertThat(window.status()).isEqualTo("POLLING");
            });
            assertThat(repository.completePartiallyAndDeferHistory(jobId, connectionId, from, to, retryAt))
                .isEqualTo(historyId);
            assertThat(repository.findConnectionCoverage(connectionId)).satisfies(coverage -> {
                assertThat(coverage.coverageFrom()).isEqualTo(from);
                assertThat(coverage.coverageTo()).isEqualTo(to);
                assertThat(coverage.historyYears()).isNull();
            });
            assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt()).isEqualTo(to);
            assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt.minusSeconds(1), false)).isFalse();
            UUID recentId = UUID.randomUUID();
            repository.createJob(recentId, connectionId, "INCREMENTAL", to, to.plusSeconds(60));
            assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt, false)).isFalse();
            repository.completeJob(recentId, connectionId, "PAID", 6, from, to.plusSeconds(60));
            assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt, false)).isTrue();
            assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt, false)).isFalse();
            repository.completeJob(historyId, connectionId, "PAID", 6, oldest, to);
            assertThat(repository.findHistoryBackfill(connectionId)).isEmpty();
            assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt()).isEqualTo(to.plusSeconds(60));
            assertThat(repository.findJob(connectionId, jobId).orElseThrow().status()).isEqualTo("PARTIALLY_COMPLETED");
        });
    }

    @Test
    void concurrentApiInstancesClaimOnlyOneMonthlyHistoryWorker() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a");
            Instant now = Instant.now();
            UUID sourceId = UUID.randomUUID();
            repository.createJob(sourceId, connectionId, "INITIAL", now.minusSeconds(1000), now);
            repository.createDownloadWindows(sourceId, List.of(
                new DownloadWindow("TRADE", now.minusSeconds(1000), now)));
            TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
            UUID historyId = transaction.execute(status -> repository.completePartiallyAndDeferHistory(
                sourceId, connectionId, null, now, now.minusSeconds(1)));
            var jobs = new TradingJournalJobRepository(jdbc,
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()),
                java.time.Duration.ofSeconds(120), java.time.Duration.ofSeconds(20));
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try (var workers = Executors.newFixedThreadPool(2)) {
                java.util.concurrent.Callable<Boolean> claim = () -> {
                    ready.countDown();
                    start.await();
                    return jobs.claimNext(UUID.randomUUID().toString()).isPresent();
                };
                var first = workers.submit(claim);
                var second = workers.submit(claim);
                assertThat(ready.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                start.countDown();
                assertThat(List.of(first.get(10, java.util.concurrent.TimeUnit.SECONDS),
                    second.get(10, java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
            } finally {
                start.countDown();
            }
            assertThat(repository.findActiveJobId(connectionId)).contains(historyId);
        });
    }

    @Test
    void migrationPreservesExistingQuotaWaitAndCreatesSeparateHistoryWithoutResettingUsage() throws Exception {
        withSchema("49", (jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a");
            Instant from = Instant.parse("2020-09-21T00:00:00Z");
            Instant to = Instant.parse("2026-09-21T00:00:00Z");
            UUID sourceId = UUID.randomUUID();
            repository.createJob(sourceId, connectionId, "INITIAL", from, to);
            repository.createDownloadWindows(sourceId, List.of(
                new DownloadWindow("TRADE", from, from.plusSeconds(1000)),
                new DownloadWindow("INCOME", from, from.plusSeconds(1000))));
            repository.updateDownload(sourceId, "INCOME", from, "stored-download", "IMPORTED");
            jdbc.update("update trading_sync_job set status = 'WAITING_QUOTA' where id = ?", sourceId);
            repository.reserveArchiveRequest(connectionId, "TRADE", to);
            String schema = jdbc.queryForObject("select current_schema()", String.class);
            Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate();

            assertThat(repository.findJob(connectionId, sourceId).orElseThrow().status()).isEqualTo("PARTIALLY_COMPLETED");
            var history = repository.findHistoryBackfill(connectionId).orElseThrow();
            assertThat(history.id()).isNotEqualTo(sourceId);
            assertThat(history.remainingWindows()).isEqualTo(1);
            assertThat(history.retryAt()).isNotNull();
            assertThat(repository.findDownloadWindows(sourceId)).hasSize(2);
            assertThat(repository.findDownloadWindows(history.id())).hasSize(1);
            assertThat(repository.findCoverageDownloadWindows(history.id())).hasSize(2)
                .anySatisfy(window -> assertThat(window.status()).isEqualTo("IMPORTED"));
            assertThat(jdbc.queryForObject("select count(*) from trading_archive_request_usage", Integer.class)).isEqualTo(1);
            assertThat(repository.findActiveJobId(connectionId)).isEmpty();
        });
    }

    @Test
    void combinedLedgerAndWalletCapsAreExactAndUserScoped() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionA = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            long connectionB = repository.upsertConnection(
                2L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8}, "b", "alias-b"
            );
            Instant cutoff = Instant.parse("2025-09-21T00:00:00Z");
            jdbc.update("""
                insert into trading_ledger_event (
                    connection_id, exchange_transaction_id, event_type, income_type, asset,
                    amount, occurred_at_epoch_ms, occurred_at, created_at
                )
                select ?, value, 'OTHER', 'TEST', 'USDT', 1, value,
                       timestamptz '2026-01-01T00:00:00Z' + value * interval '1 millisecond', now()
                from generate_series(1, 50001) value
                """, connectionA);
            jdbc.update("""
                insert into trading_wallet_transaction (
                    connection_id, direction, exchange_record_id, asset, amount, withdrawal_fee,
                    network, status_original, status_normalized, tx_id, occurred_at, completed_at,
                    created_at, updated_at
                )
                select ?, 'DEPOSIT', 'wallet-' || value, 'USDT', 1, null,
                       'ETH', '1', 'COMPLETED', 'tx-' || value,
                       timestamptz '2026-02-01T00:00:00Z' + value * interval '1 millisecond', null,
                       now(), now()
                from generate_series(1, 50000) value
                """, connectionA);
            jdbc.update("""
                insert into trading_wallet_transaction (
                    connection_id, direction, exchange_record_id, asset, amount, status_original,
                    status_normalized, occurred_at, created_at, updated_at
                ) values (?, 'DEPOSIT', 'old', 'USDT', 1, '1', 'COMPLETED',
                          timestamptz '2025-01-01T00:00:00Z', now(), now()),
                         (?, 'DEPOSIT', 'other-user', 'USDT', 1, '1', 'COMPLETED',
                          timestamptz '2026-01-01T00:00:00Z', now(), now())
                """, connectionA, connectionB);

            DriverManagerDataSource dataSource = (DriverManagerDataSource) jdbc.getDataSource();
            TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            transactions.executeWithoutResult(ignored ->
                repository.pruneFinancialEvents(connectionA, cutoff, 100_000)
            );
            assertThat(financialCount(jdbc, connectionA)).isEqualTo(100_000);
            assertThat(walletCount(jdbc, connectionB)).isOne();
            assertThat(jdbc.queryForObject("""
                select count(*) from trading_wallet_transaction
                where connection_id = ? and exchange_record_id = 'old'
                """, Integer.class, connectionA)).isZero();

            transactions.executeWithoutResult(ignored ->
                repository.pruneFinancialEvents(connectionA, cutoff, 15_000)
            );
            assertThat(financialCount(jdbc, connectionA)).isEqualTo(15_000);
            assertThat(walletCount(jdbc, connectionB)).isOne();

            List<String> columns = jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_schema = current_schema() and table_name = 'trading_wallet_transaction'
                """, String.class);
            assertThat(columns).doesNotContain("address", "address_tag");
        });
    }

    @Test
    void fillPruneAndEpisodeRebuildRollBackTogetherThenKeepWholeRecentEpisodes() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            saveRoundTrip(repository, connectionId, 10L, Instant.parse("2026-01-01T00:00:00Z"));
            saveRoundTrip(repository, connectionId, 20L, Instant.parse("2026-02-01T00:00:00Z"));
            saveRoundTrip(repository, connectionId, 30L, Instant.parse("2026-03-01T00:00:00Z"));
            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            repository.replaceEpisodes(connectionId, reconstructor.reconstruct(repository.findAllFills(connectionId)), Map.of());
            assertThat(fillCount(jdbc, connectionId)).isEqualTo(6);
            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3);

            DriverManagerDataSource dataSource = (DriverManagerDataSource) jdbc.getDataSource();
            TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            TradingJournalRepository failing = new TradingJournalRepository(jdbc) {
                @Override
                public void replaceEpisodes(
                    long ignoredConnectionId,
                    List<PositionEpisodeReconstructor.EpisodeDraft> ignoredEpisodes,
                    Map<Integer, BigDecimal> ignoredFunding
                ) {
                    throw new IllegalStateException("forced rebuild failure");
                }
            };
            JournalPolicy policy = new JournalPolicy(JournalTier.FREE, 1, 4, 15_000);
            TradingJournalRetentionService failingService = retentionService(failing, reconstructor);

            assertThatThrownBy(() -> transactions.executeWithoutResult(ignored ->
                failingService.applyAndRebuild(connectionId, policy, Instant.parse("2026-09-21T00:00:00Z"))
            )).isInstanceOf(IllegalStateException.class);
            assertThat(fillCount(jdbc, connectionId)).isEqualTo(6);
            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3);

            TradingJournalRetentionService service = retentionService(repository, reconstructor);
            transactions.executeWithoutResult(ignored ->
                service.applyAndRebuild(connectionId, policy, Instant.parse("2026-09-21T00:00:00Z"))
            );
            assertThat(fillCount(jdbc, connectionId)).isEqualTo(4);
            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(2);
        });
    }

    @Test
    void importantEpisodeAndItsFundingSurviveDateAndFillCapsWithoutConsumingOrdinaryCaps() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            Instant importantOpenedAt = Instant.parse("2024-01-01T00:00:00Z");
            repository.saveFills(connectionId, List.of(
                hedgeFill(10L, "BUY", "LONG", BigDecimal.ZERO, importantOpenedAt),
                hedgeFill(11L, "SELL", "LONG", BigDecimal.ONE, importantOpenedAt.plusSeconds(60)),
                hedgeFill(12L, "SELL", "SHORT", BigDecimal.ZERO, importantOpenedAt),
                hedgeFill(13L, "BUY", "SHORT", BigDecimal.ONE, importantOpenedAt.plusSeconds(60))
            ));
            saveRoundTrip(repository, connectionId, 20L, Instant.parse("2026-02-01T00:00:00Z"));
            saveRoundTrip(repository, connectionId, 30L, Instant.parse("2026-03-01T00:00:00Z"));
            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            repository.replaceEpisodes(
                connectionId, reconstructor.reconstruct(repository.findAllFills(connectionId)), Map.of()
            );
            long importantEpisodeId = jdbc.queryForObject("""
                select id from trading_position_episode
                where connection_id = ? and opened_at = ? and direction = 'LONG'
                """, Long.class, connectionId, java.sql.Timestamp.from(importantOpenedAt));
            repository.updateMemo(connectionId, importantEpisodeId, "keep all user state");
            repository.updateEpisodeState(connectionId, importantEpisodeId, true, true);
            jdbc.update("""
                insert into trading_ledger_event (
                    connection_id, exchange_transaction_id, event_type, income_type, asset, symbol,
                    amount, occurred_at_epoch_ms, occurred_at, created_at
                ) values
                    (?, 101, 'FUNDING_FEE', 'FUNDING_FEE', 'USDT', 'BTCUSDT', -0.25, ?, ?, now()),
                    (?, 102, 'OTHER', 'TEST', 'USDT', null, 1, ?, ?, now()),
                    (?, 103, 'OTHER', 'TEST', 'USDT', null, 1, ?, ?, now())
                """,
                connectionId, importantOpenedAt.plusSeconds(30).toEpochMilli(),
                java.sql.Timestamp.from(importantOpenedAt.plusSeconds(30)),
                connectionId, Instant.parse("2026-02-01T00:00:00Z").toEpochMilli(),
                java.sql.Timestamp.from(Instant.parse("2026-02-01T00:00:00Z")),
                connectionId, Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(),
                java.sql.Timestamp.from(Instant.parse("2026-03-01T00:00:00Z"))
            );

            DriverManagerDataSource dataSource = (DriverManagerDataSource) jdbc.getDataSource();
            TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            JournalPolicy policy = new JournalPolicy(JournalTier.FREE, 1, 2, 1);
            TradingJournalRetentionService service = retentionService(repository, reconstructor);
            transactions.executeWithoutResult(ignored ->
                service.applyAndRebuild(connectionId, policy, Instant.parse("2026-09-21T00:00:00Z"))
            );

            assertThat(fillCount(jdbc, connectionId)).isEqualTo(6);
            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3);
            assertThat(repository.findEpisode(connectionId, importantEpisodeId)).get().satisfies(episode -> {
                assertThat(episode.memo()).isEqualTo("keep all user state");
                assertThat(episode.important()).isTrue();
                assertThat(episode.hidden()).isTrue();
                assertThat(episode.fundingFee()).isEqualByComparingTo("-0.125");
                assertThat(episode.netPnl()).isEqualByComparingTo("0.875");
            });
            assertThat(jdbc.queryForObject(
                "select count(*) from trading_ledger_event where connection_id = ?",
                Integer.class,
                connectionId
            )).isEqualTo(2);
            assertThat(jdbc.queryForObject("""
                select count(*) from trading_ledger_event
                where connection_id = ? and exchange_transaction_id = 101
                """, Integer.class, connectionId)).isOne();
        });
    }

    @Test
    void freeAdminAndPaidImportantEpisodeTransitionsAreUnlimited() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            Instant openedAt = Instant.parse("2026-01-01T00:00:00Z");
            for (int index = 0; index < 102; index++) {
                saveRoundTrip(repository, connectionId, 1_000L + index * 2L, openedAt.plusSeconds(index * 120L));
            }
            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            repository.replaceEpisodes(
                connectionId, reconstructor.reconstruct(repository.findAllFills(connectionId)), Map.of()
            );
            List<Long> episodeIds = jdbc.queryForList("""
                select id from trading_position_episode where connection_id = ? order by opened_at
                """, Long.class, connectionId);
            for (int index = 0; index < 99; index++) {
                repository.updateEpisodeState(connectionId, episodeIds.get(index), true, null);
            }

            DriverManagerDataSource dataSource = (DriverManagerDataSource) jdbc.getDataSource();
            DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
            TradingJournalPolicyService policyService = new TradingJournalPolicyService(
                repository, Clock.fixed(Instant.parse("2026-09-21T00:00:00Z"), java.time.ZoneOffset.UTC)
            );
            TradingJournalQueryService query = new TradingJournalQueryService(
                repository, new tools.jackson.databind.ObjectMapper(),
                new PositionEpisodeActionAggregator(), policyService,
                Clock.fixed(Instant.parse("2026-09-21T00:00:00Z"), java.time.ZoneOffset.UTC)
            );
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var first = executor.submit(() -> updateImportant(
                    transactionManager, query, episodeIds.get(99), ready, start
                ));
                var second = executor.submit(() -> updateImportant(
                    transactionManager, query, episodeIds.get(100), ready, start
                ));
                ready.await();
                start.countDown();
                List<Object> results = List.of(first.get(), second.get());
                assertThat(results).allMatch(result -> !(result instanceof RuntimeException));
            }
            assertThat(repository.countImportantEpisodes(connectionId)).isEqualTo(101);

            jdbc.update("update user_account set role = 'ADMIN' where id = 1");
            TransactionTemplate transactions = new TransactionTemplate(transactionManager);
            transactions.executeWithoutResult(ignored ->
                query.updateEpisodeState(1L, episodeIds.get(99), true, null)
            );
            transactions.executeWithoutResult(ignored ->
                query.updateEpisodeState(1L, episodeIds.get(100), true, null)
            );
            assertThat(repository.countImportantEpisodes(connectionId)).isEqualTo(101);

            jdbc.update("update user_account set role = 'USER' where id = 1");
            jdbc.update("""
                insert into trading_journal_entitlement (
                    user_account_id, tier, valid_from, valid_until, source,
                    updated_by_user_account_id, created_at, updated_at
                ) values (1, 'PAID', timestamptz '2026-01-01T00:00:00Z', null, 'TEST', 1, now(), now())
                """);
            transactions.executeWithoutResult(ignored ->
                query.updateEpisodeState(1L, episodeIds.get(101), true, null)
            );
            assertThat(repository.countImportantEpisodes(connectionId)).isEqualTo(102);
        });
    }

    @Test
    void retentionWaitsForPreferenceUpdateAndPreservesTheNewImportantState() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            Instant openedAt = Instant.parse("2024-01-01T00:00:00Z");
            saveRoundTrip(repository, connectionId, 10L, openedAt);
            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            repository.replaceEpisodes(
                connectionId, reconstructor.reconstruct(repository.findAllFills(connectionId)), Map.of()
            );
            long episodeId = jdbc.queryForObject(
                "select id from trading_position_episode where connection_id = ?",
                Long.class,
                connectionId
            );
            DriverManagerDataSource dataSource = (DriverManagerDataSource) jdbc.getDataSource();
            DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
            TradingJournalRetentionService service = retentionService(repository, reconstructor);
            JournalPolicy policy = new JournalPolicy(JournalTier.FREE, 1, 10_000, 15_000);
            CountDownLatch stateUpdated = new CountDownLatch(1);
            CountDownLatch allowCommit = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var preference = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(ignored -> {
                        repository.lockUserAccount(1L);
                        repository.lockConnection(connectionId);
                        repository.updateEpisodeState(connectionId, episodeId, true, true);
                        stateUpdated.countDown();
                        try {
                            allowCommit.await();
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    }));
                stateUpdated.await();
                var retention = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(ignored -> service.applyAndRebuild(
                        connectionId, policy, Instant.parse("2026-09-21T00:00:00Z")
                    )));
                Thread.sleep(200);
                assertThat(retention.isDone()).isFalse();
                allowCommit.countDown();
                preference.get();
                retention.get();
            }

            assertThat(repository.findEpisode(connectionId, episodeId)).get().satisfies(episode -> {
                assertThat(episode.important()).isTrue();
                assertThat(episode.hidden()).isTrue();
            });
            assertThat(fillCount(jdbc, connectionId)).isEqualTo(2);
        });
    }

    @Test
    void backfillOpeningFillChangeMovesPreferencesRemovesStaleFlipAndPreservesFunding() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a", "alias-a"
            );
            Instant openedAt = Instant.parse("2024-01-01T00:00:00Z");
            repository.saveFills(connectionId, List.of(
                fillWithQuantity(20L, "BUY", "BOTH", "1", BigDecimal.ZERO, openedAt.plusSeconds(10)),
                fillWithQuantity(21L, "SELL", "BOTH", "2", BigDecimal.ONE, openedAt.plusSeconds(20)),
                hedgeFill(30L, "BUY", "LONG", BigDecimal.ZERO, openedAt.plusSeconds(3_600)),
                hedgeFill(31L, "SELL", "LONG", BigDecimal.ONE, openedAt.plusSeconds(3_660))
            ));
            jdbc.update("""
                insert into trading_ledger_event (
                    connection_id, exchange_transaction_id, event_type, income_type, asset, symbol,
                    amount, occurred_at_epoch_ms, occurred_at, created_at
                ) values (?, 201, 'FUNDING_FEE', 'FUNDING_FEE', 'USDT', 'BTCUSDT', -0.25, ?, ?, now())
                """, connectionId, openedAt.plusSeconds(15).toEpochMilli(),
                java.sql.Timestamp.from(openedAt.plusSeconds(15)));
            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            var initialDrafts = reconstructor.reconstruct(repository.findAllFills(connectionId));
            int importantIndex = java.util.stream.IntStream.range(0, initialDrafts.size())
                .filter(index -> "BOTH".equals(initialDrafts.get(index).positionKey())
                    && "LONG".equals(initialDrafts.get(index).direction()))
                .findFirst().orElseThrow();
            repository.replaceEpisodes(connectionId, initialDrafts, Map.of(importantIndex, new BigDecimal("-0.25")));
            long oldImportantId = jdbc.queryForObject("""
                select id from trading_position_episode
                where connection_id = ? and position_key = 'BOTH' and direction = 'LONG'
                """, Long.class, connectionId);
            long staleFlipId = jdbc.queryForObject("""
                select id from trading_position_episode
                where connection_id = ? and position_key = 'BOTH' and direction = 'SHORT'
                """, Long.class, connectionId);
            long hedgeId = jdbc.queryForObject("""
                select id from trading_position_episode
                where connection_id = ? and position_key = 'LONG' and direction = 'LONG'
                """, Long.class, connectionId);
            repository.updateMemo(connectionId, oldImportantId, "backfill preference");
            repository.updateEpisodeState(connectionId, oldImportantId, true, true);
            repository.updateMemo(connectionId, hedgeId, "separate hedge");

            repository.saveFills(connectionId, List.of(
                fillWithQuantity(10L, "BUY", "BOTH", "1", BigDecimal.ZERO, openedAt)
            ));
            DriverManagerDataSource dataSource = (DriverManagerDataSource) jdbc.getDataSource();
            TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            TradingJournalRetentionService service = retentionService(repository, reconstructor);
            transactions.executeWithoutResult(ignored -> service.applyAndRebuild(
                connectionId,
                new JournalPolicy(JournalTier.FREE, 1, 100, 100),
                Instant.parse("2024-09-21T00:00:00Z")
            ));

            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(2);
            assertThat(repository.findEpisode(connectionId, oldImportantId)).isEmpty();
            assertThat(repository.findEpisode(connectionId, staleFlipId)).isEmpty();
            long canonicalId = jdbc.queryForObject("""
                select id from trading_position_episode
                where connection_id = ? and position_key = 'BOTH' and direction = 'LONG'
                """, Long.class, connectionId);
            assertThat(canonicalId).isNotEqualTo(oldImportantId);
            assertThat(repository.findEpisode(connectionId, canonicalId)).get().satisfies(episode -> {
                assertThat(episode.memo()).isEqualTo("backfill preference");
                assertThat(episode.important()).isTrue();
                assertThat(episode.hidden()).isTrue();
                assertThat(episode.fundingFee()).isEqualByComparingTo("-0.25");
                assertThat(episode.netPnl()).isEqualByComparingTo("0.75");
            });
            assertThat(repository.findEpisode(connectionId, hedgeId)).get().satisfies(episode -> {
                assertThat(episode.memo()).isEqualTo("separate hedge");
                assertThat(episode.important()).isFalse();
                assertThat(episode.hidden()).isFalse();
            });
            assertThat(jdbc.queryForObject("""
                select count(*) from trading_ledger_event
                where connection_id = ? and exchange_transaction_id = 201
                """, Integer.class, connectionId)).isOne();
        });
    }

    private Object updateImportant(
        DataSourceTransactionManager transactionManager,
        TradingJournalQueryService query,
        long episodeId,
        CountDownLatch ready,
        CountDownLatch start
    ) throws InterruptedException {
        ready.countDown();
        start.await();
        try {
            return new TransactionTemplate(transactionManager).execute(ignored ->
                query.updateEpisodeState(1L, episodeId, true, null)
            );
        } catch (RuntimeException exception) {
            return exception;
        }
    }

    private TradingJournalRetentionService retentionService(
        TradingJournalRepository repository,
        PositionEpisodeReconstructor reconstructor
    ) {
        return new TradingJournalRetentionService(
            repository, reconstructor, new TradingJournalFillRetentionPolicy(),
            new TradingJournalPolicyService(repository, Clock.systemUTC())
        );
    }

    private void saveRoundTrip(
        TradingJournalRepository repository,
        long connectionId,
        long firstTradeId,
        Instant openedAt
    ) {
        repository.saveFills(connectionId, List.of(
            fill(firstTradeId, "BUY", BigDecimal.ZERO, openedAt),
            fill(firstTradeId + 1, "SELL", BigDecimal.ONE, openedAt.plusSeconds(60))
        ));
    }

    private ImportedFill fill(long tradeId, String side, BigDecimal realizedPnl, Instant at) {
        return new ImportedFill(
            tradeId, tradeId + 100_000, "BTCUSDT", side, "BOTH", new BigDecimal("100"),
            BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO, "USDT", realizedPnl,
            at.toEpochMilli(), false
        );
    }

    private ImportedFill hedgeFill(
        long tradeId,
        String side,
        String positionSide,
        BigDecimal realizedPnl,
        Instant at
    ) {
        return fillWithQuantity(tradeId, side, positionSide, "1", realizedPnl, at);
    }

    private ImportedFill fillWithQuantity(
        long tradeId,
        String side,
        String positionSide,
        String quantity,
        BigDecimal realizedPnl,
        Instant at
    ) {
        BigDecimal parsedQuantity = new BigDecimal(quantity);
        return new ImportedFill(
            tradeId, tradeId + 100_000, "BTCUSDT", side, positionSide, new BigDecimal("100"),
            parsedQuantity, new BigDecimal("100").multiply(parsedQuantity), BigDecimal.ZERO,
            "USDT", realizedPnl, at.toEpochMilli(), false
        );
    }

    private int financialCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject("""
            select (select count(*) from trading_ledger_event where connection_id = ?)
                 + (select count(*) from trading_wallet_transaction where connection_id = ?)
            """, Integer.class, connectionId, connectionId);
    }

    private int walletCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject(
            "select count(*) from trading_wallet_transaction where connection_id = ?",
            Integer.class,
            connectionId
        );
    }

    private int fillCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject(
            "select count(*) from trading_fill where connection_id = ?", Integer.class, connectionId
        );
    }

    private int episodeCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject(
            "select count(*) from trading_position_episode where connection_id = ?", Integer.class, connectionId
        );
    }

    private void withSchema(Scenario scenario) throws Exception {
        withSchema("latest", scenario);
    }

    private void withSchema(String target, Scenario scenario) throws Exception {
        String schema = "trading_retention_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .target(target)
            .cleanDisabled(false)
            .load();
        try {
            flyway.migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                connection.setSchema(schema);
                statement.executeUpdate("""
                    insert into user_account (
                        id, google_sub, email, email_verified, nickname, name, status, role,
                        last_login_at, created_at, updated_at
                    ) values
                        (1, 'sub-a', 'a@example.com', true, 'journal-a', 'User A', 'ACTIVE', 'USER',
                            now(), now(), now()),
                        (2, 'sub-b', 'b@example.com', true, 'journal-b', 'User B', 'ACTIVE', 'USER',
                            now(), now(), now())
                    """);
                statement.executeUpdate("""
                    insert into market_symbol (
                        id, exchange, market_type, symbol, quote_asset, status, listing_id, display_name,
                        asset_class, instrument_type, product_form, created_at, updated_at, first_seen_at, last_seen_at
                    ) values (
                        1, 'BINANCE', 'USD_M_FUTURES', 'BTCUSDT', 'USDT', 'TRADING',
                        'binance-perp-btcusdt', 'BTC/USDT Perp', 'crypto', 'perpetual_future', 'derivative',
                        now(), now(), now(), now())
                    """);
            }
            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            );
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            scenario.run(jdbc, new TradingJournalRepository(jdbc));
        } finally {
            flyway.clean();
        }
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        );
    }

    private String schemaUrl(String url, String schema) {
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }

    @FunctionalInterface
    private interface Scenario {
        void run(JdbcTemplate jdbc, TradingJournalRepository repository) throws Exception;
    }
}
