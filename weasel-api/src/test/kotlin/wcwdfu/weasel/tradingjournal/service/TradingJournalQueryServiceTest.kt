package wcwdfu.weasel.tradingjournal.service

import java.util.ArrayList
import java.util.Optional
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.ChartContinuationStatus
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.CandleRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DailyTransferRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EventRecord
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.SymbolSummaryRecord

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.dao.EmptyResultDataAccessException
import org.springframework.http.HttpStatus
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.*
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.*
import java.util.function.Consumer

class TradingJournalQueryServiceTest {
    private val repository: TradingJournalRepository =
        Mockito.mock<TradingJournalRepository>(TradingJournalRepository::class.java)
    private val policyService: TradingJournalPolicyService =
        Mockito.mock<TradingJournalPolicyService>(TradingJournalPolicyService::class.java)
    private val clock: Clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
    private val service = TradingJournalQueryService(
        repository, ObjectMapper(), PositionEpisodeActionAggregator(), policyService, clock
    )

    @BeforeEach
    fun policy() {
        org.mockito.kotlin.whenever(repository.findStoredCounts(ArgumentMatchers.anyLong())).thenReturn(StoredCountsRecord(0, 0))
        val policy = JournalPolicy(JournalTier.PAID, 3, 50000, 100000)
        org.mockito.kotlin.whenever(policyService.resolve(ArgumentMatchers.anyLong())).thenReturn(policy)
        org.mockito.kotlin.whenever(
            policyService.cutoff(
                org.mockito.kotlin.anyOrNull<JournalPolicy>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        )
            .thenReturn(Instant.parse("2023-01-01T00:00:00Z"))
    }

    @Test
    fun episodesRejectMissingRangeBeforeReadingConnection() {
        assertInvalid(
            ThrowingCallable { service.episodes(7L, null, null, null, null, null, null, null, null, null) },
            "from and to are required."
        )

        Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun ledgerRejectsNonIncreasingRangeBeforeReadingConnection() {
        val instant = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()

        assertInvalid(
            ThrowingCallable { service.ledger(7L, instant, instant, null, null, null, null, null) },
            "from must be before to."
        )

        Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun summaryRejectsRangeOutsideTheEffectiveJournalPolicyBeforeReadingConnection() {
        val from = Instant.parse("2023-01-01T00:00:00Z").toEpochMilli()
        val to = Instant.parse("2026-01-01T00:00:00.001Z").toEpochMilli()

        Assertions.assertThatThrownBy(ThrowingCallable { service.summary(7L, from, to) })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("TRADING_JOURNAL_POLICY_RANGE_EXCEEDED")
                    Assertions.assertThat<String?, Any?>(exception.details).containsEntry("journalTier", "PAID")
                        .containsEntry("historyYears", 3)
                        .containsEntry("maxFills", 50000)
                        .containsEntry("maxLedgerEvents", 100000)
                        .containsEntry("earliestAllowedAt", Instant.parse("2023-01-01T00:00:00Z"))
                })

        Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun summaryWithoutDatesUsesTheFreeRetentionWindow() {
        val free = JournalPolicy(JournalTier.FREE, 3, 50000, 100000)
        org.mockito.kotlin.whenever(policyService.resolve(7L)).thenReturn(free)
        val cutoff = Instant.parse("2023-01-01T00:00:00Z")
        org.mockito.kotlin.whenever(policyService.cutoff(free, clock.instant())).thenReturn(cutoff)
        connection()

        val summary = service.summary(7L, null, null)

        Assertions.assertThat(summary.from).isEqualTo(cutoff)
        Assertions.assertThat(summary.to).isEqualTo(clock.instant())
        Mockito.verify<TradingJournalRepository>(repository).dailyTradeFinancials(11L, cutoff, clock.instant())
        Mockito.verify<TradingJournalRepository>(repository).dailyFunding(11L, cutoff, clock.instant())
        Mockito.verify<TradingJournalRepository>(repository).dailyTransfers(11L, cutoff, clock.instant())
    }

    @Test
    fun summaryWithoutDatesUsesThePaidRetentionWindow() {
        val paid = JournalPolicy(JournalTier.PAID, 6, 150000, 300000)
        org.mockito.kotlin.whenever(policyService.resolve(7L)).thenReturn(paid)
        val cutoff = Instant.parse("2020-01-01T00:00:00Z")
        org.mockito.kotlin.whenever(policyService.cutoff(paid, clock.instant())).thenReturn(cutoff)
        connection()

        val summary = service.summary(7L, null, null)

        Assertions.assertThat(summary.from).isEqualTo(cutoff)
        Assertions.assertThat(summary.to).isEqualTo(clock.instant())
        Mockito.verify<TradingJournalRepository>(repository).dailyTradeFinancials(11L, cutoff, clock.instant())
    }

    @Test
    fun summaryRejectsOnlyOneDateBeforeReadingConnection() {
        assertInvalid(
            ThrowingCallable { service.summary(7L, clock.instant().toEpochMilli(), null) },
            "from and to must be provided together."
        )
        assertInvalid(
            ThrowingCallable { service.summary(7L, null, clock.instant().toEpochMilli()) },
            "from and to must be provided together."
        )

        Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun paidPolicyAllowsSixYearSummaryAndImportantEpisodeRange() {
        val paid = JournalPolicy(JournalTier.PAID, 6, 150000, 300000)
        org.mockito.kotlin.whenever(policyService.resolve(7L)).thenReturn(paid)
        org.mockito.kotlin.whenever(policyService.cutoff(paid, clock.instant()))
            .thenReturn(Instant.parse("2020-01-01T00:00:00Z"))
        connection()
        val from = Instant.parse("2020-01-01T00:00:00Z").toEpochMilli()
        val to = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()

        service.summary(7L, from, to)
        service.episodes(
            7L, from, to, 10, null, null, null,
            null, null, null, true, "ALL"
        )

        Mockito.verify<TradingJournalRepository>(repository).findEpisodes(
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            ArgumentMatchers.nullable<Instant?>(Instant::class.java),
            ArgumentMatchers.nullable<Long?>(Long::class.java),
            ArgumentMatchers.nullable<String?>(
                String::class.java
            ),
            ArgumentMatchers.nullable<String?>(String::class.java),
            ArgumentMatchers.nullable<String?>(String::class.java),
            org.mockito.kotlin.anyOrNull<Boolean>(),
            ArgumentMatchers.anyString(),
            ArgumentMatchers.anyInt()
        )
    }

    @Test
    fun summaryPreservesGrossDepositAndWithdrawalOnTheSameDay() {
        connection()
        val day = Instant.parse("2025-12-01T00:00:00Z")
        org.mockito.kotlin.whenever(repository.dailyTransfers(11L, day, day.plusSeconds(86400)))
            .thenReturn(
                java.util.List.of<DailyTransferRecord>(
                    DailyTransferRecord(
                        day, BigDecimal("500"), BigDecimal("300")
                    )
                )
            )

        val summary = service.summary(7L, day.toEpochMilli(), day.plusSeconds(86400).toEpochMilli())

        Assertions.assertThat(summary.deposits).isEqualByComparingTo("500")
        Assertions.assertThat(summary.withdrawals).isEqualByComparingTo("300")
        Assertions.assertThat(summary.netChange).isEqualByComparingTo("200")
        Assertions.assertThat<SummaryPoint?>(summary.cumulative).singleElement()
            .satisfies(ThrowingConsumer { point: SummaryPoint ->
                Assertions.assertThat(point.deposits).isEqualByComparingTo("500")
                Assertions.assertThat(point.withdrawals).isEqualByComparingTo("300")
                Assertions.assertThat(point.netChange).isEqualByComparingTo("200")
            })
    }

    @Test
    fun symbolSummaryReturnsAllRetainedClosedEpisodeTotalsWithoutDateFilters() {
        connection()
        org.mockito.kotlin.whenever(repository.findSymbolSummaries(11L)).thenReturn(
            java.util.List.of<SymbolSummaryRecord>(
                SymbolSummaryRecord(
                    "BTCUSDT", "USDT", 3L, BigDecimal("13"), BigDecimal("4"),
                    BigDecimal("9"), 1L
                )
            )
        )

        val items = service.symbolSummary(7L).items

        Assertions.assertThat<SymbolProfitLoss?>(items).singleElement()
            .satisfies(ThrowingConsumer { item: SymbolProfitLoss ->
                Assertions.assertThat(item.symbol).isEqualTo("BTCUSDT")
                Assertions.assertThat(item.pnlAsset).isEqualTo("USDT")
                Assertions.assertThat(item.closedEpisodeCount).isEqualTo(3)
                Assertions.assertThat(item.grossProfit).isEqualByComparingTo("13")
                Assertions.assertThat(item.grossLoss).isEqualByComparingTo("4")
                Assertions.assertThat(item.netPnl).isEqualByComparingTo("9")
                Assertions.assertThat(item.incompleteFinancialEpisodeCount).isOne()
            })
        Mockito.verify<TradingJournalRepository>(repository).findSymbolSummaries(11L)
    }

    @Test
    fun episodesAcceptExactThreeCalendarYearRange() {
        val from = Instant.parse("2023-01-01T00:00:00Z").toEpochMilli()
        val to = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        org.mockito.kotlin.whenever(repository.findConnection(7L)).thenReturn(
            Optional.of<ConnectionRecord>(
                ConnectionRecord(
                    11L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
                    "fingerprint", "ACTIVE", null, Instant.parse("2026-01-01T00:00:00Z")
                )
            )
        )

        val result = service.episodes(7L, from, to, null, null, null, null, null, null, null)

        Assertions.assertThat<Episode?>(result.items).isEmpty()
    }

    @Test
    fun episodePageDefaultsToTenAndNeedsNoDateRange() {
        connection()

        val result = service.episodes(7L, null, null, null, null, 1, null, null, null, null)

        Assertions.assertThat<EpisodeCollection?>(result).isInstanceOfSatisfying<EpisodePage?>(
            EpisodePage::class.java,
            Consumer { page: EpisodePage ->
                Assertions.assertThat<Episode?>(page.items).isEmpty()
                Assertions.assertThat(page.page).isOne()
                Assertions.assertThat(page.size).isEqualTo(10)
                Assertions.assertThat(page.totalItems).isZero()
                Assertions.assertThat(page.totalPages).isZero()
                Assertions.assertThat(page.hasPrevious).isFalse()
                Assertions.assertThat(page.hasNext).isFalse()
            }
        )
        Mockito.verify<TradingJournalRepository>(repository).countEpisodes(
            11L, Instant.parse("2023-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"),
            null, null, null, null, "VISIBLE"
        )
    }

    @Test
    fun episodePageAcceptsOneLocalCalendarDayRange() {
        connection()
        val from = Instant.parse("2026-11-01T04:00:00Z")
        val to = Instant.parse("2026-11-02T05:00:00Z")

        service.episodes(
            7L, from.toEpochMilli(), to.toEpochMilli(), null, null, 1, 10, "btcusdt", "both", "profit"
        )

        Mockito.verify<TradingJournalRepository>(repository).countEpisodes(
            11L, from, to, "BTCUSDT", "BOTH", "PROFIT", null, "VISIBLE"
        )
    }

    @Test
    fun episodePageCombinesImportantAndHiddenFilters() {
        connection()

        service.episodes(
            7L, null, null, null, null, 1, 10,
            "btcusdt", "long", "profit", true, "hidden"
        )

        Mockito.verify<TradingJournalRepository>(repository).countEpisodes(
            11L, null, null, "BTCUSDT", "LONG", "PROFIT", true, "HIDDEN"
        )
    }

    @Test
    fun episodePreviewUsesFinestWindowContainingEntryAndExitAndExposesNotional() {
        connection()
        val entry = Instant.parse("2025-12-01T00:02:00Z")
        val exit = Instant.parse("2025-12-01T15:03:00Z")
        org.mockito.kotlin.whenever(
            repository.countEpisodes(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        )
            .thenReturn(1L)
        org.mockito.kotlin.whenever(
            repository.findEpisodePage(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                ArgumentMatchers.anyInt(),
                ArgumentMatchers.anyLong()
            )
        ).thenReturn(java.util.List.of<EpisodeRecord>(episode(entry, exit)))
        val hourly: MutableList<CandleRecord> = ArrayList<CandleRecord>()
        for (hour in 0..15) {
            val open = Instant.parse("2025-12-01T00:00:00Z").plusSeconds(hour * 3600L)
            hourly.add(candle(open, open.plusSeconds(3599)))
        }
        org.mockito.kotlin.whenever(repository.findCandles(1L, "1h", exit, 120)).thenReturn(hourly)

        val page = service.episodes(
            7L, null, null, null, null, 1, 10,
            null, null, null, null, null, true
        )
        val result: Episode = page.items!!.first()

        Assertions.assertThat(result.entryNotional).isEqualByComparingTo("100")
        Assertions.assertThat(result.marketType).isEqualTo("USD_M_FUTURES")
        Assertions.assertThat(result.leverage).isNull()
        Assertions.assertThat(result.entryInitialMargin).isNull()
        Assertions.assertThat(result.preview!!.timeframe).isEqualTo("1h")
        Assertions.assertThat<Candle?>(result.preview.candles).hasSize(16)
        Assertions.assertThat(result.preview.entryMarker!!.executedAtEpochMs).isEqualTo(entry.toEpochMilli())
        Assertions.assertThat(result.preview.entryMarker.price).isEqualByComparingTo("95")
        Assertions.assertThat(result.preview.exitMarker!!.executedAtEpochMs).isEqualTo(exit.toEpochMilli())
        Assertions.assertThat(result.preview.exitMarker.price).isEqualByComparingTo("115")
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).findCandles(1L, "5m", exit, 120)
    }

    @Test
    fun episodePreviewFallsBackWhenFinerCandlesHaveMissingIntervals() {
        connection()
        val entry = Instant.parse("2025-12-01T00:02:00Z")
        val exit = Instant.parse("2025-12-01T01:03:00Z")
        org.mockito.kotlin.whenever(
            repository.countEpisodes(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        )
            .thenReturn(1L)
        org.mockito.kotlin.whenever(
            repository.findEpisodePage(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                ArgumentMatchers.anyInt(),
                ArgumentMatchers.anyLong()
            )
        ).thenReturn(java.util.List.of<EpisodeRecord>(episode(entry, exit)))
        org.mockito.kotlin.whenever(repository.findCandles(1L, "5m", exit, 120)).thenReturn(
            java.util.List.of<CandleRecord>(
                candle(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T00:04:59Z")),
                candle(Instant.parse("2025-12-01T01:00:00Z"), Instant.parse("2025-12-01T01:04:59Z"))
            )
        )
        org.mockito.kotlin.whenever(repository.findCandles(1L, "1h", exit, 120)).thenReturn(
            java.util.List.of<CandleRecord>(
                candle(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T00:59:59Z")),
                candle(Instant.parse("2025-12-01T01:00:00Z"), Instant.parse("2025-12-01T01:59:59Z"))
            )
        )

        val preview: EpisodePreview = requireNotNull(service.episodes(
            7L, null, null, null, null, 1, 10,
            null, null, null, null, null, true
        ).items!!.first().preview)

        Assertions.assertThat(preview.timeframe).isEqualTo("1h")
    }

    @Test
    fun yearlyCalendarReturnsAllLocalDaysAndClickablePolicyClippedBounds() {
        connection()
        org.mockito.kotlin.whenever(
            repository.episodeCalendar(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        ).thenReturn(
            java.util.List.of<EpisodeCalendarRecord>(
                EpisodeCalendarRecord(
                    LocalDate.of(2025, 3, 9), "USDT", 2L, BigDecimal("-0.82")
                )
            )
        )

        val calendar = service.episodeCalendar(
            7L, 2025, null, null, null, null, null, "America/New_York"
        )

        Assertions.assertThat<EpisodeCalendarDay?>(calendar!!.days).hasSize(365)
        val day = calendar.days!!.get(LocalDate.of(2025, 3, 9).getDayOfYear() - 1)
        Assertions.assertThat(day.episodeCount).isEqualTo(2)
        Assertions.assertThat<String?, BigDecimal?>(day.netPnlByAsset).containsEntry("USDT", BigDecimal("-0.82"))
        Assertions.assertThat(day.toEpochMs!! - day.fromEpochMs!!).isEqualTo(23L * 60 * 60 * 1000)
        Mockito.verify<TradingJournalRepository>(repository).episodeCalendar(
            11L, Instant.parse("2025-01-01T05:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"),
            null, null, null, null, "VISIBLE", "America/New_York"
        )
    }

    @Test
    fun episodePageClipsASelectedDayThatStraddlesMovingPolicyCutoff() {
        connection()
        val from = Instant.parse("2022-12-31T12:00:00Z")
        val to = Instant.parse("2023-01-01T12:00:00Z")

        service.episodes(
            7L, from.toEpochMilli(), to.toEpochMilli(),
            null, null, 1, 10, null, null, null
        )

        Mockito.verify<TradingJournalRepository>(repository).countEpisodes(
            11L, Instant.parse("2023-01-01T00:00:00Z"), to,
            null, null, null, null, "VISIBLE"
        )
    }

    @Test
    fun yearlyCalendarDoesNotQueryOutOfPolicyDays() {
        connection()

        val calendar = service.episodeCalendar(7L, 2022, null, null, null, null, null, "UTC")

        Assertions.assertThat<EpisodeCalendarDay?>(calendar!!.days).hasSize(365)
        Assertions.assertThat(calendar.days!!.first().fromEpochMs).isNull()
        Assertions.assertThat(calendar.days.first().episodeCount).isZero()
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).episodeCalendar(
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<Boolean>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<String>()
        )
    }

    @Test
    fun yearlyCalendarIncludesLeapDayAndRejectsInvalidYearOrZone() {
        connection()

        val calendar = service.episodeCalendar(7L, 2024, null, null, null, null, null, "UTC")

        Assertions.assertThat<EpisodeCalendarDay?>(calendar!!.days).hasSize(366)
        Assertions.assertThat(calendar.days!!.get(59).date).isEqualTo(LocalDate.of(2024, 2, 29))
        assertInvalid(
            ThrowingCallable { service.episodeCalendar(7L, 1969, null, null, null, null, null, "UTC") },
            "year must be between 1970 and 9998."
        )
        assertInvalid(
            ThrowingCallable { service.episodeCalendar(7L, 2024, null, null, null, null, null, "Invalid/Zone") },
            "groupTimeZone must be a valid IANA time zone."
        )
    }

    @Test
    fun episodePageWithoutPreviewDoesNotReadCandles() {
        connection()
        org.mockito.kotlin.whenever(
            repository.countEpisodes(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        )
            .thenReturn(1L)
        org.mockito.kotlin.whenever(
            repository.findEpisodePage(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                ArgumentMatchers.anyInt(),
                ArgumentMatchers.anyLong()
            )
        ).thenReturn(
            java.util.List.of<EpisodeRecord>(
                episode(
                    Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z")
                )
            )
        )

        val page = service.episodes(7L, null, null, null, null, 1, 10, null, null, null)

        val simple: Episode = page.items!!.first()
        Assertions.assertThat(simple.direction).isEqualTo("LONG")
        Assertions.assertThat(simple.status).isEqualTo("CLOSED")
        Assertions.assertThat(simple.openedAt).isEqualTo(Instant.parse("2025-12-01T00:00:00Z"))
        Assertions.assertThat(simple.closedAt).isEqualTo(Instant.parse("2025-12-01T01:00:00Z"))
        Assertions.assertThat(simple.averageEntryPrice).isEqualByComparingTo("100")
        Assertions.assertThat(simple.averageExitPrice).isEqualByComparingTo("110")
        Assertions.assertThat(simple.entryNotional).isEqualByComparingTo("100")
        Assertions.assertThat(simple.pnlAsset).isEqualTo("USDT")
        Assertions.assertThat<EpisodePreview?>(simple.preview).isNull()
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).findCandles(
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            ArgumentMatchers.anyInt()
        )
    }

    @Test
    fun simpleOpenEpisodeKeepsEntryNotionalAndNullableExitFieldsWithoutCandles() {
        connection()
        val entry = Instant.parse("2025-12-01T00:00:00Z")
        org.mockito.kotlin.whenever(
            repository.countEpisodes(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        )
            .thenReturn(1L)
        org.mockito.kotlin.whenever(
            repository.findEpisodePage(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                ArgumentMatchers.anyInt(),
                ArgumentMatchers.anyLong()
            )
        ).thenReturn(java.util.List.of<EpisodeRecord>(episode(entry, null)))

        val simple: Episode = service.episodes(
            7L, null, null, null, null, 1, 10,
            null, null, null, null, null, false
        ).items!!.first()

        Assertions.assertThat(simple.status).isEqualTo("OPEN")
        Assertions.assertThat(simple.openedAt).isEqualTo(entry)
        Assertions.assertThat(simple.closedAt).isNull()
        Assertions.assertThat(simple.averageExitPrice).isNull()
        Assertions.assertThat(simple.outcome).isNull()
        Assertions.assertThat(simple.entryNotional).isEqualByComparingTo("100")
        Assertions.assertThat<EpisodePreview?>(simple.preview).isNull()
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).findCandles(
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyString(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            ArgumentMatchers.anyInt()
        )
    }

    @Test
    fun openEpisodePreviewUsesRecentFiveMinuteCandlesWithoutExitMarker() {
        connection()
        val entry = Instant.parse("2025-12-01T00:00:00Z")
        org.mockito.kotlin.whenever(
            repository.countEpisodes(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>()
            )
        )
            .thenReturn(1L)
        org.mockito.kotlin.whenever(
            repository.findEpisodePage(
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<Boolean>(),
                org.mockito.kotlin.anyOrNull<String>(),
                ArgumentMatchers.anyInt(),
                ArgumentMatchers.anyLong()
            )
        ).thenReturn(java.util.List.of<EpisodeRecord>(episode(entry, null)))
        org.mockito.kotlin.whenever(repository.findCandles(1L, "5m", clock.instant(), 120)).thenReturn(
            java.util.List.of<CandleRecord>(
                candle(clock.instant().minusSeconds(300), clock.instant().minusSeconds(1))
            )
        )

        val preview: EpisodePreview = requireNotNull(service.episodes(
            7L, null, null, null, null, 1, 10,
            null, null, null, null, null, true
        ).items!!.first().preview)

        Assertions.assertThat(preview.timeframe).isEqualTo("5m")
        Assertions.assertThat<Candle?>(preview.candles).hasSize(1)
        Assertions.assertThat<FillMarker?>(preview.entryMarker).isNull()
        Assertions.assertThat<FillMarker?>(preview.exitMarker).isNull()
    }

    @Test
    fun cursorCannotBeReusedWithDifferentVisibilityOrImportanceFilters() {
        connection()
        org.mockito.kotlin.whenever(repository.maxEpisodeId(11L)).thenReturn(100L)
        org.mockito.kotlin.whenever(
            repository.findEpisodes(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyLong(),
                org.mockito.kotlin.any<Instant>(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.nullable<Instant?>(Instant::class.java),
                ArgumentMatchers.nullable<Long?>(Long::class.java),
                ArgumentMatchers.nullable<String?>(String::class.java),
                ArgumentMatchers.nullable<String?>(
                    String::class.java
                ),
                ArgumentMatchers.nullable<String?>(String::class.java),
                ArgumentMatchers.nullable<Boolean?>(Boolean::class.java),
                ArgumentMatchers.anyString(),
                ArgumentMatchers.anyInt()
            )
        ).thenReturn(
            java.util.List.of<EpisodeRecord>(
                episode(Instant.parse("2025-12-02T00:00:00Z"), Instant.parse("2025-12-02T01:00:00Z")),
                episode(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"))
            )
        )
        val from = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli()
        val to = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val first = service.episodes(
            7L, from, to, 1, null, null, null, null, null, null, true, "VISIBLE"
        ) as EpisodeList

        assertInvalid(ThrowingCallable {
            service.episodes(
                7L, from, to, 1, first.nextCursor, null, null, null, null, null, true, "ALL"
            )
        }, "cursor does not match the current filters.")
        assertInvalid(ThrowingCallable {
            service.episodes(
                7L, from, to, 1, first.nextCursor, null, null, null, null, null, false, "VISIBLE"
            )
        }, "cursor does not match the current filters.")
    }

    @Test
    fun updateEpisodeStateRejectsEmptyPatchBeforeReadingConnection() {
        assertInvalid(
            ThrowingCallable { service.updateEpisodeState(7L, 99L, null, null) },
            "important or hidden must be provided."
        )

        Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun freeImportantEpisodesAreUnlimited() {
        connection()
        val free = JournalPolicy(JournalTier.FREE, 3, 50000, 100000)
        org.mockito.kotlin.whenever(policyService.resolve(7L)).thenReturn(free)
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L)).thenReturn(
            Optional.of<EpisodeRecord>(
                episode(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"))
            )
        )
        org.mockito.kotlin.whenever(repository.countImportantEpisodesForUser(7L)).thenReturn(100L)

        val state = service.updateEpisodeState(7L, 99L, true, null)

        Assertions.assertThat(state.importantUsage!!.current).isEqualTo(101L)
        Assertions.assertThat(state.importantUsage.limit).isNull()
        Assertions.assertThat(state.importantUsage.unlimited).isTrue()
        Mockito.verify<TradingJournalRepository>(repository).updateEpisodeState(11L, 99L, true, null)
    }

    @Test
    fun paidEpisodeStateUpdateIsUnlimitedAndPreservesUnspecifiedHiddenState() {
        connection()
        val episode = EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal("100"), BigDecimal("110"), 2,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            "USDT", "{}", true, "NONE", "BREAKEVEN", null, false, true
        )
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(episode))
        org.mockito.kotlin.whenever(repository.countImportantEpisodesForUser(7L)).thenReturn(120L)

        val state = service.updateEpisodeState(7L, 99L, true, null)

        Assertions.assertThat(state.important).isTrue()
        Assertions.assertThat(state.hidden).isTrue()
        Assertions.assertThat(state.importantUsage!!.current).isEqualTo(121L)
        Assertions.assertThat(state.importantUsage.limit).isNull()
        Assertions.assertThat(state.importantUsage.unlimited).isTrue()
        Mockito.verify<TradingJournalRepository>(repository).updateEpisodeState(11L, 99L, true, null)
    }

    @Test
    fun importantEpisodeBeforePolicyCutoffKeepsDetailChartAndMemoAccess() {
        connection()
        val openedAt = Instant.parse("2022-12-01T00:00:00Z")
        val important = EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "OPEN", openedAt, null,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal("100"), null, 1,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            "USDT", "{}", true, "NONE", null, "old", true, false
        )
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(important))
        org.mockito.kotlin.whenever(repository.findEpisodeEvents(11L, 99L)).thenReturn(
            java.util.List.of<EventRecord>(
                event(0, "INITIAL_ENTRY", 700L, openedAt, "1", "100")
            )
        )

        val detail = service.detail(7L, 99L)
        service.updateMemo(7L, 99L, "updated")

        Assertions.assertThat(detail.episode!!.important).isTrue()
        Assertions.assertThat<TradingJournalResponses.Event?>(detail.events).hasSize(1)
        Assertions.assertThat<String?, Chart?>(detail.events!!.first().charts)
            .containsKeys("5m", "1h", "4h", "1d", "1w")
        Mockito.verify<TradingJournalRepository>(repository).updateMemo(11L, 99L, "updated")
    }

    @Test
    fun downgradedFreeAccountKeepsImportantEpisodes() {
        connection()
        val free = JournalPolicy(JournalTier.FREE, 3, 50000, 100000)
        org.mockito.kotlin.whenever(policyService.resolve(7L)).thenReturn(free)
        val grandfathered = EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal("100"), BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, true, false
        )
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(grandfathered))
        org.mockito.kotlin.whenever(repository.countImportantEpisodesForUser(7L)).thenReturn(101L)

        val state = service.updateEpisodeState(7L, 99L, true, true)

        Assertions.assertThat(state.important).isTrue()
        Assertions.assertThat(state.hidden).isTrue()
        Assertions.assertThat(state.importantUsage!!.current).isEqualTo(101L)
        Assertions.assertThat(state.importantUsage.limit).isNull()
        Assertions.assertThat(state.importantUsage.unlimited).isTrue()
        Mockito.verify<TradingJournalRepository>(repository).updateEpisodeState(11L, 99L, true, true)
    }

    @Test
    fun paidPolicyCannotPromoteAHiddenHistoricalNonImportantEpisodePastItsCutoff() {
        connection()
        val historical = EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal("100"), BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, false, true
        )
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(historical))

        Assertions.assertThatThrownBy(ThrowingCallable { service.updateEpisodeState(7L, 99L, true, null) })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(
                        HttpStatus.NOT_FOUND
                    )
                    Assertions.assertThat(exception.code).isEqualTo("TRADING_EPISODE_NOT_FOUND")
                })
        Mockito.verify<TradingJournalRepository>(repository, Mockito.never()).updateEpisodeState(
            ArgumentMatchers.anyLong(),
            ArgumentMatchers.anyLong(),
            org.mockito.kotlin.anyOrNull<Boolean>(),
            org.mockito.kotlin.anyOrNull<Boolean>()
        )
    }

    @Test
    fun historicalNonImportantEpisodeCanChangeHiddenStateWithoutBeingRevived() {
        connection()
        val historical = EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal("100"), BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, false, false
        )
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(historical))
        org.mockito.kotlin.whenever(repository.countImportantEpisodesForUser(7L)).thenReturn(12L)

        val state = service.updateEpisodeState(7L, 99L, null, true)

        Assertions.assertThat(state.important).isFalse()
        Assertions.assertThat(state.hidden).isTrue()
        Assertions.assertThat(state.importantUsage!!.current).isEqualTo(12L)
        Mockito.verify<TradingJournalRepository>(repository).updateEpisodeState(11L, 99L, null, true)
    }

    @Test
    fun episodeRemovedDuringStateUpdateReturnsNotFoundContract() {
        connection()
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L)).thenReturn(
            Optional.of<EpisodeRecord>(
                episode(Instant.parse("2025-12-01T00:00:00Z"), Instant.parse("2025-12-01T01:00:00Z"))
            )
        )
        Mockito.doThrow(EmptyResultDataAccessException(1))
            .`when`<TradingJournalRepository?>(repository).updateEpisodeState(11L, 99L, null, true)

        Assertions.assertThatThrownBy(ThrowingCallable { service.updateEpisodeState(7L, 99L, null, true) })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(
                        HttpStatus.NOT_FOUND
                    )
                    Assertions.assertThat(exception.code).isEqualTo("TRADING_EPISODE_NOT_FOUND")
                })
    }

    @Test
    fun historicalImportantEpisodeCanBeReleasedAfterDowngrade() {
        connection()
        val historical = EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", "CLOSED",
            Instant.parse("2022-12-01T00:00:00Z"), Instant.parse("2022-12-01T01:00:00Z"),
            BigDecimal.ONE, BigDecimal.ONE, BigDecimal("100"), BigDecimal("110"), 2,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE,
            "USDT", "{}", true, "NONE", "PROFIT", null, true, true
        )
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(historical))
        org.mockito.kotlin.whenever(repository.countImportantEpisodesForUser(7L)).thenReturn(101L)

        val state = service.updateEpisodeState(7L, 99L, false, null)

        Assertions.assertThat(state.important).isFalse()
        Assertions.assertThat(state.hidden).isTrue()
        Assertions.assertThat(state.importantUsage!!.current).isEqualTo(100L)
        Mockito.verify<TradingJournalRepository>(repository).updateEpisodeState(11L, 99L, false, null)
    }

    @Test
    fun legacyImportantCursorAllowsHistoricalDataButCapsEachRequestAtThreeCalendarYears() {
        connection()
        val from = Instant.parse("2010-01-01T00:00:00Z").toEpochMilli()
        val exactThreeYears = Instant.parse("2013-01-01T00:00:00Z").toEpochMilli()

        val result = service.episodes(
            7L, from, exactThreeYears, 30, null, null, null,
            null, null, null, true, "ALL"
        )

        Assertions.assertThat<Episode?>(result.items).isEmpty()
        Assertions.assertThatThrownBy(ThrowingCallable {
            service.episodes(
                7L, from, exactThreeYears + 1, 30, null, null, null,
                null, null, null, true, "ALL"
            )
        }).isInstanceOfSatisfying<TradingJournalApiException?>(
            TradingJournalApiException::class.java,
            Consumer { exception: TradingJournalApiException ->
                Assertions.assertThat(exception.code).isEqualTo("TRADING_JOURNAL_POLICY_RANGE_EXCEEDED")
            })
    }

    @Test
    fun partiallyCompletedJobUsesArchiveRetryTimeAndKeepsItsTerminalTimestamp() {
        connection()
        org.mockito.kotlin.whenever(repository.findStoredCounts(11L)).thenReturn(StoredCountsRecord(1200, 2300))
        val syncId = UUID.randomUUID()
        val completedAt = Instant.parse("2026-01-01T00:00:00Z")
        val retryAt = Instant.parse("2026-02-01T00:00:00Z")
        org.mockito.kotlin.whenever(repository.findJob(11L, syncId)).thenReturn(
            Optional.of<SyncJobRecord>(
                SyncJobRecord(
                    syncId, "INITIAL", "PARTIALLY_COMPLETED", completedAt.minusSeconds(1000), completedAt,
                    100, 200, 23, 16, null, mutableListOf<String>(), completedAt, completedAt, completedAt
                )
            )
        )
        org.mockito.kotlin.whenever(repository.findArchiveRetryAt(syncId))
            .thenReturn(Optional.of<Instant>(retryAt))

        val result = service.job(7L, syncId)

        Assertions.assertThat(result.status).isEqualTo("PARTIALLY_COMPLETED")
        Assertions.assertThat(result.completedAt).isEqualTo(completedAt)
        Assertions.assertThat(result.retryAt).isEqualTo(retryAt)
        Assertions.assertThat(result.storedFills).isEqualTo(1200)
        Assertions.assertThat(result.storedFinancialEvents).isEqualTo(2300)
        Assertions.assertThat(result.importedFills).isEqualTo(100)
        org.mockito.kotlin.whenever(repository.findStoredCounts(11L)).thenReturn(StoredCountsRecord(1100, 2200))
        Assertions.assertThat(service.job(7L, syncId).storedFills).isEqualTo(1100)
    }

    @Test
    fun connectionAndWalletPageExposeJournalPolicyAndSafeWalletFields() {
        connection()
        org.mockito.kotlin.whenever(repository.findStoredCounts(11L)).thenReturn(StoredCountsRecord(1200, 2300))
        val resumableSyncId = UUID.randomUUID()
        org.mockito.kotlin.whenever(repository.findWaitingFullJobId(11L))
            .thenReturn(Optional.of<UUID>(resumableSyncId))
        val lastSyncId = UUID.randomUUID()
        val retryAt = Instant.parse("2026-02-01T00:00:00Z")
        org.mockito.kotlin.whenever(repository.findLastForegroundJobId(11L))
            .thenReturn(Optional.of<UUID>(lastSyncId))
        org.mockito.kotlin.whenever(repository.findHistoryBackfill(11L)).thenReturn(
            Optional.of<HistoryBackfillRecord>(
                HistoryBackfillRecord(resumableSyncId, "WAITING_QUOTA", 10, retryAt)
            )
        )
        val occurredAt = Instant.parse("2025-12-01T00:00:00Z")
        org.mockito.kotlin.whenever(
            repository.countWalletTransactions(
                11L, Instant.parse("2023-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"), "DEPOSIT"
            )
        ).thenReturn(1L)
        org.mockito.kotlin.whenever(
            repository.findWalletTransactionPage(
                11L, Instant.parse("2023-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00.001Z"),
                "DEPOSIT", 10, 0
            )
        ).thenReturn(
            java.util.List.of<WalletTransactionRecord>(
                WalletTransactionRecord(
                    1L, "DEPOSIT", "record-1", "USDT", BigDecimal("100"), null,
                    "ETH", "1", "COMPLETED", "tx-1", occurredAt, occurredAt.plusSeconds(60)
                )
            )
        )

        val connection = service.connection(7L)
        Assertions.assertThat(connection.storedFills).isEqualTo(1200)
        Assertions.assertThat(connection.storedFinancialEvents).isEqualTo(2300)
        val page = service.walletTransactions(7L, null, null, 1, 10, "deposit")

        Assertions.assertThat(connection.journalTier).isEqualTo("PAID")
        Assertions.assertThat<UUID?>(connection.resumableSyncId).isEqualTo(resumableSyncId)
        Assertions.assertThat<UUID?>(connection.lastSyncId).isEqualTo(lastSyncId)
        Assertions.assertThat(connection.historyBackfill!!.remainingWindows).isEqualTo(10)
        Assertions.assertThat(connection.historyBackfill.retryAt).isEqualTo(retryAt)
        Assertions.assertThat(connection.limits!!.historyYears).isEqualTo(3)
        Assertions.assertThat(connection.limits.maxFills).isEqualTo(50000)
        Assertions.assertThat(connection.limits.maxLedgerEvents).isEqualTo(100000)
        Assertions.assertThat<WalletTransaction?>(page.items).singleElement()
            .satisfies(ThrowingConsumer { transaction: WalletTransaction ->
                Assertions.assertThat(transaction.recordId).isEqualTo("record-1")
                Assertions.assertThat(transaction.direction).isEqualTo("DEPOSIT")
                Assertions.assertThat(transaction.statusNormalized).isEqualTo("COMPLETED")
            })
    }

    @Test
    fun pageModeRejectsPartialDateOverTwentySixHoursCursorAndLegacyLimit() {
        val from = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val to = Instant.parse("2026-01-02T02:00:00.001Z").toEpochMilli()

        assertInvalid(
            ThrowingCallable { service.episodes(7L, from, null, null, null, 1, 10, null, null, null) },
            "from and to must be provided together."
        )
        assertInvalid(
            ThrowingCallable { service.episodes(7L, from, to, null, null, 1, 10, null, null, null) },
            "page date range must not exceed 26 hours."
        )
        assertInvalid(
            ThrowingCallable { service.episodes(7L, null, null, null, "cursor", 1, 10, null, null, null) },
            "page mode cannot be combined with limit or cursor."
        )
        assertInvalid(
            ThrowingCallable { service.episodes(7L, null, null, 10, null, 1, 10, null, null, null) },
            "page mode cannot be combined with limit or cursor."
        )

        Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun pageModeValidatesPageAndSize() {
        assertInvalid(
            ThrowingCallable { service.ledger(7L, null, null, null, null, 0, 10, null) },
            "page must be at least 1."
        )
        assertInvalid(
            ThrowingCallable { service.ledger(7L, null, null, null, null, 1, 0, null) },
            "size must be between 1 and 100."
        )
        assertInvalid(
            ThrowingCallable { service.ledger(7L, null, null, null, null, 1, 101, null) },
            "size must be between 1 and 100."
        )
        assertInvalid(
            ThrowingCallable { service.ledger(7L, null, null, null, null, null, 10, null) },
            "size requires page."
        )

        Mockito.verifyNoInteractions(repository)
    }

    @Test
    fun initialEntryActionIncludesFinalExitAtTimeframeBoundaryAcrossEveryTimeframe() {
        connection()
        val entryAt = Instant.parse("2026-01-01T00:02:00Z")
        val exitAt = Instant.parse("2026-01-01T00:05:00Z")
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(episode(entryAt, exitAt)))
        org.mockito.kotlin.whenever(repository.findEpisodeEvents(11L, 99L)).thenReturn(
            java.util.List.of<EventRecord>(
                event(0, "INITIAL_ENTRY", 700L, entryAt, "0.25", "100"),
                event(1, "SCALE_IN", 700L, entryAt.plusSeconds(1), "0.5", "104"),
                event(2, "PARTIAL_EXIT", 800L, exitAt.minusSeconds(1), "0.25", "108"),
                event(3, "FINAL_EXIT", 800L, exitAt, "0", "112")
            )
        )
        org.mockito.kotlin.whenever(
            repository.findCandles(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.anyInt()
            )
        )
            .thenReturn(
                java.util.List.of<CandleRecord>(
                    candle(
                        Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:04:59.999Z")
                    )
                )
            )
        org.mockito.kotlin.whenever(
            repository.findCandlesAfter(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.nullable<Instant?>(Instant::class.java),
                ArgumentMatchers.anyInt()
            )
        ).thenReturn(java.util.List.of<CandleRecord>(candle(exitAt, exitAt.plusSeconds(299))))

        val result = service.detail(7L, 99L)

        Assertions.assertThat(result.actions!!.first().type).isEqualTo("INITIAL_ENTRY")
        Assertions.assertThat(result.actions.first().fillCount).isEqualTo(2)
        Assertions.assertThat<String?, Chart?>(result.actions.first().charts)
            .containsOnlyKeys("5m", "1h", "4h", "1d", "1w")
        Assertions.assertThat<Chart?>(result.actions.first().charts!!.values)
            .allSatisfy(ThrowingConsumer { chart: Chart ->
                Assertions.assertThat(chart.marker!!.executedAtEpochMs).isEqualTo(entryAt.plusSeconds(1).toEpochMilli())
                Assertions.assertThat(chart.marker.price).isEqualByComparingTo("102")
                Assertions.assertThat(chart.continuationStartIndex).isOne()
                Assertions.assertThat<Candle?>(chart.candles).hasSize(2)
                Assertions.assertThat<ChartContinuationStatus?>(chart.continuationStatus)
                    .isEqualTo(ChartContinuationStatus.FINAL_EXIT_INCLUDED)
                Assertions.assertThat<FillMarker?>(chart.finalExitMarker).isNotNull()
                Assertions.assertThat(chart.finalExitMarker!!.executedAtEpochMs).isEqualTo(exitAt.toEpochMilli())
                Assertions.assertThat(chart.finalExitMarker.price).isEqualByComparingTo("110")
            })
        Assertions.assertThat<Chart?>(result.events!!.first().charts!!.values)
            .allSatisfy(ThrowingConsumer { chart: Chart ->
                Assertions.assertThat<Candle?>(chart.candles).hasSize(1)
                Assertions.assertThat(chart.continuationStartIndex).isOne()
                Assertions.assertThat<FillMarker?>(chart.finalExitMarker).isNull()
                Assertions.assertThat<ChartContinuationStatus?>(chart.continuationStatus)
                    .isEqualTo(ChartContinuationStatus.NONE)
            })
        Assertions.assertThat<Chart?>(result.actions.last().charts!!.values)
            .allSatisfy(ThrowingConsumer { chart: Chart ->
                Assertions.assertThat<ChartContinuationStatus?>(chart.continuationStatus)
                    .isEqualTo(ChartContinuationStatus.NONE)
            }
            )
    }

    @Test
    fun detailCanOmitRawChartsWithoutLosingFillsOrPresentationCharts() {
        connection()
        val entryAt = Instant.parse("2026-01-01T00:02:00Z")
        val exitAt = entryAt.plusSeconds(300)
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(episode(entryAt, exitAt)))
        org.mockito.kotlin.whenever(repository.findEpisodeEvents(11L, 99L)).thenReturn(
            java.util.List.of<EventRecord>(
                event(0, "INITIAL_ENTRY", 700L, entryAt, "1", "100"),
                event(1, "FINAL_EXIT", 800L, exitAt, "0", "110")
            )
        )
        org.mockito.kotlin.whenever(
            repository.findCandles(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.anyInt()
            )
        )
            .thenReturn(java.util.List.of<CandleRecord>(candle(entryAt.minusSeconds(300), entryAt.minusMillis(1))))

        val detail = service.detail(7L, 99L, false)

        Assertions.assertThat<TradingJournalResponses.Event?>(detail.events).hasSize(2)
            .allSatisfy(ThrowingConsumer { event: TradingJournalResponses.Event? ->
                Assertions.assertThat<Fill?>(event!!.fill).isNotNull()
                Assertions.assertThat<String?, Chart?>(event.charts).isEmpty()
            })
        Assertions.assertThat<PresentationAction?>(detail.actions).hasSize(2)
        Assertions.assertThat<String?, Chart?>(detail.actions!!.first().charts)
            .containsOnlyKeys("5m", "1h", "4h", "1d", "1w")
        Assertions.assertThat<String?, Chart?>(detail.actions.last().charts)
            .containsOnlyKeys("5m", "1h", "4h", "1d", "1w")
        Mockito.verify<TradingJournalRepository>(repository, Mockito.times(10))
            .findCandles(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.anyInt()
            )
        Mockito.verify<TradingJournalRepository>(repository, Mockito.times(5))
            .findCandlesAfter(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.nullable<Instant?>(Instant::class.java),
                ArgumentMatchers.anyInt()
            )
    }

    @Test
    fun closedInitialEntryActionStopsAfterOneHundredTwentyCandlesWhenExitIsBeyondCap() {
        connection()
        val entryAt = Instant.parse("2026-01-01T00:02:00Z")
        val exitAt = entryAt.plusSeconds(121L * 300L)
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(episode(entryAt, exitAt)))
        org.mockito.kotlin.whenever(repository.findEpisodeEvents(11L, 99L)).thenReturn(
            java.util.List.of<EventRecord>(
                event(0, "INITIAL_ENTRY", 700L, entryAt, "1", "100"),
                event(1, "FINAL_EXIT", 800L, exitAt, "0", "110")
            )
        )
        org.mockito.kotlin.whenever(
            repository.findCandles(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.anyInt()
            )
        )
            .thenReturn(java.util.List.of<CandleRecord>(candle(entryAt.minusSeconds(120), entryAt.plusSeconds(179))))
        val continuation: MutableList<CandleRecord> = ArrayList<CandleRecord>()
        for (index in 1..120) {
            val openTime = entryAt.plusSeconds(index * 300L)
            continuation.add(candle(openTime, openTime.plusSeconds(299)))
        }
        org.mockito.kotlin.whenever(
            repository.findCandlesAfter(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.nullable<Instant?>(Instant::class.java),
                ArgumentMatchers.anyInt()
            )
        ).thenReturn(continuation)

        val chart: Chart = requireNotNull(service.detail(7L, 99L).actions!!.first().charts!!.get("5m"))

        Assertions.assertThat(chart.continuationStartIndex).isOne()
        Assertions.assertThat<Candle?>(chart.candles).hasSize(121)
        Assertions.assertThat<ChartContinuationStatus?>(chart.continuationStatus)
            .isEqualTo(ChartContinuationStatus.CAPPED_120)
        Assertions.assertThat<FillMarker?>(chart.finalExitMarker).isNull()
    }

    @Test
    fun openInitialEntryActionIncludesAvailableContinuationWithoutExitMarker() {
        connection()
        val entryAt = Instant.parse("2026-01-01T00:02:00Z")
        org.mockito.kotlin.whenever(repository.findEpisode(11L, 99L))
            .thenReturn(Optional.of<EpisodeRecord>(episode(entryAt, null)))
        org.mockito.kotlin.whenever(repository.findEpisodeEvents(11L, 99L)).thenReturn(
            java.util.List.of<EventRecord>(
                event(0, "INITIAL_ENTRY", 700L, entryAt, "1", "100")
            )
        )
        org.mockito.kotlin.whenever(
            repository.findCandles(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.anyInt()
            )
        )
            .thenReturn(java.util.List.of<CandleRecord>(candle(entryAt.minusSeconds(120), entryAt.plusSeconds(179))))
        org.mockito.kotlin.whenever(
            repository.findCandlesAfter(
                ArgumentMatchers.anyLong(),
                ArgumentMatchers.anyString(),
                org.mockito.kotlin.any<Instant>(),
                ArgumentMatchers.nullable<Instant?>(Instant::class.java),
                ArgumentMatchers.anyInt()
            )
        ).thenReturn(
            java.util.List.of<CandleRecord>(
                candle(entryAt.plusSeconds(300), entryAt.plusSeconds(599)),
                candle(entryAt.plusSeconds(600), entryAt.plusSeconds(899))
            )
        )

        val chart: Chart = requireNotNull(service.detail(7L, 99L).actions!!.first().charts!!.get("5m"))

        Assertions.assertThat(chart.continuationStartIndex).isOne()
        Assertions.assertThat<Candle?>(chart.candles).hasSize(3)
        Assertions.assertThat<ChartContinuationStatus?>(chart.continuationStatus)
            .isEqualTo(ChartContinuationStatus.OPEN_POSITION_120)
        Assertions.assertThat<FillMarker?>(chart.finalExitMarker).isNull()
    }

    private fun connection() {
        org.mockito.kotlin.whenever(repository.findConnection(7L)).thenReturn(
            Optional.of<ConnectionRecord>(
                ConnectionRecord(
                    11L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
                    "fingerprint", "ACTIVE", null, Instant.parse("2026-01-01T00:00:00Z")
                )
            )
        )
    }

    private fun episode(openedAt: Instant?, closedAt: Instant?): EpisodeRecord {
        return EpisodeRecord(
            99L, 1L, "BTCUSDT", "BOTH", "LONG", if (closedAt == null) "OPEN" else "CLOSED",
            openedAt, closedAt, BigDecimal.ONE, if (closedAt == null) BigDecimal.ZERO else BigDecimal.ONE,
            BigDecimal("100"), if (closedAt == null) null else BigDecimal("110"),
            if (closedAt == null) 1 else 2, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            "USDT", "{}", true, "ALLOCATED", if (closedAt == null) null else "BREAKEVEN", null,
            false, false, BigDecimal("95"), if (closedAt == null) null else BigDecimal("115")
        )
    }

    private fun event(
        sequence: Int,
        type: String?,
        orderId: Long,
        executedAt: Instant,
        positionQuantityAfter: String,
        price: String
    ): EventRecord {
        return EventRecord(
            sequence, type, BigDecimal.ONE, BigDecimal(positionQuantityAfter), BigDecimal.ZERO,
            BigDecimal.ZERO, sequence + 1L, sequence + 100L, orderId, executedAt.toEpochMilli(), executedAt,
            if ("FINAL_EXIT" == type) "SELL" else "BUY", "BOTH", BigDecimal(price), BigDecimal.ONE,
            BigDecimal(price), BigDecimal.ZERO, "USDT", BigDecimal.ZERO, false
        )
    }

    private fun candle(openTime: Instant?, closeTime: Instant?): CandleRecord {
        return CandleRecord(
            openTime, closeTime, BigDecimal("100"), BigDecimal("110"),
            BigDecimal("90"), BigDecimal("105"), BigDecimal.ONE
        )
    }

    private fun assertInvalid(callable: ThrowingCallable?, message: String?) {
        Assertions.assertThatThrownBy(callable)
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("TRADING_INVALID_REQUEST")
                    Assertions.assertThat(exception.message).isEqualTo(message)
                })
    }
}
