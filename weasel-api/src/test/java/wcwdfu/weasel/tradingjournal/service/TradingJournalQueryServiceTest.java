package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.ChartContinuationStatus;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.CandleRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DailyTransferRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EventRecord;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.SymbolSummaryRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;

class TradingJournalQueryServiceTest {

    private final TradingJournalRepository repository = mock(TradingJournalRepository.class);
    private final TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), java.time.ZoneOffset.UTC);
    private final TradingJournalQueryService service = new TradingJournalQueryService(
        repository, new ObjectMapper(), new PositionEpisodeActionAggregator(), policyService, clock
    );

    @BeforeEach
    void policy() {
        JournalPolicy policy = new JournalPolicy(JournalTier.PAID, 3, 50_000, 100_000);
        when(policyService.resolve(org.mockito.ArgumentMatchers.anyLong())).thenReturn(policy);
        when(policyService.cutoff(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(Instant.parse("2023-01-01T00:00:00Z"));
    }

    @Test
    void episodesRejectMissingRangeBeforeReadingConnection() {
        assertInvalid(() -> service.episodes(7L, null, null, null, null, null, null, null, null, null),
            "from and to are required.");

        verifyNoInteractions(repository);
    }

    @Test
    void ledgerRejectsNonIncreasingRangeBeforeReadingConnection() {
        long instant = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();

        assertInvalid(() -> service.ledger(7L, instant, instant, null, null, null, null, null),
            "from must be before to.");

        verifyNoInteractions(repository);
    }

    @Test
    void summaryRejectsRangeOutsideTheEffectiveJournalPolicyBeforeReadingConnection() {
        long from = Instant.parse("2023-01-01T00:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-01-01T00:00:00.001Z").toEpochMilli();

        assertThatThrownBy(() -> service.summary(7L, from, to))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("TRADING_JOURNAL_POLICY_RANGE_EXCEEDED");
                assertThat(exception.getDetails()).containsEntry("journalTier", "PAID")
                    .containsEntry("historyYears", 3)
                    .containsEntry("maxFills", 50_000)
                    .containsEntry("maxLedgerEvents", 100_000)
                    .containsEntry("earliestAllowedAt", Instant.parse("2023-01-01T00:00:00Z"));
            });

        verifyNoInteractions(repository);
    }

    @Test
    void summaryWithoutDatesUsesTheFreeRetentionWindow() {
        JournalPolicy free = new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000);
        when(policyService.resolve(7L)).thenReturn(free);
        Instant cutoff = Instant.parse("2023-01-01T00:00:00Z");
        when(policyService.cutoff(free, clock.instant())).thenReturn(cutoff);
        connection();

        var summary = service.summary(7L, null, null);

        assertThat(summary.from()).isEqualTo(cutoff);
        assertThat(summary.to()).isEqualTo(clock.instant());
        verify(repository).dailyTradeFinancials(11L, cutoff, clock.instant());
        verify(repository).dailyFunding(11L, cutoff, clock.instant());
        verify(repository).dailyTransfers(11L, cutoff, clock.instant());
    }

    @Test
    void summaryWithoutDatesUsesThePaidRetentionWindow() {
        JournalPolicy paid = new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000);
        when(policyService.resolve(7L)).thenReturn(paid);
        Instant cutoff = Instant.parse("2020-01-01T00:00:00Z");
        when(policyService.cutoff(paid, clock.instant())).thenReturn(cutoff);
        connection();

        var summary = service.summary(7L, null, null);

        assertThat(summary.from()).isEqualTo(cutoff);
        assertThat(summary.to()).isEqualTo(clock.instant());
        verify(repository).dailyTradeFinancials(11L, cutoff, clock.instant());
    }

    @Test
    void summaryRejectsOnlyOneDateBeforeReadingConnection() {
        assertInvalid(() -> service.summary(7L, clock.instant().toEpochMilli(), null),
            "from and to must be provided together.");
        assertInvalid(() -> service.summary(7L, null, clock.instant().toEpochMilli()),
            "from and to must be provided together.");

        verifyNoInteractions(repository);
    }

    @Test
    void paidPolicyAllowsSixYearSummaryAndImportantEpisodeRange() {
        JournalPolicy paid = new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000);
        when(policyService.resolve(7L)).thenReturn(paid);
        when(policyService.cutoff(paid, clock.instant()))
            .thenReturn(Instant.parse("2020-01-01T00:00:00Z"));
        connection();
        long from = Instant.parse("2020-01-01T00:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();

        service.summary(7L, from, to);
        service.episodes(7L, from, to, 10, null, null, null,
            null, null, null, true, "ALL");

        verify(repository).findEpisodes(anyLong(), anyLong(), any(), any(),
            nullable(Instant.class), nullable(Long.class), nullable(String.class),
            nullable(String.class), nullable(String.class), any(), anyString(), anyInt());
    }

    @Test
    void summaryPreservesGrossDepositAndWithdrawalOnTheSameDay() {
        connection();
        Instant day = Instant.parse("2025-12-01T00:00:00Z");
        when(repository.dailyTransfers(11L, day, day.plusSeconds(86400)))
            .thenReturn(List.of(new DailyTransferRecord(
                day, new BigDecimal("500"), new BigDecimal("300")
            )));

        var summary = service.summary(7L, day.toEpochMilli(), day.plusSeconds(86400).toEpochMilli());

        assertThat(summary.deposits()).isEqualByComparingTo("500");
        assertThat(summary.withdrawals()).isEqualByComparingTo("300");
        assertThat(summary.netChange()).isEqualByComparingTo("200");
        assertThat(summary.cumulative()).singleElement().satisfies(point -> {
            assertThat(point.deposits()).isEqualByComparingTo("500");
            assertThat(point.withdrawals()).isEqualByComparingTo("300");
            assertThat(point.netChange()).isEqualByComparingTo("200");
        });
    }

    @Test
    void symbolSummaryReturnsAllRetainedClosedEpisodeTotalsWithoutDateFilters() {
        connection();
        when(repository.findSymbolSummaries(11L)).thenReturn(List.of(
            new SymbolSummaryRecord(
                "BTCUSDT", "USDT", 3L, new BigDecimal("13"), new BigDecimal("4"),
                new BigDecimal("9"), 1L
            )
        ));

        var items = service.symbolSummary(7L).items();

        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.symbol()).isEqualTo("BTCUSDT");
            assertThat(item.pnlAsset()).isEqualTo("USDT");
            assertThat(item.closedEpisodeCount()).isEqualTo(3);
            assertThat(item.grossProfit()).isEqualByComparingTo("13");
            assertThat(item.grossLoss()).isEqualByComparingTo("4");
            assertThat(item.netPnl()).isEqualByComparingTo("9");
            assertThat(item.incompleteFinancialEpisodeCount()).isOne();
        });
        verify(repository).findSymbolSummaries(11L);
    }

    @Test
    void episodesAcceptExactThreeCalendarYearRange() {
        long from = Instant.parse("2023-01-01T00:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        when(repository.findConnection(7L)).thenReturn(Optional.of(new ConnectionRecord(
            11L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4},
            "fingerprint", "ACTIVE", null, Instant.parse("2026-01-01T00:00:00Z")
        )));

        var result = service.episodes(7L, from, to, null, null, null, null, null, null, null);

        assertThat(result.items()).isEmpty();
    }

    @Test
    void episodePageDefaultsToTenAndNeedsNoDateRange() {
        connection();

        var result = service.episodes(7L, null, null, null, null, 1, null, null, null, null);

        assertThat(result).isInstanceOfSatisfying(
            wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.EpisodePage.class,
            page -> {
                assertThat(page.items()).isEmpty();
                assertThat(page.page()).isOne();
                assertThat(page.size()).isEqualTo(10);
                assertThat(page.totalItems()).isZero();
                assertThat(page.totalPages()).isZero();
                assertThat(page.hasPrevious()).isFalse();
                assertThat(page.hasNext()).isFalse();
            }
        );
        verify(repository).countEpisodes(
            11L, Instant.parse("2023-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"),
            null, null, null, null, "VISIBLE"
        );
    }

    @Test
    void episodePageAcceptsOneLocalCalendarDayRange() {
        connection();
        Instant from = Instant.parse("2026-11-01T04:00:00Z");
        Instant to = Instant.parse("2026-11-02T05:00:00Z");

        service.episodes(
            7L, from.toEpochMilli(), to.toEpochMilli(), null, null, 1, 10, "btcusdt", "both", "profit"
        );

        verify(repository).countEpisodes(
            11L, from, to, "BTCUSDT", "BOTH", "PROFIT", null, "VISIBLE"
        );
    }

    @Test
    void episodePageCombinesImportantAndHiddenFilters() {
        connection();

        service.episodes(
            7L, null, null, null, null, 1, 10,
            "btcusdt", "long", "profit", true, "hidden"
        );

        verify(repository).countEpisodes(
            11L, null, null, "BTCUSDT", "LONG", "PROFIT", true, "HIDDEN"
        );
    }

    @Test
    void episodePreviewUsesFinestWindowContainingEntryAndExitAndExposesNotional() {
        connection();
        Instant entry = Instant.parse("2025-12-01T00:02:00Z");
        Instant exit = Instant.parse("2025-12-01T15:03:00Z");
        when(repository.countEpisodes(anyLong(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(1L);
        when(repository.findEpisodePage(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyLong()
        )).thenReturn(List.of(episode(entry, exit)));
        List<CandleRecord> hourly = new ArrayList<>();
        for (int hour = 0; hour <= 15; hour++) {
            Instant open = Instant.parse("2025-12-01T00:00:00Z").plusSeconds(hour * 3600L);
            hourly.add(candle(open, open.plusSeconds(3599)));
        }
        when(repository.findCandles(1L, "1h", exit, 120)).thenReturn(hourly);

        var page = service.episodes(7L, null, null, null, null, 1, 10,
            null, null, null, null, null, true);
        var result = page.items().getFirst();

        assertThat(result.entryNotional()).isEqualByComparingTo("100");
        assertThat(result.marketType()).isEqualTo("USD_M_FUTURES");
        assertThat(result.leverage()).isNull();
        assertThat(result.entryInitialMargin()).isNull();
        assertThat(result.preview().timeframe()).isEqualTo("1h");
        assertThat(result.preview().candles()).hasSize(16);
        assertThat(result.preview().entryMarker().executedAtEpochMs()).isEqualTo(entry.toEpochMilli());
        assertThat(result.preview().entryMarker().price()).isEqualByComparingTo("95");
        assertThat(result.preview().exitMarker().executedAtEpochMs()).isEqualTo(exit.toEpochMilli());
        assertThat(result.preview().exitMarker().price()).isEqualByComparingTo("115");
        verify(repository, org.mockito.Mockito.never()).findCandles(1L, "5m", exit, 120);
    }

    @Test
    void episodePreviewFallsBackWhenFinerCandlesHaveMissingIntervals() {
        connection();
        Instant entry = Instant.parse("2025-12-01T00:02:00Z");
        Instant exit = Instant.parse("2025-12-01T01:03:00Z");
        when(repository.countEpisodes(anyLong(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(1L);
        when(repository.findEpisodePage(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyLong()
        )).thenReturn(List.of(episode(entry, exit)));
        when(repository.findCandles(1L, "5m", exit, 120)).thenReturn(List.of(
            candle(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T00:04:59Z")),
            candle(Instant.parse("2025-12-01T01:00:00Z"), Instant.parse("2025-12-01T01:04:59Z"))
        ));
        when(repository.findCandles(1L, "1h", exit, 120)).thenReturn(List.of(
            candle(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T00:59:59Z")),
            candle(Instant.parse("2025-12-01T01:00:00Z"), Instant.parse("2025-12-01T01:59:59Z"))
        ));

        var preview = service.episodes(7L, null, null, null, null, 1, 10,
            null, null, null, null, null, true).items().getFirst().preview();

        assertThat(preview.timeframe()).isEqualTo("1h");
    }

    @Test
    void yearlyCalendarReturnsAllLocalDaysAndClickablePolicyClippedBounds() {
        connection();
        when(repository.episodeCalendar(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), any()
        )).thenReturn(List.of(new TradingJournalRepository.EpisodeCalendarRecord(
            LocalDate.of(2025, 3, 9), "USDT", 2L, new BigDecimal("-0.82")
        )));

        var calendar = service.episodeCalendar(
            7L, 2025, null, null, null, null, null, "America/New_York"
        );

        assertThat(calendar.days()).hasSize(365);
        var day = calendar.days().get(LocalDate.of(2025, 3, 9).getDayOfYear() - 1);
        assertThat(day.episodeCount()).isEqualTo(2);
        assertThat(day.netPnlByAsset()).containsEntry("USDT", new BigDecimal("-0.82"));
        assertThat(day.toEpochMs() - day.fromEpochMs()).isEqualTo(23L * 60 * 60 * 1000);
        verify(repository).episodeCalendar(
            11L, Instant.parse("2025-01-01T05:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"),
            null, null, null, null, "VISIBLE", "America/New_York"
        );
    }

    @Test
    void episodePageClipsASelectedDayThatStraddlesMovingPolicyCutoff() {
        connection();
        Instant from = Instant.parse("2022-12-31T12:00:00Z");
        Instant to = Instant.parse("2023-01-01T12:00:00Z");

        service.episodes(7L, from.toEpochMilli(), to.toEpochMilli(),
            null, null, 1, 10, null, null, null);

        verify(repository).countEpisodes(
            11L, Instant.parse("2023-01-01T00:00:00Z"), to,
            null, null, null, null, "VISIBLE"
        );
    }

    @Test
    void yearlyCalendarDoesNotQueryOutOfPolicyDays() {
        connection();

        var calendar = service.episodeCalendar(7L, 2022, null, null, null, null, null, "UTC");

        assertThat(calendar.days()).hasSize(365);
        assertThat(calendar.days().getFirst().fromEpochMs()).isNull();
        assertThat(calendar.days().getFirst().episodeCount()).isZero();
        verify(repository, org.mockito.Mockito.never()).episodeCalendar(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void yearlyCalendarIncludesLeapDayAndRejectsInvalidYearOrZone() {
        connection();

        var calendar = service.episodeCalendar(7L, 2024, null, null, null, null, null, "UTC");

        assertThat(calendar.days()).hasSize(366);
        assertThat(calendar.days().get(59).date()).isEqualTo(LocalDate.of(2024, 2, 29));
        assertInvalid(() -> service.episodeCalendar(7L, 1969, null, null, null, null, null, "UTC"),
            "year must be between 1970 and 9998.");
        assertInvalid(() -> service.episodeCalendar(7L, 2024, null, null, null, null, null, "Invalid/Zone"),
            "groupTimeZone must be a valid IANA time zone.");
    }

    @Test
    void episodePageWithoutPreviewDoesNotReadCandles() {
        connection();
        when(repository.countEpisodes(anyLong(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(1L);
        when(repository.findEpisodePage(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyLong()
        )).thenReturn(List.of(episode(
            Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z")
        )));

        var page = service.episodes(7L, null, null, null, null, 1, 10, null, null, null);

        var simple = page.items().getFirst();
        assertThat(simple.direction()).isEqualTo("LONG");
        assertThat(simple.status()).isEqualTo("CLOSED");
        assertThat(simple.openedAt()).isEqualTo(Instant.parse("2025-12-01T00:00:00Z"));
        assertThat(simple.closedAt()).isEqualTo(Instant.parse("2025-12-01T01:00:00Z"));
        assertThat(simple.averageEntryPrice()).isEqualByComparingTo("100");
        assertThat(simple.averageExitPrice()).isEqualByComparingTo("110");
        assertThat(simple.entryNotional()).isEqualByComparingTo("100");
        assertThat(simple.pnlAsset()).isEqualTo("USDT");
        assertThat(simple.preview()).isNull();
        verify(repository, org.mockito.Mockito.never()).findCandles(anyLong(), anyString(), any(), anyInt());
    }

    @Test
    void simpleOpenEpisodeKeepsEntryNotionalAndNullableExitFieldsWithoutCandles() {
        connection();
        Instant entry = Instant.parse("2025-12-01T00:00:00Z");
        when(repository.countEpisodes(anyLong(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(1L);
        when(repository.findEpisodePage(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyLong()
        )).thenReturn(List.of(episode(entry, null)));

        var simple = service.episodes(7L, null, null, null, null, 1, 10,
            null, null, null, null, null, false).items().getFirst();

        assertThat(simple.status()).isEqualTo("OPEN");
        assertThat(simple.openedAt()).isEqualTo(entry);
        assertThat(simple.closedAt()).isNull();
        assertThat(simple.averageExitPrice()).isNull();
        assertThat(simple.outcome()).isNull();
        assertThat(simple.entryNotional()).isEqualByComparingTo("100");
        assertThat(simple.preview()).isNull();
        verify(repository, org.mockito.Mockito.never()).findCandles(anyLong(), anyString(), any(), anyInt());
    }

    @Test
    void openEpisodePreviewUsesRecentFiveMinuteCandlesWithoutExitMarker() {
        connection();
        Instant entry = Instant.parse("2025-12-01T00:00:00Z");
        when(repository.countEpisodes(anyLong(), any(), any(), any(), any(), any(), any(), any()))
            .thenReturn(1L);
        when(repository.findEpisodePage(
            anyLong(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyLong()
        )).thenReturn(List.of(episode(entry, null)));
        when(repository.findCandles(1L, "5m", clock.instant(), 120)).thenReturn(List.of(
            candle(clock.instant().minusSeconds(300), clock.instant().minusSeconds(1))
        ));

        var preview = service.episodes(7L, null, null, null, null, 1, 10,
            null, null, null, null, null, true).items().getFirst().preview();

        assertThat(preview.timeframe()).isEqualTo("5m");
        assertThat(preview.candles()).hasSize(1);
        assertThat(preview.entryMarker()).isNull();
        assertThat(preview.exitMarker()).isNull();
    }

    @Test
    void cursorCannotBeReusedWithDifferentVisibilityOrImportanceFilters() {
        connection();
        when(repository.maxEpisodeId(11L)).thenReturn(100L);
        when(repository.findEpisodes(
            anyLong(), anyLong(), any(Instant.class), any(Instant.class), nullable(Instant.class),
            nullable(Long.class), nullable(String.class), nullable(String.class), nullable(String.class),
            nullable(Boolean.class), anyString(), anyInt()
        )).thenReturn(List.of(
            episode(Instant.parse("2025-12-02T00:00:00Z"), Instant.parse("2025-12-02T01:00:00Z")),
            episode(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"))
        ));
        long from = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        var first = (wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.EpisodeList) service.episodes(
            7L, from, to, 1, null, null, null, null, null, null, true, "VISIBLE"
        );

        assertInvalid(() -> service.episodes(
            7L, from, to, 1, first.nextCursor(), null, null, null, null, null, true, "ALL"
        ), "cursor does not match the current filters.");
        assertInvalid(() -> service.episodes(
            7L, from, to, 1, first.nextCursor(), null, null, null, null, null, false, "VISIBLE"
        ), "cursor does not match the current filters.");
    }

    @Test
    void updateEpisodeStateRejectsEmptyPatchBeforeReadingConnection() {
        assertInvalid(() -> service.updateEpisodeState(7L, 99L, null, null),
            "important or hidden must be provided.");

        verifyNoInteractions(repository);
    }

    @Test
    void freeImportantEpisodesAreUnlimited() {
        connection();
        JournalPolicy free = new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000);
        when(policyService.resolve(7L)).thenReturn(free);
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(
            episode(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"))
        ));
        when(repository.countImportantEpisodesForUser(7L)).thenReturn(100L);

        var state = service.updateEpisodeState(7L, 99L, true, null);

        assertThat(state.importantUsage().current()).isEqualTo(101L);
        assertThat(state.importantUsage().limit()).isNull();
        assertThat(state.importantUsage().unlimited()).isTrue();
        verify(repository).updateEpisodeState(11L, 99L, true, null);
    }

    @Test
    void paidEpisodeStateUpdateIsUnlimitedAndPreservesUnspecifiedHiddenState() {
        connection();
        EpisodeRecord episode = new EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("100"), new BigDecimal("110"), 2,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            "USDT", "{}", true, "NONE", "BREAKEVEN", null, false, true
        );
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(episode));
        when(repository.countImportantEpisodesForUser(7L)).thenReturn(120L);

        var state = service.updateEpisodeState(7L, 99L, true, null);

        assertThat(state.important()).isTrue();
        assertThat(state.hidden()).isTrue();
        assertThat(state.importantUsage().current()).isEqualTo(121L);
        assertThat(state.importantUsage().limit()).isNull();
        assertThat(state.importantUsage().unlimited()).isTrue();
        verify(repository).updateEpisodeState(11L, 99L, true, null);
    }

    @Test
    void importantEpisodeBeforePolicyCutoffKeepsDetailChartAndMemoAccess() {
        connection();
        Instant openedAt = Instant.parse("2022-12-01T00:00:00Z");
        EpisodeRecord important = new EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "OPEN", openedAt, null,
            BigDecimal.ONE, BigDecimal.ZERO, new BigDecimal("100"), null, 1,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            "USDT", "{}", true, "NONE", null, "old", true, false
        );
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(important));
        when(repository.findEpisodeEvents(11L, 99L)).thenReturn(List.of(
            event(0, "INITIAL_ENTRY", 700L, openedAt, "1", "100")
        ));

        var detail = service.detail(7L, 99L);
        service.updateMemo(7L, 99L, "updated");

        assertThat(detail.episode().important()).isTrue();
        assertThat(detail.events()).hasSize(1);
        assertThat(detail.events().getFirst().charts()).containsKeys("5m", "1h", "4h", "1d", "1w");
        verify(repository).updateMemo(11L, 99L, "updated");
    }

    @Test
    void downgradedFreeAccountKeepsImportantEpisodes() {
        connection();
        JournalPolicy free = new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000);
        when(policyService.resolve(7L)).thenReturn(free);
        EpisodeRecord grandfathered = new EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("100"), new BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, true, false
        );
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(grandfathered));
        when(repository.countImportantEpisodesForUser(7L)).thenReturn(101L);

        var state = service.updateEpisodeState(7L, 99L, true, true);

        assertThat(state.important()).isTrue();
        assertThat(state.hidden()).isTrue();
        assertThat(state.importantUsage().current()).isEqualTo(101L);
        assertThat(state.importantUsage().limit()).isNull();
        assertThat(state.importantUsage().unlimited()).isTrue();
        verify(repository).updateEpisodeState(11L, 99L, true, true);
    }

    @Test
    void paidPolicyCannotPromoteAHiddenHistoricalNonImportantEpisodePastItsCutoff() {
        connection();
        EpisodeRecord historical = new EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("100"), new BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, false, true
        );
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(historical));

        assertThatThrownBy(() -> service.updateEpisodeState(7L, 99L, true, null))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND);
                assertThat(exception.getCode()).isEqualTo("TRADING_EPISODE_NOT_FOUND");
            });
        verify(repository, org.mockito.Mockito.never()).updateEpisodeState(anyLong(), anyLong(), any(), any());
    }

    @Test
    void historicalNonImportantEpisodeCanChangeHiddenStateWithoutBeingRevived() {
        connection();
        EpisodeRecord historical = new EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("100"), new BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, false, false
        );
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(historical));
        when(repository.countImportantEpisodesForUser(7L)).thenReturn(12L);

        var state = service.updateEpisodeState(7L, 99L, null, true);

        assertThat(state.important()).isFalse();
        assertThat(state.hidden()).isTrue();
        assertThat(state.importantUsage().current()).isEqualTo(12L);
        verify(repository).updateEpisodeState(11L, 99L, null, true);
    }

    @Test
    void episodeRemovedDuringStateUpdateReturnsNotFoundContract() {
        connection();
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(
            episode(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"))
        ));
        doThrow(new org.springframework.dao.EmptyResultDataAccessException(1))
            .when(repository).updateEpisodeState(11L, 99L, null, true);

        assertThatThrownBy(() -> service.updateEpisodeState(7L, 99L, null, true))
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getStatus()).isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND);
                assertThat(exception.getCode()).isEqualTo("TRADING_EPISODE_NOT_FOUND");
            });
    }

    @Test
    void historicalImportantEpisodeCanBeReleasedAfterDowngrade() {
        connection();
        EpisodeRecord historical = new EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("100"), new BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, true, true
        );
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(historical));
        when(repository.countImportantEpisodesForUser(7L)).thenReturn(101L);

        var state = service.updateEpisodeState(7L, 99L, false, null);

        assertThat(state.important()).isFalse();
        assertThat(state.hidden()).isTrue();
        assertThat(state.importantUsage().current()).isEqualTo(100L);
        verify(repository).updateEpisodeState(11L, 99L, false, null);
    }

    @Test
    void legacyImportantCursorAllowsHistoricalDataButCapsEachRequestAtThreeCalendarYears() {
        connection();
        long from = Instant.parse("2010-01-01T00:00:00Z").toEpochMilli();
        long exactThreeYears = Instant.parse("2013-01-01T00:00:00Z").toEpochMilli();

        var result = service.episodes(
            7L, from, exactThreeYears, 30, null, null, null,
            null, null, null, true, "ALL"
        );

        assertThat(result.items()).isEmpty();
        assertThatThrownBy(() -> service.episodes(
            7L, from, exactThreeYears + 1, 30, null, null, null,
            null, null, null, true, "ALL"
        )).isInstanceOfSatisfying(TradingJournalApiException.class,
            exception -> assertThat(exception.getCode()).isEqualTo("TRADING_JOURNAL_POLICY_RANGE_EXCEEDED"));
    }

    @Test
    void partiallyCompletedJobUsesArchiveRetryTimeAndKeepsItsTerminalTimestamp() {
        connection();
        var syncId = java.util.UUID.randomUUID();
        Instant completedAt = Instant.parse("2026-01-01T00:00:00Z");
        Instant retryAt = Instant.parse("2026-02-01T00:00:00Z");
        when(repository.findJob(11L, syncId)).thenReturn(Optional.of(new TradingJournalRepository.SyncJobRecord(
            syncId, "INITIAL", "PARTIALLY_COMPLETED", completedAt.minusSeconds(1000), completedAt,
            100, 200, 23, 16, null, List.of(), completedAt, completedAt, completedAt)));
        when(repository.findArchiveRetryAt(syncId)).thenReturn(Optional.of(retryAt));

        var result = service.job(7L, syncId);

        assertThat(result.status()).isEqualTo("PARTIALLY_COMPLETED");
        assertThat(result.completedAt()).isEqualTo(completedAt);
        assertThat(result.retryAt()).isEqualTo(retryAt);
    }

    @Test
    void connectionAndWalletPageExposeJournalPolicyAndSafeWalletFields() {
        connection();
        java.util.UUID resumableSyncId = java.util.UUID.randomUUID();
        when(repository.findWaitingFullJobId(11L)).thenReturn(Optional.of(resumableSyncId));
        java.util.UUID lastSyncId = java.util.UUID.randomUUID();
        Instant retryAt = Instant.parse("2026-02-01T00:00:00Z");
        when(repository.findLastForegroundJobId(11L)).thenReturn(Optional.of(lastSyncId));
        when(repository.findHistoryBackfill(11L)).thenReturn(Optional.of(
            new TradingJournalRepository.HistoryBackfillRecord(resumableSyncId, "WAITING_QUOTA", 10, retryAt)));
        Instant occurredAt = Instant.parse("2025-12-01T00:00:00Z");
        when(repository.countWalletTransactions(
            11L, Instant.parse("2023-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"), "DEPOSIT"
        )).thenReturn(1L);
        when(repository.findWalletTransactionPage(
            11L, Instant.parse("2023-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"),
            "DEPOSIT", 10, 0
        )).thenReturn(List.of(new TradingJournalRepository.WalletTransactionRecord(
            1L, "DEPOSIT", "record-1", "USDT", new BigDecimal("100"), null,
            "ETH", "1", "COMPLETED", "tx-1", occurredAt, occurredAt.plusSeconds(60)
        )));

        var connection = service.connection(7L);
        var page = service.walletTransactions(7L, null, null, 1, 10, "deposit");

        assertThat(connection.journalTier()).isEqualTo("PAID");
        assertThat(connection.resumableSyncId()).isEqualTo(resumableSyncId);
        assertThat(connection.lastSyncId()).isEqualTo(lastSyncId);
        assertThat(connection.historyBackfill().remainingWindows()).isEqualTo(10);
        assertThat(connection.historyBackfill().retryAt()).isEqualTo(retryAt);
        assertThat(connection.limits().historyYears()).isEqualTo(3);
        assertThat(connection.limits().maxFills()).isEqualTo(50_000);
        assertThat(connection.limits().maxLedgerEvents()).isEqualTo(100_000);
        assertThat(page.items()).singleElement().satisfies(transaction -> {
            assertThat(transaction.recordId()).isEqualTo("record-1");
            assertThat(transaction.direction()).isEqualTo("DEPOSIT");
            assertThat(transaction.statusNormalized()).isEqualTo("COMPLETED");
        });
    }

    @Test
    void pageModeRejectsPartialDateOverTwentySixHoursCursorAndLegacyLimit() {
        long from = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-01-02T02:00:00.001Z").toEpochMilli();

        assertInvalid(() -> service.episodes(7L, from, null, null, null, 1, 10, null, null, null),
            "from and to must be provided together.");
        assertInvalid(() -> service.episodes(7L, from, to, null, null, 1, 10, null, null, null),
            "page date range must not exceed 26 hours.");
        assertInvalid(() -> service.episodes(7L, null, null, null, "cursor", 1, 10, null, null, null),
            "page mode cannot be combined with limit or cursor.");
        assertInvalid(() -> service.episodes(7L, null, null, 10, null, 1, 10, null, null, null),
            "page mode cannot be combined with limit or cursor.");

        verifyNoInteractions(repository);
    }

    @Test
    void pageModeValidatesPageAndSize() {
        assertInvalid(() -> service.ledger(7L, null, null, null, null, 0, 10, null),
            "page must be at least 1.");
        assertInvalid(() -> service.ledger(7L, null, null, null, null, 1, 0, null),
            "size must be between 1 and 100.");
        assertInvalid(() -> service.ledger(7L, null, null, null, null, 1, 101, null),
            "size must be between 1 and 100.");
        assertInvalid(() -> service.ledger(7L, null, null, null, null, null, 10, null),
            "size requires page.");

        verifyNoInteractions(repository);
    }

    @Test
    void initialEntryActionIncludesFinalExitAtTimeframeBoundaryAcrossEveryTimeframe() {
        connection();
        Instant entryAt = Instant.parse("2026-01-01T00:02:00Z");
        Instant exitAt = Instant.parse("2026-01-01T00:05:00Z");
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(episode(entryAt, exitAt)));
        when(repository.findEpisodeEvents(11L, 99L)).thenReturn(List.of(
            event(0, "INITIAL_ENTRY", 700L, entryAt, "0.25", "100"),
            event(1, "SCALE_IN", 700L, entryAt.plusSeconds(1), "0.5", "104"),
            event(2, "PARTIAL_EXIT", 800L, exitAt.minusSeconds(1), "0.25", "108"),
            event(3, "FINAL_EXIT", 800L, exitAt, "0", "112")
        ));
        when(repository.findCandles(anyLong(), anyString(), any(Instant.class), anyInt()))
            .thenReturn(List.of(candle(
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:04:59.999Z")
            )));
        when(repository.findCandlesAfter(
            anyLong(), anyString(), any(Instant.class), nullable(Instant.class), anyInt()
        )).thenReturn(List.of(candle(exitAt, exitAt.plusSeconds(299))));

        var result = service.detail(7L, 99L);

        assertThat(result.actions().getFirst().type()).isEqualTo("INITIAL_ENTRY");
        assertThat(result.actions().getFirst().fillCount()).isEqualTo(2);
        assertThat(result.actions().getFirst().charts()).containsOnlyKeys("5m", "1h", "4h", "1d", "1w");
        assertThat(result.actions().getFirst().charts().values()).allSatisfy(chart -> {
            assertThat(chart.marker().executedAtEpochMs()).isEqualTo(entryAt.plusSeconds(1).toEpochMilli());
            assertThat(chart.marker().price()).isEqualByComparingTo("102");
            assertThat(chart.continuationStartIndex()).isOne();
            assertThat(chart.candles()).hasSize(2);
            assertThat(chart.continuationStatus()).isEqualTo(ChartContinuationStatus.FINAL_EXIT_INCLUDED);
            assertThat(chart.finalExitMarker()).isNotNull();
            assertThat(chart.finalExitMarker().executedAtEpochMs()).isEqualTo(exitAt.toEpochMilli());
            assertThat(chart.finalExitMarker().price()).isEqualByComparingTo("110");
        });
        assertThat(result.events().getFirst().charts().values()).allSatisfy(chart -> {
            assertThat(chart.candles()).hasSize(1);
            assertThat(chart.continuationStartIndex()).isOne();
            assertThat(chart.finalExitMarker()).isNull();
            assertThat(chart.continuationStatus()).isEqualTo(ChartContinuationStatus.NONE);
        });
        assertThat(result.actions().getLast().charts().values()).allSatisfy(chart ->
            assertThat(chart.continuationStatus()).isEqualTo(ChartContinuationStatus.NONE)
        );
    }

    @Test
    void detailCanOmitRawChartsWithoutLosingFillsOrPresentationCharts() {
        connection();
        Instant entryAt = Instant.parse("2026-01-01T00:02:00Z");
        Instant exitAt = entryAt.plusSeconds(300);
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(episode(entryAt, exitAt)));
        when(repository.findEpisodeEvents(11L, 99L)).thenReturn(List.of(
            event(0, "INITIAL_ENTRY", 700L, entryAt, "1", "100"),
            event(1, "FINAL_EXIT", 800L, exitAt, "0", "110")
        ));
        when(repository.findCandles(anyLong(), anyString(), any(Instant.class), anyInt()))
            .thenReturn(List.of(candle(entryAt.minusSeconds(300), entryAt.minusMillis(1))));

        var detail = service.detail(7L, 99L, false);

        assertThat(detail.events()).hasSize(2).allSatisfy(event -> {
            assertThat(event.fill()).isNotNull();
            assertThat(event.charts()).isEmpty();
        });
        assertThat(detail.actions()).hasSize(2);
        assertThat(detail.actions().getFirst().charts()).containsOnlyKeys("5m", "1h", "4h", "1d", "1w");
        assertThat(detail.actions().getLast().charts()).containsOnlyKeys("5m", "1h", "4h", "1d", "1w");
        verify(repository, org.mockito.Mockito.times(10))
            .findCandles(anyLong(), anyString(), any(Instant.class), anyInt());
        verify(repository, org.mockito.Mockito.times(5))
            .findCandlesAfter(anyLong(), anyString(), any(Instant.class), nullable(Instant.class), anyInt());
    }

    @Test
    void closedInitialEntryActionStopsAfterOneHundredTwentyCandlesWhenExitIsBeyondCap() {
        connection();
        Instant entryAt = Instant.parse("2026-01-01T00:02:00Z");
        Instant exitAt = entryAt.plusSeconds(121L * 300L);
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(episode(entryAt, exitAt)));
        when(repository.findEpisodeEvents(11L, 99L)).thenReturn(List.of(
            event(0, "INITIAL_ENTRY", 700L, entryAt, "1", "100"),
            event(1, "FINAL_EXIT", 800L, exitAt, "0", "110")
        ));
        when(repository.findCandles(anyLong(), anyString(), any(Instant.class), anyInt()))
            .thenReturn(List.of(candle(entryAt.minusSeconds(120), entryAt.plusSeconds(179))));
        List<CandleRecord> continuation = new ArrayList<>();
        for (int index = 1; index <= 120; index++) {
            Instant openTime = entryAt.plusSeconds(index * 300L);
            continuation.add(candle(openTime, openTime.plusSeconds(299)));
        }
        when(repository.findCandlesAfter(
            anyLong(), anyString(), any(Instant.class), nullable(Instant.class), anyInt()
        )).thenReturn(continuation);

        var chart = service.detail(7L, 99L).actions().getFirst().charts().get("5m");

        assertThat(chart.continuationStartIndex()).isOne();
        assertThat(chart.candles()).hasSize(121);
        assertThat(chart.continuationStatus()).isEqualTo(ChartContinuationStatus.CAPPED_120);
        assertThat(chart.finalExitMarker()).isNull();
    }

    @Test
    void openInitialEntryActionIncludesAvailableContinuationWithoutExitMarker() {
        connection();
        Instant entryAt = Instant.parse("2026-01-01T00:02:00Z");
        when(repository.findEpisode(11L, 99L)).thenReturn(Optional.of(episode(entryAt, null)));
        when(repository.findEpisodeEvents(11L, 99L)).thenReturn(List.of(
            event(0, "INITIAL_ENTRY", 700L, entryAt, "1", "100")
        ));
        when(repository.findCandles(anyLong(), anyString(), any(Instant.class), anyInt()))
            .thenReturn(List.of(candle(entryAt.minusSeconds(120), entryAt.plusSeconds(179))));
        when(repository.findCandlesAfter(
            anyLong(), anyString(), any(Instant.class), nullable(Instant.class), anyInt()
        )).thenReturn(List.of(
            candle(entryAt.plusSeconds(300), entryAt.plusSeconds(599)),
            candle(entryAt.plusSeconds(600), entryAt.plusSeconds(899))
        ));

        var chart = service.detail(7L, 99L).actions().getFirst().charts().get("5m");

        assertThat(chart.continuationStartIndex()).isOne();
        assertThat(chart.candles()).hasSize(3);
        assertThat(chart.continuationStatus()).isEqualTo(ChartContinuationStatus.OPEN_POSITION_120);
        assertThat(chart.finalExitMarker()).isNull();
    }

    private void connection() {
        when(repository.findConnection(7L)).thenReturn(Optional.of(new ConnectionRecord(
            11L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4},
            "fingerprint", "ACTIVE", null, Instant.parse("2026-01-01T00:00:00Z")
        )));
    }

    private EpisodeRecord episode(Instant openedAt, Instant closedAt) {
        return new EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", closedAt == null ? "OPEN" : "CLOSED",
            openedAt, closedAt, BigDecimal.ONE, closedAt == null ? BigDecimal.ZERO : BigDecimal.ONE,
            new BigDecimal("100"), closedAt == null ? null : new BigDecimal("110"),
            closedAt == null ? 1 : 2, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            "USDT", "{}", true, "ALLOCATED", closedAt == null ? null : "BREAKEVEN", null,
            false, false, new BigDecimal("95"), closedAt == null ? null : new BigDecimal("115")
        );
    }

    private EventRecord event(
        int sequence,
        String type,
        long orderId,
        Instant executedAt,
        String positionQuantityAfter,
        String price
    ) {
        return new EventRecord(
            sequence, type, BigDecimal.ONE, new BigDecimal(positionQuantityAfter), BigDecimal.ZERO,
            BigDecimal.ZERO, sequence + 1L, sequence + 100L, orderId, executedAt.toEpochMilli(), executedAt,
            "FINAL_EXIT".equals(type) ? "SELL" : "BUY", "BOTH", new BigDecimal(price), BigDecimal.ONE,
            new BigDecimal(price), BigDecimal.ZERO, "USDT", BigDecimal.ZERO, false
        );
    }

    private CandleRecord candle(Instant openTime, Instant closeTime) {
        return new CandleRecord(
            openTime, closeTime, new BigDecimal("100"), new BigDecimal("110"),
            new BigDecimal("90"), new BigDecimal("105"), BigDecimal.ONE
        );
    }

    private void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String message) {
        assertThatThrownBy(callable)
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("TRADING_INVALID_REQUEST");
                assertThat(exception.getMessage()).isEqualTo(message);
            });
    }
}
