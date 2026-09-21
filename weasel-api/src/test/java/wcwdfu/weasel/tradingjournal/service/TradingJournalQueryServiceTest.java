package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ConnectionRecord;

class TradingJournalQueryServiceTest {

    private final TradingJournalRepository repository = mock(TradingJournalRepository.class);
    private final TradingJournalQueryService service = new TradingJournalQueryService(
        repository, new ObjectMapper(), new PositionEpisodeActionAggregator()
    );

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
    void summaryRejectsRangeLongerThanThreeCalendarYearsBeforeReadingConnection() {
        long from = Instant.parse("2023-01-01T00:00:00Z").toEpochMilli();
        long to = Instant.parse("2026-01-01T00:00:00.001Z").toEpochMilli();

        assertInvalid(() -> service.summary(7L, from, to), "range must not exceed 3 years.");

        verifyNoInteractions(repository);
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
        verify(repository).countEpisodes(11L, null, null, null, null, null);
    }

    @Test
    void episodePageAcceptsOneLocalCalendarDayRange() {
        connection();
        Instant from = Instant.parse("2026-11-01T04:00:00Z");
        Instant to = Instant.parse("2026-11-02T05:00:00Z");

        service.episodes(
            7L, from.toEpochMilli(), to.toEpochMilli(), null, null, 1, 10, "btcusdt", "both", "profit"
        );

        verify(repository).countEpisodes(11L, from, to, "BTCUSDT", "BOTH", "PROFIT");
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

    private void connection() {
        when(repository.findConnection(7L)).thenReturn(Optional.of(new ConnectionRecord(
            11L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4},
            "fingerprint", "ACTIVE", null, Instant.parse("2026-01-01T00:00:00Z")
        )));
    }

    private void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String message) {
        assertThatThrownBy(callable)
            .isInstanceOfSatisfying(TradingJournalApiException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("TRADING_INVALID_REQUEST");
                assertThat(exception.getMessage()).isEqualTo(message);
            });
    }
}
