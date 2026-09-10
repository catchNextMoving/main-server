package wcwdfu.weasel.batch.binance.recovery.manifest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver;
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeaturePolicy;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataFileStatus;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.datafile.infra.MarketDataFileRepository;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask;
import wcwdfu.weasel.market.recovery.infra.HistoricalMonthRecoveryTaskRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class HistoricalMonthRecoveryManifestWriterTest {

    private final BinanceMarketSymbolResolver symbolResolver = mock(BinanceMarketSymbolResolver.class);
    private final MarketDataFileRepository dataFileRepository = mock(MarketDataFileRepository.class);
    private final HistoricalMonthRecoveryTaskRepository taskRepository =
        mock(HistoricalMonthRecoveryTaskRepository.class);
    private final HistoricalMonthRecoveryManifestWriter writer = new HistoricalMonthRecoveryManifestWriter(
        symbolResolver,
        new BinancePublicDataUrlBuilder(),
        dataFileRepository,
        taskRepository
    );

    @Test
    void shouldNotCreateRecoveryTaskWhenAllMonthlyFilesWereAlreadyImported() {
        HistoricalMonthRecoveryRequest request = request();
        MarketSymbol symbol = mock(MarketSymbol.class);
        when(symbol.getId()).thenReturn(7L);
        when(symbolResolver.findOrCreateHistorical(MarketType.SPOT, "BTCUSDT", "USDT")).thenReturn(symbol);
        when(dataFileRepository.findByMarketSymbolIdAndDataTypeAndIntervalAndPeriodTypeAndPeriodStart(
            eq(7L),
            eq(MarketDataType.KLINES),
            anyString(),
            eq(MarketDataPeriodType.MONTHLY),
            eq(request.targetMonth().atDay(1))
        )).thenAnswer(invocation -> {
            MarketDataFile file = mock(MarketDataFile.class);
            when(file.getStatus()).thenReturn(MarketDataFileStatus.IMPORTED);
            return Optional.of(file);
        });
        when(taskRepository.findByMarketSymbolIdAndTargetMonth(7L, request.targetMonth().atDay(1)))
            .thenReturn(Optional.empty());

        HistoricalMonthRecoveryTaskRegistration result = writer.register(
            request,
            MarketType.SPOT,
            "BTCUSDT",
            "USDT",
            Set.of("5m", "1h", "1d")
        );

        assertThat(result.taskId()).isNull();
        verify(taskRepository, never()).save(org.mockito.ArgumentMatchers.any(HistoricalMonthRecoveryTask.class));
    }

    private HistoricalMonthRecoveryRequest request() {
        return new HistoricalMonthRecoveryRequest(
            YearMonth.parse("2023-07"),
            List.of(MarketType.SPOT),
            List.of("BTCUSDT"),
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
