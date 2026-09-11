package wcwdfu.weasel.batch.binance.recovery.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.infra.archive.BinanceHistoricalArchiveClient;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalMonthRecoveryManifestServiceTest {

    private final BinanceHistoricalArchiveClient archiveClient = mock(BinanceHistoricalArchiveClient.class);
    private final HistoricalMonthRecoveryManifestWriter writer = mock(HistoricalMonthRecoveryManifestWriter.class);
    private final HistoricalMonthRecoveryManifestService service = new HistoricalMonthRecoveryManifestService(
        archiveClient,
        writer
    );

    @Test
    void shouldCheckMonthlyFilesOnceAndCreateOnlyMissingRecoveryTask() {
        HistoricalMonthRecoveryRequest request = request();
        when(archiveClient.listMonthlyKlineSymbols(MarketType.SPOT))
            .thenReturn(Set.of("OLDUSDT", "NOJULYUSDT", "ETHBTC"));
        for (String interval : List.of("5m", "1h", "1d")) {
            when(archiveClient.monthlyKlineZipExists(
                MarketType.SPOT,
                "OLDUSDT",
                interval,
                request.targetMonth()
            )).thenReturn(true);
        }
        when(writer.register(
            request,
            MarketType.SPOT,
            "OLDUSDT",
            "USDT",
            Set.of("5m", "1h", "1d")
        )).thenReturn(new HistoricalMonthRecoveryTaskRegistration(41L, true, false));

        HistoricalMonthRecoveryManifest result = service.prepare(request);

        assertThat(result.catalogSymbolCount()).isEqualTo(2);
        assertThat(result.monthSourceSymbolCount()).isEqualTo(1);
        assertThat(result.taskIds()).containsExactly(41L);
        verify(writer).register(
            request,
            MarketType.SPOT,
            "OLDUSDT",
            "USDT",
            Set.of("5m", "1h", "1d")
        );
    }

    private HistoricalMonthRecoveryRequest request() {
        return new HistoricalMonthRecoveryRequest(
            YearMonth.parse("2023-07"),
            List.of(MarketType.SPOT),
            List.of(),
            List.of("USDT"),
            null,
            2,
            1,
            2,
            3,
            Duration.ofMinutes(10),
            Duration.ofMinutes(30),
            ChartWindowFeaturePolicy.SUPPORTED_INTERVALS,
            ChartWindowFeaturePolicy.DEFAULT_WINDOW_SIZES,
            "chart-window-v1"
        );
    }
}
