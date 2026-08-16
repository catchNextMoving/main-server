package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.datafile.domain.MarketDataPeriodType;
import wcwdfu.weasel.market.datafile.domain.MarketDataType;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository;

class AdminBatchQueryServiceTest {

    private final DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
    private final DailyMarketDataSymbolRunRepository symbolRunRepository =
        mock(DailyMarketDataSymbolRunRepository.class);
    private final DailyMarketDataExpectedFileRepository expectedFileRepository =
        mock(DailyMarketDataExpectedFileRepository.class);
    private final AdminMarketSymbolLifecycleRepository lifecycleRepository =
        mock(AdminMarketSymbolLifecycleRepository.class);
    private final AdminBatchQueryService service = new AdminBatchQueryService(
        runRepository,
        symbolRunRepository,
        expectedFileRepository,
        lifecycleRepository
    );

    @Test
    void lifecycleSummaryUsesFiltersKstWindowAndDisjointActiveCount() {
        LocalDate observedOn = LocalDate.of(2026, 8, 15);
        Instant start = Instant.parse("2026-08-14T15:00:00Z");
        Instant end = Instant.parse("2026-08-15T15:00:00Z");
        when(lifecycleRepository.countByCategory("crypto", "BINANCE", start, end))
            .thenReturn(new AdminMarketSymbolLifecycleRepository.LifecycleCounts(4, 10, 2, 1));

        SymbolLifecycleSummary result = service.lifecycleSummary("CRYPTO", "binance", observedOn);

        assertThat(result.observationZone()).isEqualTo("Asia/Seoul");
        assertThat(result.newSymbolCount()).isEqualTo(4);
        assertThat(result.activeSymbolCount()).isEqualTo(10);
        assertThat(result.unsupportedCandidateCount()).isEqualTo(2);
        assertThat(result.unsupportedCompletedCount()).isEqualTo(1);
    }

    @Test
    void activeLifecycleUsesCurrentHealthySymbolsOutsideSelectedNewWindow() {
        LocalDate observedOn = LocalDate.of(2026, 8, 15);
        Instant start = Instant.parse("2026-08-14T15:00:00Z");
        Instant end = Instant.parse("2026-08-15T15:00:00Z");
        PageRequest request = PageRequest.of(0, 50);
        var activeItem = lifecycleItem("ACTIVE");
        when(lifecycleRepository.findAll(
            "crypto",
            "BINANCE",
            "ACTIVE",
            start,
            end,
            request
        )).thenReturn(new PageImpl<>(List.of(activeItem), request, 1));

        var result = service.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.ACTIVE,
            observedOn,
            1,
            50
        );

        assertThat(result.category()).isEqualTo("ACTIVE");
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.symbol()).isEqualTo("ETHUSDT");
            assertThat(item.lifecycleCategory()).isEqualTo("ACTIVE");
            assertThat(item.reasonCode()).isEqualTo("ACTIVE");
        });
        verify(lifecycleRepository).findAll(
            "crypto",
            "BINANCE",
            "ACTIVE",
            start,
            end,
            request
        );
    }

    @Test
    void allLifecycleReturnsConcreteCategoryOnEveryItem() {
        LocalDate observedOn = LocalDate.of(2026, 8, 15);
        Instant start = Instant.parse("2026-08-14T15:00:00Z");
        Instant end = Instant.parse("2026-08-15T15:00:00Z");
        PageRequest request = PageRequest.of(0, 50);
        var activeItem = lifecycleItem("ACTIVE");
        when(lifecycleRepository.findAll(
            "crypto", "BINANCE", "ALL", start, end, request
        )).thenReturn(new PageImpl<>(List.of(activeItem), request, 1));

        var result = service.lifecycle(
            "crypto",
            "BINANCE",
            AdminSymbolLifecycleCategory.ALL,
            observedOn,
            1,
            50
        );

        assertThat(result.category()).isEqualTo("ALL");
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.symbol()).isEqualTo("ETHUSDT");
            assertThat(item.lifecycleCategory()).isEqualTo("ACTIVE");
            assertThat(item.reasonCode()).isEqualTo("ACTIVE");
        });
        verify(lifecycleRepository).findAll(
            "crypto", "BINANCE", "ALL", start, end, request
        );
    }

    @Test
    void symbolDetailSeparatesSourcePipelineAndFileAttemptStacks() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 14),
            "SPOT,USD_M_FUTURES:USDT:5m,1h,1d",
            6,
            18,
            3,
            3
        );
        ReflectionTestUtils.setField(run, "id", 10L);
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT",
            "BTC",
            "USDT",
            MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(symbol, "id", 20L);
        DailyMarketDataSymbolRun symbolRun = new DailyMarketDataSymbolRun(run, symbol, 3);
        ReflectionTestUtils.setField(symbolRun, "id", 30L);
        ReflectionTestUtils.setField(symbolRun, "sourceCheckAttemptCount", 7);
        ReflectionTestUtils.setField(symbolRun, "pipelineAttemptCount", 4);
        ReflectionTestUtils.setField(symbolRun, "status", DailyMarketDataRunStatus.RETRY_EXHAUSTED);
        ReflectionTestUtils.setField(symbolRun, "failureStage", "INGESTING");
        ReflectionTestUtils.setField(symbolRun, "consecutivePipelineFailureCount", 3);
        ReflectionTestUtils.setField(symbolRun, "checkErrorFileCount", 1);
        Instant retryExhaustedAt = Instant.parse("2026-08-15T04:00:00Z");
        ReflectionTestUtils.setField(symbolRun, "retryExhaustedAt", retryExhaustedAt);
        ReflectionTestUtils.setField(symbolRun, "errorMessage", "checksum mismatch");

        DailyMarketDataExpectedFile expectedFile = new DailyMarketDataExpectedFile(
            symbolRun,
            "5m",
            "https://data.binance.test/BTCUSDT-5m.zip"
        );
        ReflectionTestUtils.setField(expectedFile, "id", 40L);
        expectedFile.recordCheckError(
            "IllegalStateException: temporary network failure",
            Instant.parse("2026-08-15T01:00:00Z")
        );
        MarketDataFile dataFile = new MarketDataFile(
            symbol,
            MarketDataType.KLINES,
            "5m",
            MarketDataPeriodType.DAILY,
            LocalDate.of(2026, 8, 14),
            expectedFile.getSourceUrl()
        );
        ReflectionTestUtils.setField(dataFile, "id", 50L);
        Instant claimedAt = Instant.parse("2026-08-15T01:01:00Z");
        dataFile.markClaimed(claimedAt, claimedAt.plus(Duration.ofMinutes(60)));
        dataFile.markFailed("checksum mismatch", claimedAt.plus(Duration.ofMinutes(30)));
        expectedFile.linkMarketDataFile(dataFile);
        when(symbolRunRepository.findById(30L)).thenReturn(Optional.of(symbolRun));
        when(expectedFileRepository.findAllBySymbolRunIdOrderByIdAsc(30L)).thenReturn(List.of(expectedFile));

        DailySymbolRunDetail result = service.symbolRun(30L);

        assertThat(result.symbolRun().sourceCheckAttemptCount()).isEqualTo(7);
        assertThat(result.symbolRun().pipelineAttemptCount()).isEqualTo(4);
        assertThat(result.symbolRun().consecutivePipelineFailureCount()).isEqualTo(3);
        assertThat(result.symbolRun().pipelineFailureLimit()).isEqualTo(3);
        assertThat(result.symbolRun().checkErrorFileCount()).isEqualTo(1);
        assertThat(result.symbolRun().failureStage()).isEqualTo("INGESTING");
        assertThat(result.symbolRun().retryExhaustedAt()).isEqualTo(retryExhaustedAt);
        assertThat(result.expectedFiles()).singleElement().satisfies(file -> {
            assertThat(file.status()).isEqualTo("CHECK_ERROR");
            assertThat(file.checkErrorMessage()).isEqualTo(
                "IllegalStateException: temporary network failure"
            );
            assertThat(file.dataFile().attemptCount()).isEqualTo(1);
            assertThat(file.dataFile().errorMessage()).isEqualTo("checksum mismatch");
        });
    }

    @Test
    void runListKeepsRequestedOneBasedPagination() {
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 14), "scope", 6, 18, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 1L);
        PageRequest request = PageRequest.of(1, 10);
        when(runRepository.findAllByOrderByTargetDayDescIdDesc(request))
            .thenReturn(new PageImpl<>(List.of(run), request, 11));

        var result = service.runs(null, null, 2, 10);

        assertThat(result.pagination().page()).isEqualTo(2);
        assertThat(result.pagination().totalElements()).isEqualTo(11);
        verify(runRepository).findAllByOrderByTargetDayDescIdDesc(eq(request));
    }

    @Test
    void runListFiltersByTargetDay() {
        LocalDate targetDay = LocalDate.of(2026, 8, 15);
        PageRequest request = PageRequest.of(0, 20);
        when(runRepository.findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, request))
            .thenReturn(new PageImpl<>(List.of(), request, 0));

        service.runs(targetDay, null, 1, 20);

        verify(runRepository).findAllByTargetDayOrderByTargetDayDescIdDesc(targetDay, request);
    }

    @Test
    void runListCombinesTargetDayAndStatusFilters() {
        LocalDate targetDay = LocalDate.of(2026, 8, 15);
        PageRequest request = PageRequest.of(0, 20);
        when(runRepository.findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
            targetDay,
            DailyMarketDataRunStatus.RETRY_EXHAUSTED,
            request
        )).thenReturn(new PageImpl<>(List.of(), request, 0));

        service.runs(targetDay, DailyMarketDataRunStatus.RETRY_EXHAUSTED, 1, 20);

        verify(runRepository).findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
            targetDay,
            DailyMarketDataRunStatus.RETRY_EXHAUSTED,
            request
        );
    }

    private AdminMarketSymbolLifecycleRepository.LifecycleItem lifecycleItem(String category) {
        return new AdminMarketSymbolLifecycleRepository.LifecycleItem(
            21L,
            category,
            "BINANCE",
            "SPOT",
            "ETHUSDT",
            "ETH/USDT",
            "TRADING",
            "TRADING",
            0,
            null,
            Instant.parse("2026-08-01T00:00:00Z"),
            Instant.parse("2026-08-15T00:00:00Z"),
            null
        );
    }
}
