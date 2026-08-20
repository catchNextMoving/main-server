package wcwdfu.weasel.market.recovery;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalMonthRecoveryTaskTest {

    @Test
    void shouldResumeFromFirstIncompleteStageAfterFailure() {
        HistoricalMonthRecoveryTask task = task();
        task.refreshSourceManifest(3);
        Instant startedAt = Instant.parse("2026-08-20T00:00:00Z");
        assertThat(task.claim("token-1", startedAt, startedAt.plusSeconds(600))).isTrue();
        assertThat(task.getStatus()).isEqualTo(HistoricalMonthRecoveryStatus.INGESTING);

        task.completeIngestion("token-1", 3, 0, 100L, startedAt.plusSeconds(10), startedAt.plusSeconds(610));
        task.fail("token-1", "aggregation failed", startedAt.plusSeconds(20));

        assertThat(task.claim("token-2", startedAt.plusSeconds(30), startedAt.plusSeconds(630))).isTrue();
        assertThat(task.getStatus()).isEqualTo(HistoricalMonthRecoveryStatus.AGGREGATING);
        assertThat(task.getIngestionCompletedAt()).isNotNull();
    }

    @Test
    void shouldNotClaimTaskUntilAllThreeMonthlyFilesExist() {
        HistoricalMonthRecoveryTask task = task();
        Instant now = Instant.parse("2026-08-20T00:00:00Z");

        task.refreshSourceManifest(2);

        assertThat(task.getStatus()).isEqualTo(HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE);
        assertThat(task.claim("token", now, now.plusSeconds(600))).isFalse();
    }

    private HistoricalMonthRecoveryTask task() {
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "OLDUSDT",
            "OLD",
            "USDT",
            MarketSymbolStatus.UNKNOWN
        );
        return new HistoricalMonthRecoveryTask(symbol, YearMonth.parse("2023-07"), 3);
    }
}
