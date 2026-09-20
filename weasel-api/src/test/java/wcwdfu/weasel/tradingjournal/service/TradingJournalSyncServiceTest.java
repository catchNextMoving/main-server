package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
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
}
