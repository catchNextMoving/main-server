package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindowRecord;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient;
import wcwdfu.weasel.tradingjournal.security.TradingCredentialCipher;

class TradingJournalSyncServiceTest {

    @Test
    void initialThreeYearsBecomeThreeNonOverlappingTradeAndIncomeWindows() {
        TradingJournalSyncService service = new TradingJournalSyncService(
            mock(TradingJournalRepository.class),
            mock(TradingCredentialCipher.class),
            mock(BinanceUsdmUserDataClient.class),
            new PositionEpisodeReconstructor(),
            new SyncTaskExecutor(),
            1,
            Duration.ZERO
        );
        Instant from = Instant.parse("2023-09-20T02:00:00Z");
        Instant to = Instant.parse("2026-09-20T02:00:00Z");

        List<DownloadWindow> windows = service.windows(from, to, true);

        assertThat(windows).hasSize(6);
        assertThat(windows).extracting(DownloadWindow::kind)
            .containsExactly("TRADE", "INCOME", "TRADE", "INCOME", "TRADE", "INCOME");
        List<DownloadWindow> trade = windows.stream().filter(window -> "TRADE".equals(window.kind())).toList();
        assertThat(trade.getFirst().from()).isEqualTo(from);
        assertThat(trade.get(1).from()).isEqualTo(trade.get(0).to().plusMillis(1));
        assertThat(trade.get(2).from()).isEqualTo(trade.get(1).to().plusMillis(1));
        assertThat(trade.getLast().to()).isEqualTo(to);
    }

    @Test
    void failedInitialSyncResumesExistingWindowsWithoutRequestingDuplicateArchives() {
        TradingJournalRepository repository = mock(TradingJournalRepository.class);
        AtomicReference<Runnable> submitted = new AtomicReference<>();
        TradingJournalSyncService service = new TradingJournalSyncService(
            repository,
            mock(TradingCredentialCipher.class),
            mock(BinanceUsdmUserDataClient.class),
            new PositionEpisodeReconstructor(),
            submitted::set,
            1,
            Duration.ZERO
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
        when(repository.findLatestFailedInitialJobId(connectionId)).thenReturn(Optional.of(failedJobId));
        when(repository.resumeJob(failedJobId)).thenReturn(true);
        List<DownloadWindowRecord> existing = List.of(new DownloadWindowRecord(
            "TRADE", now.minusSeconds(60), now, "download-id", "POLLING", 2, null
        ));
        when(repository.findDownloadWindows(failedJobId)).thenReturn(existing);

        UUID result = service.start(userId, now);

        assertThat(result).isEqualTo(failedJobId);
        assertThat(submitted.get()).isNotNull();
        verify(repository).resumeJob(failedJobId);
    }
}
