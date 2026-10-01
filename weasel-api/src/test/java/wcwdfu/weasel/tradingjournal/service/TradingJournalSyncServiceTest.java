package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionCoverageRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindowRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.UnidentifiedConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceJournalClientException;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUnsafeApiKeyPermissionsException;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.InstantRange;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceWalletUserDataClient;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint;
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException;
import wcwdfu.weasel.tradingjournal.security.TradingCredentialCipher;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;

class TradingJournalSyncServiceTest {

    @Test
    void refusesUnsafeKeyBeforeSavingConnectionAndReportsEnabledPermissions() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        BinanceWalletUserDataClient walletClient = mock(BinanceWalletUserDataClient.class);
        TradingJournalSyncService service = service(repository, testCipher(), mock(BinanceUsdmUserDataClient.class),
            walletClient, mock(TradingJournalPolicyService.class), mock(TradingJournalRetentionService.class),
            new AtomicReference<>());
        doThrow(new BinanceUnsafeApiKeyPermissionsException(List.of("enableWithdrawals")))
            .when(walletClient).validateReadOnlyPermission(any());

        assertThatThrownBy(() -> service.connect(7L, "key", "secret"))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("BINANCE_API_KEY_UNSAFE_PERMISSIONS");
                assertThat(exception.getDetails()).containsEntry("enabledPermissions", List.of("enableWithdrawals"));
            });
        verify(repository, never()).upsertConnection(anyLong(), any(), any(), any(), any(), anyString(), anyString());
    }

    @Test
    void refusesSyncStartWhenPermissionsChangedWithoutCreatingAJob() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        BinanceWalletUserDataClient walletClient = mock(BinanceWalletUserDataClient.class);
        TradingCredentialCipher cipher = mock(TradingCredentialCipher.class);
        connection(repository, null);
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key", "secret");
        doThrow(new BinanceUnsafeApiKeyPermissionsException(List.of("enableFutures")))
            .when(walletClient).validateReadOnlyPermission(any());
        TradingJournalSyncService service = service(repository, cipher, mock(BinanceUsdmUserDataClient.class),
            walletClient, mock(TradingJournalPolicyService.class), mock(TradingJournalRetentionService.class),
            new AtomicReference<>());

        assertThatThrownBy(() -> service.start(7L, Instant.now()))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("BINANCE_API_KEY_UNSAFE_PERMISSIONS");
                assertThat(exception.getDetails()).containsEntry("enabledPermissions", List.of("enableFutures"));
            });
        verify(repository, never()).createQueuedJob(any(), anyLong(), anyString(), any(), any(), any(), any());
    }

    @Test
    void stopsRunningSyncWhenPermissionsChangeBeforeImport() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        BinanceWalletUserDataClient walletClient = mock(BinanceWalletUserDataClient.class);
        TradingCredentialCipher cipher = mock(TradingCredentialCipher.class);
        BinanceUsdmUserDataClient client = mock(BinanceUsdmUserDataClient.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        ConnectionRecord connected = connection(repository, null);
        when(repository.findConnectionById(connected.id())).thenReturn(Optional.of(connected));
        when(repository.findConnectionCoverage(connected.id())).thenReturn(new ConnectionCoverageRecord(null, null, null));
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000));
        when(policyService.cutoff(any(), any())).thenReturn(now.minus(Duration.ofDays(365)));
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key", "secret");
        doNothing().doNothing().doThrow(new BinanceUnsafeApiKeyPermissionsException(List.of("enableWithdrawals")))
            .when(walletClient).validateReadOnlyPermission(any());
        TradingJournalSyncService service = service(repository, cipher, client, walletClient, policyService,
            mock(TradingJournalRetentionService.class), submitted);

        UUID jobId = service.start(7L, now);
        submitted.get().run();

        verify(repository).failJob(jobId, "BINANCE_API_KEY_UNSAFE_PERMISSIONS", List.of("enableWithdrawals"));
        verify(client, never()).requestArchive(anyString(), anyLong(), anyLong(), any());
        verify(walletClient, never()).deposits(any(), any(), any());
    }

    @Test
    void anotherUserCannotConnectTheSameBinanceAccountWithADifferentApiKey() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        BinanceUsdmUserDataClient client = mock(BinanceUsdmUserDataClient.class);
        TradingJournalSyncService service = service(repository, testCipher(), client,
            mock(BinanceWalletUserDataClient.class), mock(TradingJournalPolicyService.class),
            mock(TradingJournalRetentionService.class), new AtomicReference<>());
        when(client.accountAlias(any())).thenReturn("SgsR");
        when(repository.upsertConnection(anyLong(), any(), any(), any(), any(), anyString(), anyString()))
            .thenThrow(new DuplicateKeyException("duplicate account alias"));

        assertThatThrownBy(() -> service.connect(7L, "another-api-key", "secret"))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(org.springframework.http.HttpStatus.CONFLICT);
                assertThat(exception.getCode()).isEqualTo("TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED");
                assertThat(exception.getDetails()).isEmpty();
                assertThat(exception.getMessage()).doesNotContain("SgsR", "another-api-key");
            });
    }

    @Test
    void resolvesAnExistingUnidentifiedConnectionBeforeRegisteringAnotherUser() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        BinanceUsdmUserDataClient client = mock(BinanceUsdmUserDataClient.class);
        TradingCredentialCipher cipher = testCipher();
        var oldKey = cipher.encrypt("old-api-key");
        var oldSecret = cipher.encrypt("old-secret");
        when(repository.findUnidentifiedActiveConnections(7L)).thenReturn(List.of(
            new UnidentifiedConnectionRecord(9L, "old-fingerprint", oldKey.ciphertext(), oldKey.iv(),
                oldSecret.ciphertext(), oldSecret.iv())
        ));
        when(client.accountAlias(any())).thenReturn("SgsR");
        when(repository.upsertConnection(anyLong(), any(), any(), any(), any(), anyString(), anyString()))
            .thenReturn(10L);
        TradingJournalSyncService service = service(repository, cipher, client,
            mock(BinanceWalletUserDataClient.class), mock(TradingJournalPolicyService.class),
            mock(TradingJournalRetentionService.class), new AtomicReference<>());

        assertThat(service.connect(7L, "new-api-key", "new-secret")).isEqualTo(10L);

        verify(repository).identifyActiveConnection(9L, "old-fingerprint", "SgsR");
        verify(repository).upsertConnection(anyLong(), any(), any(), any(), any(), anyString(),
            org.mockito.ArgumentMatchers.eq("SgsR"));
    }

    @Test
    void unknownExistingAccountIdentityFailsClosed() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        BinanceUsdmUserDataClient client = mock(BinanceUsdmUserDataClient.class);
        when(client.accountAlias(any())).thenReturn("SgsR");
        when(repository.findUnidentifiedActiveConnections(7L)).thenReturn(List.of(
            new UnidentifiedConnectionRecord(9L, "old-fingerprint", null, null, null, null)
        ));
        TradingJournalSyncService service = service(repository, testCipher(), client,
            mock(BinanceWalletUserDataClient.class), mock(TradingJournalPolicyService.class),
            mock(TradingJournalRetentionService.class), new AtomicReference<>());

        assertThatThrownBy(() -> service.connect(7L, "new-api-key", "new-secret"))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
                assertThat(exception.getCode()).isEqualTo("TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE");
            });
        verify(repository, never()).upsertConnection(anyLong(), any(), any(), any(), any(), anyString(), anyString());
    }

    @Test
    void initialThreeYearsUseYearlyArchivesAndEightyNineDayWalletWindows() {
        TradingJournalSyncService service = new TradingJournalSyncService(
            mock(TradingJournalRepository.class),
            mock(TradingCredentialCipher.class),
            mock(BinanceUsdmUserDataClient.class),
            mock(BinanceWalletUserDataClient.class),
            mock(TradingJournalPolicyService.class),
            mock(TradingJournalRetentionService.class),
            execution(),
            1,
            Duration.ZERO, checkpoints()
        );
        Instant from = Instant.parse("2023-09-20T02:00:00Z");
        Instant to = Instant.parse("2026-09-20T02:00:00Z");

        List<DownloadWindow> windows = service.windows(from, to, true);

        assertThat(windows.stream().filter(window -> "TRADE".equals(window.kind())))
            .hasSize(3);
        assertThat(windows.stream().filter(window -> "INCOME".equals(window.kind())))
            .hasSize(3);
        assertThat(windows.stream().filter(window -> "DEPOSIT".equals(window.kind())))
            .hasSize(13);
        assertThat(windows.stream().filter(window -> "WITHDRAWAL".equals(window.kind())))
            .hasSize(13);
        assertThat(windows).isSortedAccordingTo(
            java.util.Comparator.comparing(DownloadWindow::to).reversed()
                .thenComparing(DownloadWindow::kind)
        );
        List<DownloadWindow> trade = windows.stream().filter(window -> "TRADE".equals(window.kind())).toList();
        assertThat(trade.getFirst().to()).isEqualTo(to);
        assertThat(trade.get(1).to()).isEqualTo(trade.getFirst().from().minusMillis(1));
        assertThat(trade.get(2).to()).isEqualTo(trade.get(1).from().minusMillis(1));
        assertThat(trade.getLast().from()).isEqualTo(from);
        List<DownloadWindow> deposits = windows.stream()
            .filter(window -> "DEPOSIT".equals(window.kind()))
            .toList();
        assertThat(deposits.getFirst().to()).isEqualTo(to);
        assertThat(deposits.get(1).to()).isEqualTo(deposits.getFirst().from().minusMillis(1));
        assertThat(deposits.getLast().from()).isEqualTo(from);
        assertThat(deposits.getLast().to()).isEqualTo(from.plus(Duration.ofDays(89)).minusMillis(1));
    }

    @Test
    void paidSixYearsCreateSixArchivesPerKind() {
        TradingJournalSyncService service = service(mock(TradingJournalRepository.class),
            mock(TradingCredentialCipher.class), mock(BinanceUsdmUserDataClient.class),
            mock(BinanceWalletUserDataClient.class), mock(TradingJournalPolicyService.class),
            mock(TradingJournalRetentionService.class), new AtomicReference<>());
        Instant from = Instant.parse("2020-09-21T00:00:00Z");
        Instant to = Instant.parse("2026-09-21T00:00:00Z");

        List<DownloadWindow> windows = service.windows(from, to, true);

        List<DownloadWindow> trade = windows.stream()
            .filter(window -> "TRADE".equals(window.kind())).toList();
        assertThat(trade).hasSize(6);
        assertThat(windows.stream().filter(window -> "INCOME".equals(window.kind()))).hasSize(6);
        assertThat(trade.getFirst().to()).isEqualTo(to);
        assertThat(trade.subList(0, 5).getLast().from())
            .isEqualTo(Instant.parse("2021-09-21T00:00:00Z"));
        assertThat(trade.getLast().from()).isEqualTo(from);
    }

    @Test
    void failedInitialSyncResumesExistingWindowsWithoutRequestingDuplicateArchives() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = new TradingJournalSyncService(
            repository,
            mock(TradingCredentialCipher.class),
            mock(BinanceUsdmUserDataClient.class),
            mock(BinanceWalletUserDataClient.class),
            policyService,
            mock(TradingJournalRetentionService.class),
            execution(),
            1,
            Duration.ZERO, checkpoints()
        );
        long userId = 7L;
        long connectionId = 9L;
        UUID failedJobId = UUID.randomUUID();
        Instant now = Instant.parse("2026-09-20T02:00:00Z");
        when(repository.findConnection(userId)).thenReturn(Optional.of(new ConnectionRecord(
            connectionId, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4},
            "fingerprint", "ACTIVE", null, now.minusSeconds(10)
        )));
        when(repository.findActiveJobId(connectionId)).thenReturn(Optional.empty());
        when(repository.findConnectionCoverage(connectionId)).thenReturn(
            new ConnectionCoverageRecord(null, null, null)
        );
        JournalPolicy paid = new JournalPolicy(JournalTier.PAID, 3, 50_000, 100_000);
        Instant cutoff = Instant.parse("2023-09-20T02:00:00Z");
        when(policyService.resolve(userId)).thenReturn(paid);
        when(policyService.cutoff(paid, now)).thenReturn(cutoff);
        when(repository.findLatestFailedFullJobId(connectionId, "INITIAL"))
            .thenReturn(Optional.of(failedJobId));
        when(repository.resumeJob(failedJobId, now)).thenReturn(true);
        List<DownloadWindowRecord> existing = List.of(new DownloadWindowRecord(
            "TRADE", cutoff, now, "download-id", "POLLING", 2, null
        ));
        when(repository.findDownloadWindows(failedJobId)).thenReturn(existing);

        UUID result = service.start(userId, now);

        assertThat(result).isEqualTo(failedJobId);
        assertThat(submitted.get()).isNull();
        verify(repository).resumeJob(failedJobId, now);
    }

    @Test
    void freeToPaidUpgradeBackfillsOnlyTheMissingSixYearRange() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = service(
            repository, mock(TradingCredentialCipher.class), mock(BinanceUsdmUserDataClient.class),
            mock(BinanceWalletUserDataClient.class), policyService,
            mock(TradingJournalRetentionService.class), submitted
        );
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        Instant cutoff = Instant.parse("2020-09-21T00:00:00Z");
        Instant existingFrom = Instant.parse("2025-09-20T00:00:00Z");
        connection(repository, now.minusSeconds(60));
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(
            "FREE", existingFrom, now.minusSeconds(60), 3
        ));
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000));
        when(policyService.cutoff(any(), any())).thenReturn(cutoff);
        when(repository.findLatestFailedFullJobId(9L, "BACKFILL")).thenReturn(Optional.empty());

        service.start(7L, now);

        ArgumentCaptor<Instant> from = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> to = ArgumentCaptor.forClass(Instant.class);
        verify(repository).createQueuedJob(any(UUID.class), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq("BACKFILL"), from.capture(), to.capture(), any(), any());
        assertThat(from.getValue()).isEqualTo(cutoff);
        assertThat(to.getValue()).isEqualTo(existingFrom.minusMillis(1));
        assertThat(submitted.get()).isNotNull();
    }

    @Test
    void existingPaidThreeYearConnectionBackfillsWhenRetentionExpands() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = service(repository, mock(TradingCredentialCipher.class),
            mock(BinanceUsdmUserDataClient.class), mock(BinanceWalletUserDataClient.class),
            policyService, mock(TradingJournalRetentionService.class), submitted);
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        Instant cutoff = Instant.parse("2020-09-21T00:00:00Z");
        Instant existingFrom = Instant.parse("2023-09-21T00:00:00Z");
        connection(repository, now.minusSeconds(60));
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(
            "PAID", existingFrom, now.minusSeconds(60), 3
        ));
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000));
        when(policyService.cutoff(any(), any())).thenReturn(cutoff);

        service.start(7L, now);

        verify(repository).createQueuedJob(any(UUID.class), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq("BACKFILL"), org.mockito.ArgumentMatchers.eq(cutoff), org.mockito.ArgumentMatchers.eq(existingFrom.minusMillis(1)), any(), any());
        assertThat(submitted.get()).isNotNull();
    }

    @Test
    void completedPaidSixYearCoverageUsesIncrementalSync() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = service(repository, mock(TradingCredentialCipher.class),
            mock(BinanceUsdmUserDataClient.class), mock(BinanceWalletUserDataClient.class),
            policyService, mock(TradingJournalRetentionService.class), submitted);
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        connection(repository, now.minusSeconds(60));
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(
            "PAID", Instant.parse("2020-09-21T00:00:00Z"), now.minusSeconds(60), 6
        ));
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000));
        when(policyService.cutoff(any(), any())).thenReturn(Instant.parse("2020-09-21T00:00:00Z"));

        service.start(7L, now);

        verify(repository).createQueuedJob(any(UUID.class), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq("INCREMENTAL"), any(), org.mockito.ArgumentMatchers.eq(now), any(), any());
        assertThat(submitted.get()).isNotNull();
    }

    @Test
    void exhaustedArchiveQuotaWaitsWithoutSendingAnotherRequest() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingCredentialCipher cipher = mock(TradingCredentialCipher.class);
        BinanceUsdmUserDataClient client = mock(BinanceUsdmUserDataClient.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = service(repository, cipher, client,
            mock(BinanceWalletUserDataClient.class), policyService,
            mock(TradingJournalRetentionService.class), submitted);
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        ConnectionRecord connected = connection(repository, null);
        when(repository.findConnectionById(9L)).thenReturn(Optional.of(connected));
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(null, null, null));
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000));
        when(policyService.cutoff(any(), any())).thenReturn(Instant.parse("2020-09-21T00:00:00Z"));
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key", "secret");

        UUID jobId = service.start(7L, now);
        submitted.get().run();

        verify(repository).completePartiallyAndDeferHistory(org.mockito.ArgumentMatchers.eq(jobId),
            org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.isNull(),
            org.mockito.ArgumentMatchers.eq(now), any());
        verify(repository, never()).failJob(any(), anyString(), any());
        verify(client, never()).requestArchive(anyString(), anyLong(), anyLong(), any());
    }

    @Test
    void partialInitialSyncFinishesAndHistoryResumesSeparatelyWithoutRefreshingRecentData() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingCredentialCipher cipher = mock(TradingCredentialCipher.class);
        BinanceUsdmUserDataClient client = mock(BinanceUsdmUserDataClient.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        TradingJournalRetentionService retentionService = mock(TradingJournalRetentionService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = service(repository, cipher, client,
            mock(BinanceWalletUserDataClient.class), policyService, retentionService, submitted);
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        Instant oldest = Instant.parse("2020-09-21T00:00:00Z");
        Instant recentFrom = Instant.parse("2021-09-21T00:00:00Z");
        UUID jobId = UUID.randomUUID();
        ConnectionRecord connected = connection(repository, null);
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(null, null, null));
        when(repository.findLatestFailedFullJobId(9L, "INITIAL")).thenReturn(Optional.of(jobId));
        when(repository.resumeJob(jobId, now)).thenReturn(true);
        when(repository.findConnectionById(9L)).thenReturn(Optional.of(connected));
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000));
        when(policyService.cutoff(any(), any())).thenReturn(oldest);
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key", "secret");
        List<DownloadWindowRecord> windows = new java.util.ArrayList<>();
        for (int year = 2025; year >= 2021; year--) {
            Instant from = Instant.parse(year + "-09-21T00:00:00Z");
            Instant to = year == 2025 ? now
                : from.atZone(java.time.ZoneOffset.UTC).plusYears(1).toInstant().minusMillis(1);
            windows.add(new DownloadWindowRecord("INCOME", from, to, "id", "IMPORTED", 1, null));
            windows.add(new DownloadWindowRecord("TRADE", from, to, "id", "IMPORTED", 1, null));
        }
        Instant olderTo = recentFrom.minusMillis(1);
        windows.add(new DownloadWindowRecord("INCOME", oldest, olderTo, null, "REQUESTED", 0, null));
        windows.add(new DownloadWindowRecord("TRADE", oldest, olderTo, null, "REQUESTED", 0, null));
        when(repository.findDownloadWindows(jobId)).thenReturn(windows);
        when(repository.findCoverageDownloadWindows(jobId)).thenReturn(windows);

        assertThat(service.start(7L, now)).isEqualTo(jobId);
        service.run(claim(jobId, "INITIAL", now));

        verify(retentionService).applyAndRebuild(9L, new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000), now);
        ArgumentCaptor<Instant> retryAt = ArgumentCaptor.forClass(Instant.class);
        verify(repository).completePartiallyAndDeferHistory(org.mockito.ArgumentMatchers.eq(jobId),
            org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq(recentFrom),
            org.mockito.ArgumentMatchers.eq(now), retryAt.capture());
        assertThat(retryAt.getValue().atZone(java.time.ZoneOffset.UTC).getDayOfMonth()).isEqualTo(1);
        assertThat(retryAt.getValue().atZone(java.time.ZoneOffset.UTC).toLocalTime()).isEqualTo(java.time.LocalTime.MIDNIGHT);
        verify(repository, never()).failJob(any(), anyString(), any());
        verify(repository, never()).createQueuedJob(any(), anyLong(), anyString(), any(), any(), any(), any());

        when(repository.reserveArchiveRequest(anyLong(), anyString(), any())).thenReturn(true);
        when(client.requestArchive(anyString(), anyLong(), anyLong(), any())).thenReturn("download");
        when(client.archiveStatus(anyString(), anyString(), any())).thenReturn(
            new BinanceUsdmUserDataClient.ArchiveStatus("COMPLETED", "https://download.binance.com/archive.csv")
        );
        when(client.downloadArchive(anyString())).thenReturn(new byte[0]);

        UUID historyId = UUID.randomUUID();
        when(repository.isHistoryBackfill(historyId)).thenReturn(true);
        when(repository.findDownloadWindows(historyId)).thenReturn(windows.subList(10, 12));
        service.run(claim(historyId, "BACKFILL", now));

        verify(client).requestArchive(org.mockito.ArgumentMatchers.eq("INCOME"),
            org.mockito.ArgumentMatchers.eq(oldest.toEpochMilli()),
            org.mockito.ArgumentMatchers.eq(olderTo.toEpochMilli()), any());
        verify(client).requestArchive(org.mockito.ArgumentMatchers.eq("TRADE"),
            org.mockito.ArgumentMatchers.eq(oldest.toEpochMilli()),
            org.mockito.ArgumentMatchers.eq(olderTo.toEpochMilli()), any());
        verify(client, never()).income(any(), any());
        verify(repository).completeJob(historyId, 9L, "PAID", 6, oldest, olderTo);
    }

    @Test
    void pendingHistoryDoesNotHijackLatestSyncEvenBeforeTheMonthlyReset() {
        var fixture = rateLimitFixture();
        Instant lastSync = fixture.now().minusSeconds(3600);
        ConnectionRecord connected = connection(fixture.repository(), lastSync);
        when(fixture.repository().findConnectionById(9L)).thenReturn(Optional.of(connected));
        UUID historyId = UUID.randomUUID();
        when(fixture.repository().findHistoryBackfill(9L)).thenReturn(Optional.of(
            new TradingJournalRepository.HistoryBackfillRecord(historyId, "WAITING_QUOTA", 10,
                Instant.parse("2026-10-01T00:00:00Z"))));

        UUID recentId = fixture.service().start(7L, fixture.now());
        fixture.submitted().get().run();

        assertThat(recentId).isNotEqualTo(historyId);
        verify(fixture.repository()).createQueuedJob(org.mockito.ArgumentMatchers.eq(recentId), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq("INCREMENTAL"), org.mockito.ArgumentMatchers.eq(lastSync.minusSeconds(300)), org.mockito.ArgumentMatchers.eq(fixture.now()), any(), any());
        verify(fixture.repository(), never()).resumeJob(historyId, fixture.now());
        verify(fixture.client(), never()).requestArchive(anyString(), anyLong(), anyLong(), any());
        verify(fixture.client()).income(any(), any());
        verify(fixture.repository()).completeJob(org.mockito.ArgumentMatchers.eq(recentId),
            org.mockito.ArgumentMatchers.eq(9L), anyString(), anyInt(), any(), org.mockito.ArgumentMatchers.eq(fixture.now()));
    }

    @Test
    void monthlyHistoryRetryUsesTheQuotaAttemptMonthAtUtcBoundaries() {
        assertThat(TradingJournalSyncService.nextArchiveMonth(Instant.parse("2026-09-30T23:59:59.999Z")))
            .isEqualTo(Instant.parse("2026-10-01T00:00:00Z"));
        assertThat(TradingJournalSyncService.nextArchiveMonth(Instant.parse("2026-12-31T23:59:59.999Z")))
            .isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
    }

    @Test
    void pendingHistoryWithNoImportedCoverageStillAllowsRecentRestSync() {
        var fixture = rateLimitFixture();
        when(fixture.repository().findHistoryBackfill(9L)).thenReturn(Optional.of(
            new TradingJournalRepository.HistoryBackfillRecord(UUID.randomUUID(), "WAITING_QUOTA", 62,
                fixture.now().plusSeconds(3600))));

        UUID recentId = fixture.service().start(7L, fixture.now());
        fixture.submitted().get().run();

        verify(fixture.repository()).createQueuedJob(org.mockito.ArgumentMatchers.eq(recentId), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq("INCREMENTAL"), org.mockito.ArgumentMatchers.eq(fixture.now().minus(Duration.ofDays(89))), org.mockito.ArgumentMatchers.eq(fixture.now()), any(), any());
        verify(fixture.client(), never()).requestArchive(anyString(), anyLong(), anyLong(), any());
        verify(fixture.client()).income(any(), any());
        verify(fixture.repository()).completeJob(org.mockito.ArgumentMatchers.eq(recentId),
            org.mockito.ArgumentMatchers.eq(9L), anyString(), anyInt(), any(), org.mockito.ArgumentMatchers.eq(fixture.now()));
    }

    @Test
    void manualHistoryResumeBeforeNextMonthReportsRetryAtWithoutSendingRequests() {
        var fixture = rateLimitFixture();
        Instant retryAt = fixture.now().plus(Duration.ofDays(10));
        when(fixture.repository().findHistoryBackfill(9L)).thenReturn(Optional.of(
            new TradingJournalRepository.HistoryBackfillRecord(UUID.randomUUID(), "WAITING_QUOTA", 10, retryAt)));

        assertThatThrownBy(() -> fixture.service().retryHistory(7L, fixture.now()))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("TRADING_HISTORY_NOT_DUE");
                assertThat(exception.getDetails()).containsEntry("retryAt", retryAt.toString());
            });
        verify(fixture.repository(), never()).claimHistoryJob(any(), anyLong(), any(), org.mockito.ArgumentMatchers.anyBoolean());
        verify(fixture.client(), never()).requestArchive(anyString(), anyLong(), anyLong(), any());
    }

    @Test
    void paidToFreeDowngradeUsesSharedCutoffAndRetentionDuringTheNextSync() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingCredentialCipher cipher = mock(TradingCredentialCipher.class);
        BinanceUsdmUserDataClient client = mock(BinanceUsdmUserDataClient.class);
        BinanceWalletUserDataClient walletClient = mock(BinanceWalletUserDataClient.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        TradingJournalRetentionService retentionService = mock(TradingJournalRetentionService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = service(
            repository, cipher, client, walletClient, policyService, retentionService, submitted
        );
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        Instant cutoff = Instant.parse("2023-09-21T00:00:00Z");
        ConnectionRecord connection = connection(repository, now.minus(Duration.ofHours(1)));
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(
            "PAID", Instant.parse("2023-09-21T00:00:00Z"), now.minusSeconds(60)
        ));
        JournalPolicy free = new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000);
        when(policyService.resolve(7L)).thenReturn(free);
        when(policyService.cutoff(free, now)).thenReturn(cutoff);
        when(repository.findConnectionById(9L)).thenReturn(Optional.of(connection));
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key", "secret");
        when(client.requestArchive(anyString(), anyLong(), anyLong(), any())).thenReturn("download");
        when(client.archiveStatus(anyString(), anyString(), any())).thenReturn(
            new BinanceUsdmUserDataClient.ArchiveStatus(
                "COMPLETED", "https://download.binance.com/archive.csv"
            )
        );
        when(client.downloadArchive(anyString())).thenReturn(new byte[0]);
        when(client.parseTradeArchive(any())).thenReturn(List.of());
        when(client.parseIncomeArchive(any())).thenReturn(List.of());
        when(client.income(any(), any())).thenReturn(List.of());
        when(client.tradedSymbols(any(), any())).thenReturn(Set.of("ARBUSDT"));
        when(client.trades(anyString(), any(), any())).thenReturn(List.of(new ImportedFill(
            42, 99, "ARBUSDT", "BUY", "SHORT", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE,
            BigDecimal.ZERO, "USDT", BigDecimal.ZERO, now.minus(Duration.ofHours(8)).toEpochMilli(), false
        )));
        when(repository.saveFills(org.mockito.ArgumentMatchers.eq(9L), any())).thenReturn(1);
        when(repository.findTradedSymbols(9L)).thenReturn(List.of());
        when(walletClient.deposits(any(), any(), any())).thenReturn(List.of());
        when(walletClient.withdrawals(any(), any(), any())).thenReturn(List.of());

        service.start(7L, now);
        submitted.get().run();

        verify(repository).createQueuedJob(any(UUID.class), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq("INCREMENTAL"), org.mockito.ArgumentMatchers.eq(connection.lastSyncedAt().minusSeconds(300)), org.mockito.ArgumentMatchers.eq(now), any(), any());
        verify(retentionService).applyAndRebuild(9L, free, now);
        verify(client).trades(org.mockito.ArgumentMatchers.eq("ARBUSDT"), any(), any());
        ArgumentCaptor<InstantRange> range = ArgumentCaptor.forClass(InstantRange.class);
        verify(client).tradedSymbols(range.capture(), any());
        assertThat(range.getValue().from()).isBefore(now.minus(Duration.ofHours(8)));
        verify(repository).addImportedCounts(any(UUID.class), org.mockito.ArgumentMatchers.eq(1),
            org.mockito.ArgumentMatchers.eq(0), org.mockito.ArgumentMatchers.eq(0),
            org.mockito.ArgumentMatchers.eq(0));
        verify(client, never()).requestArchive(anyString(), anyLong(), anyLong(), any());
        verify(repository).completeJob(any(UUID.class), org.mockito.ArgumentMatchers.eq(9L),
            org.mockito.ArgumentMatchers.eq("FREE"), org.mockito.ArgumentMatchers.eq(3),
            org.mockito.ArgumentMatchers.eq(connection.lastSyncedAt().minusSeconds(300)),
            org.mockito.ArgumentMatchers.eq(now));
    }

    @Test
    void paidInitialSyncDoesNotResumeAOneYearFailedInitialJob() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = service(
            repository, mock(TradingCredentialCipher.class), mock(BinanceUsdmUserDataClient.class),
            mock(BinanceWalletUserDataClient.class), policyService,
            mock(TradingJournalRetentionService.class), submitted
        );
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        Instant paidCutoff = Instant.parse("2023-09-21T00:00:00Z");
        connection(repository, null);
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(null, null, null));
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.PAID, 3, 50_000, 100_000));
        when(policyService.cutoff(any(), any())).thenReturn(paidCutoff);
        UUID failed = UUID.randomUUID();
        when(repository.findLatestFailedFullJobId(9L, "INITIAL")).thenReturn(Optional.of(failed));
        when(repository.findDownloadWindows(failed)).thenReturn(List.of(new DownloadWindowRecord(
            "TRADE", Instant.parse("2025-09-21T00:00:00Z"), now, null, "REQUESTED", 0, null
        )));

        UUID result = service.start(7L, now);

        assertThat(result).isNotEqualTo(failed);
        verify(repository, never()).resumeJob(failed, now);
        verify(repository).createQueuedJob(org.mockito.ArgumentMatchers.eq(result), org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq("INITIAL"), org.mockito.ArgumentMatchers.eq(paidCutoff), org.mockito.ArgumentMatchers.eq(now), any(), any());
    }

    private TradingJournalSyncService service(
        TradingJournalRepository repository,
        TradingCredentialCipher cipher,
        BinanceUsdmUserDataClient client,
        BinanceWalletUserDataClient walletClient,
        TradingJournalPolicyService policyService,
        TradingJournalRetentionService retentionService,
        AtomicReference<Runnable> submitted
    ) {
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.getArgument(4, Runnable.class).run();
            return client.requestArchive(invocation.getArgument(0), invocation.getArgument(1),
                invocation.getArgument(2), invocation.getArgument(3));
        }).when(client).requestArchive(anyString(), anyLong(), anyLong(), any(), any(Runnable.class));
        var service = new TradingJournalSyncService(
            repository, cipher, client, walletClient, policyService, retentionService,
            execution(), 1, Duration.ZERO, checkpoints()
        );
        org.mockito.Mockito.doAnswer(invocation -> {
            UUID id = invocation.getArgument(0);
            String type = invocation.getArgument(2);
            Instant asOf = invocation.getArgument(5);
            List<DownloadWindow> windows = invocation.getArgument(6);
            when(repository.findDownloadWindows(id)).thenReturn(windows.stream().map(w ->
                new DownloadWindowRecord(w.kind(), w.from(), w.to(), null, "REQUESTED", 0, null)).toList());
            submitted.set(() -> service.run(claim(id, type, asOf)));
            return null;
        }).when(repository).createQueuedJob(any(), anyLong(), anyString(), any(), any(), any(), any());
        return service;
    }

    @Test
    void admissionWaitKeepsJobActiveWithoutMonthlyUsageOrUncertainArchive() {
        var fixture = rateLimitFixture();
        Instant retryAt = fixture.now().plusSeconds(60);
        doThrow(new BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", retryAt))
            .when(fixture.client()).requestArchive(anyString(), anyLong(), anyLong(), any(), any(Runnable.class));
        UUID jobId = fixture.service().start(7L, fixture.now());
        fixture.submitted().get().run();
        verify(fixture.repository()).waitForRateLimit(jobId, "BINANCE_RATE_LIMIT_WAIT", retryAt, fixture.now());
        verify(fixture.repository(), never()).reserveArchiveRequest(anyLong(), anyString(), any());
        verify(fixture.repository(), never()).failJob(any(), anyString(), any());
        verify(fixture.repository(), never()).updateDownload(any(), anyString(), any(), any(),
            org.mockito.ArgumentMatchers.eq("REQUEST_UNCERTAIN"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRADE", "INCOME"})
    void invalidArchivesCannotMarkTheWindowImportedOrCompleteTheSync(String kind) {
        var fixture = rateLimitFixture();
        Instant from = fixture.now().minus(Duration.ofDays(365));
        UUID jobId = UUID.randomUUID();
        when(fixture.repository().findLatestFailedFullJobId(9L, "INITIAL")).thenReturn(Optional.of(jobId));
        when(fixture.repository().resumeJob(jobId, fixture.now())).thenReturn(true);
        when(fixture.repository().findDownloadWindows(jobId)).thenReturn(List.of(
            new DownloadWindowRecord(kind, from, fixture.now(), "download", "POLLING", 1, null)));
        when(fixture.client().archiveStatus(anyString(), anyString(), any())).thenReturn(
            new BinanceUsdmUserDataClient.ArchiveStatus("completed", "https://download.binance.com/archive.csv"));
        when(fixture.client().downloadArchive(anyString())).thenReturn(new byte[0]);
        if ("TRADE".equals(kind)) {
            when(fixture.client().parseTradeArchive(any())).thenThrow(
                new BinanceJournalClientException("BINANCE_ARCHIVE_INVALID"));
        } else {
            when(fixture.client().parseIncomeArchive(any())).thenThrow(
                new BinanceJournalClientException("BINANCE_ARCHIVE_INVALID"));
        }

        assertThat(fixture.service().start(7L, fixture.now())).isEqualTo(jobId);
        fixture.service().run(claim(jobId, "INITIAL", fixture.now()));

        verify(fixture.repository()).failJob(jobId, "BINANCE_ARCHIVE_INVALID", List.of());
        verify(fixture.repository(), never()).updateDownload(jobId, kind, from, "download", "IMPORTED");
        verify(fixture.repository(), never()).saveFills(anyLong(), any());
        verify(fixture.repository(), never()).saveLedgerEvents(anyLong(), any());
        verify(fixture.repository(), never()).completeJob(any(), anyLong(), anyString(), anyInt(), any(), any());
    }

    @Test
    void explicitThrottleReleasesOnlyTheRejectedMonthlyReservation() {
        var fixture = rateLimitFixture();
        Instant retryAt = fixture.now().plusSeconds(60);
        when(fixture.repository().reserveArchiveRequest(anyLong(), anyString(), any())).thenReturn(true);
        when(fixture.client().requestArchive(anyString(), anyLong(), anyLong(), any()))
            .thenThrow(new BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", retryAt));
        UUID jobId = fixture.service().start(7L, fixture.now());
        fixture.submitted().get().run();
        verify(fixture.repository()).releaseRejectedArchiveRequest(org.mockito.ArgumentMatchers.eq(9L), anyString(), any());
        verify(fixture.repository()).waitForRateLimit(jobId, "BINANCE_RATE_LIMIT_WAIT", retryAt, fixture.now());
        verify(fixture.repository(), never()).failJob(any(), anyString(), any());
    }

    @Test
    void lostCoordinationAfterArchiveSendIsNotAutomaticallyResubmitted() {
        var fixture = rateLimitFixture();
        when(fixture.repository().reserveArchiveRequest(anyLong(), anyString(), any())).thenReturn(true);
        when(fixture.client().requestArchive(anyString(), anyLong(), anyLong(), any()))
            .thenThrow(new BinanceRateLimitException("BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE",
                fixture.now().plusSeconds(10), false));
        UUID jobId = fixture.service().start(7L, fixture.now());
        fixture.submitted().get().run();
        verify(fixture.repository()).failJob(jobId, "BINANCE_ARCHIVE_REQUEST_UNCERTAIN", List.of());
        verify(fixture.repository(), never()).releaseRejectedArchiveRequest(anyLong(), anyString(), any());
        verify(fixture.repository(), never()).waitForRateLimit(any(), anyString(), any(), any());
    }

    @Test
    void dueJobIsClaimedAtExecutionAndContinuesTheSameSyncAndTimeRange() {
        var fixture = rateLimitFixture();
        UUID jobId = UUID.randomUUID();
        when(fixture.repository().findDownloadWindows(jobId)).thenReturn(List.of(
            new DownloadWindowRecord("TRADE", fixture.now().minus(Duration.ofDays(365)), fixture.now(),
                "download", "IMPORTED", 1, null)));
        fixture.service().run(claim(jobId, "INITIAL", fixture.now()));
        verify(fixture.repository()).completeJob(jobId, 9L, "FREE", 3,
            fixture.now().minus(Duration.ofDays(365)), fixture.now());
        verify(fixture.repository(), never()).createQueuedJob(any(), anyLong(), anyString(), any(), any(), any(), any());
    }

    @Test
    void archivePreparationReturnsTheWorkerAndReusesTheSameDownloadOnResume() {
        var repository = mock(TradingJournalRepository.class);
        var client = mock(BinanceUsdmUserDataClient.class);
        var cipher = mock(TradingCredentialCipher.class);
        var policies = mock(TradingJournalPolicyService.class);
        var execution = execution();
        Instant now = Instant.parse("2026-09-30T00:00:00Z");
        UUID id = UUID.randomUUID();
        var connected = connection(repository, null);
        when(repository.findConnectionById(9L)).thenReturn(Optional.of(connected));
        when(repository.findDownloadWindows(id)).thenReturn(List.of(new DownloadWindowRecord(
            "TRADE", now.minus(Duration.ofDays(365)), now, "existing-download", "POLLING", 1, null)));
        when(policies.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000));
        when(policies.cutoff(any(), any())).thenReturn(now.minus(Duration.ofDays(365)));
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key");
        when(repository.recordArchivePoll(id, "TRADE", "existing-download")).thenReturn(1, 2);
        when(client.archiveStatus("TRADE", "existing-download", new BinanceUsdmUserDataClient.Credentials("key", "key")))
            .thenReturn(new BinanceUsdmUserDataClient.ArchiveStatus("processing", null),
                new BinanceUsdmUserDataClient.ArchiveStatus("COMPLETED", "https://download.binance.com/archive.csv"));
        when(client.downloadArchive(anyString())).thenReturn(new byte[0]);
        var service = new TradingJournalSyncService(repository, cipher, client, mock(BinanceWalletUserDataClient.class),
            policies, mock(TradingJournalRetentionService.class), execution, 60, Duration.ofSeconds(10), checkpoints());
        service.run(claim(id, "INITIAL", now));
        verify(execution).defer(any());
        verify(repository, never()).failJob(any(), anyString(), any());
        verify(repository, never()).completeJob(any(), anyLong(), anyString(), anyInt(), any(), any());
        service.run(claim(id, "INITIAL", now));
        verify(client, never()).requestArchive(anyString(), anyLong(), anyLong(), any(), any(Runnable.class));
        verify(repository).completeJob(id, 9L, "FREE", 3, now.minus(Duration.ofDays(365)), now);
    }

    @Test
    void legacyJobWithoutWindowsRestoresThemFromItsPersistedRange() {
        var fixture = rateLimitFixture();
        UUID id = UUID.randomUUID();
        Instant from = fixture.now().minus(Duration.ofDays(365));
        when(fixture.repository().findDownloadWindows(id)).thenReturn(List.of(), List.of(
            new DownloadWindowRecord("TRADE", from, fixture.now(), "old-download", "IMPORTED", 1, null)));
        when(fixture.repository().findJob(9L, id)).thenReturn(Optional.of(new TradingJournalRepository.SyncJobRecord(
            id, "INITIAL", "RUNNING", from, fixture.now(), 0, 0, 0, 0, null, List.of(),
            fixture.now(), fixture.now(), null)));
        fixture.service().run(claim(id, "INITIAL", fixture.now()));
        verify(fixture.repository()).createDownloadWindows(id, fixture.service().windows(from, fixture.now(), true));
        verify(fixture.repository()).completeJob(id, 9L, "FREE", 3, from, fixture.now());
    }

    @Test
    void requestFailureDuringDrainReturnsWorkInsteadOfMakingItTerminal() {
        var repository = mock(TradingJournalRepository.class);
        var client = mock(BinanceUsdmUserDataClient.class);
        var cipher = mock(TradingCredentialCipher.class);
        var policies = mock(TradingJournalPolicyService.class);
        var execution = execution();
        Instant now = Instant.parse("2026-09-30T00:00:00Z");
        UUID id = UUID.randomUUID();
        var connected = connection(repository, null);
        when(repository.findConnectionById(9L)).thenReturn(Optional.of(connected));
        when(repository.findDownloadWindows(id)).thenReturn(List.of(new DownloadWindowRecord(
            "TRADE", now.minus(Duration.ofDays(365)), now, "existing-download", "POLLING", 1, null)));
        when(policies.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000));
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key");
        when(execution.isDraining()).thenReturn(true);
        when(client.archiveStatus(anyString(), anyString(), any()))
            .thenThrow(new org.springframework.web.client.ResourceAccessException("In-flight request interrupted"));
        var service = new TradingJournalSyncService(repository, cipher, client, mock(BinanceWalletUserDataClient.class),
            policies, mock(TradingJournalRetentionService.class), execution, 60, Duration.ofSeconds(10), checkpoints());
        assertThatThrownBy(() -> service.run(claim(id, "INITIAL", now)))
            .isInstanceOf(wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException.class);
        verify(repository, never()).failJob(any(), anyString(), any());
    }

    private RateLimitFixture rateLimitFixture() {
        var repository = mock(TradingJournalRepository.class);
        var cipher = mock(TradingCredentialCipher.class);
        var client = mock(BinanceUsdmUserDataClient.class);
        var wallet = mock(BinanceWalletUserDataClient.class);
        var policies = mock(TradingJournalPolicyService.class);
        var submitted = new AtomicReference<Runnable>();
        Instant now = Instant.parse("2026-09-21T00:00:00Z");
        var connected = connection(repository, null);
        when(repository.findConnectionById(9L)).thenReturn(Optional.of(connected));
        when(repository.findConnectionCoverage(9L)).thenReturn(new ConnectionCoverageRecord(null, null, null));
        when(policies.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000));
        when(policies.cutoff(any(), any())).thenReturn(now.minus(Duration.ofDays(365)));
        when(cipher.decrypt(any(byte[].class), any(byte[].class))).thenReturn("key");
        var service = service(repository, cipher, client, wallet, policies,
            mock(TradingJournalRetentionService.class), submitted);
        return new RateLimitFixture(repository, client, service, submitted, now);
    }

    private record RateLimitFixture(TradingJournalRepository repository, BinanceUsdmUserDataClient client,
                                   TradingJournalSyncService service, AtomicReference<Runnable> submitted, Instant now) { }

    private Claim claim(UUID id, String type, Instant asOf) {
        return new Claim(id, 9L, 7L, type, asOf, "worker", UUID.randomUUID());
    }

    private TradingJournalExecution execution() {
        var execution = mock(TradingJournalExecution.class);
        org.mockito.Mockito.doAnswer(invocation -> invocation.getArgument(0, java.util.function.Supplier.class).get())
            .when(execution).write(any(java.util.function.Supplier.class));
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(execution).write(any(Runnable.class));
        return execution;
    }

    private BinanceSyncRequestCheckpoint checkpoints() {
        BinanceSyncRequestCheckpoint checkpoints = mock(BinanceSyncRequestCheckpoint.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.getArgument(1, Runnable.class).run();
            return null;
        }).when(checkpoints).inJob(any(), any());
        return checkpoints;
    }

    private TradingCredentialCipher testCipher() {
        return new TradingCredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));
    }

    private ConnectionRecord connection(TradingJournalRepository repository, Instant lastSyncedAt) {
        ConnectionRecord connection = new ConnectionRecord(
            9L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4},
            "fingerprint", "ACTIVE", lastSyncedAt, Instant.parse("2023-01-01T00:00:00Z")
        );
        when(repository.findConnection(7L)).thenReturn(Optional.of(connection));
        when(repository.findActiveJobId(9L)).thenReturn(Optional.empty());
        return connection;
    }
}
