package wcwdfu.weasel.tradingjournal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class PositionEpisodeReconstructorTest {

    private final PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();

    @Test
    void reconstructsScaleInPartialExitAndFinalExit() {
        List<PositionEpisodeReconstructor.EpisodeDraft> episodes = reconstructor.reconstruct(List.of(
            fill(1, 1, "BUY", "BOTH", "2", "0", "0.2"),
            fill(2, 2, "BUY", "BOTH", "1", "0", "0.1"),
            fill(3, 3, "SELL", "BOTH", "1", "5", "0.1"),
            fill(4, 4, "SELL", "BOTH", "2", "10", "0.2")
        ));

        assertThat(episodes).hasSize(1);
        var episode = episodes.getFirst();
        assertThat(episode.entryQuantity()).isEqualByComparingTo("3");
        assertThat(episode.exitQuantity()).isEqualByComparingTo("3");
        assertThat(episode.realizedPnl()).isEqualByComparingTo("15");
        assertThat(episode.events()).extracting(PositionEpisodeReconstructor.EventDraft::type)
            .containsExactly("INITIAL_ENTRY", "SCALE_IN", "PARTIAL_EXIT", "FINAL_EXIT");
    }

    @Test
    void splitsOneWayFlipAndKeepsRealizedPnlOnClosingEpisode() {
        List<PositionEpisodeReconstructor.EpisodeDraft> episodes = reconstructor.reconstruct(List.of(
            fill(1, 1, "BUY", "BOTH", "2", "0", "0.2"),
            fill(2, 2, "SELL", "BOTH", "5", "20", "0.5")
        ));

        assertThat(episodes).hasSize(2);
        assertThat(episodes.get(0).direction()).isEqualTo("LONG");
        assertThat(episodes.get(0).realizedPnl()).isEqualByComparingTo("20");
        assertThat(episodes.get(0).commission()).isEqualByComparingTo("0.4");
        assertThat(episodes.get(1).direction()).isEqualTo("SHORT");
        assertThat(episodes.get(1).realizedPnl()).isZero();
        assertThat(episodes.get(1).commission()).isEqualByComparingTo("0.3");
    }

    @Test
    void keepsHedgeLanesIndependent() {
        List<PositionEpisodeReconstructor.EpisodeDraft> episodes = reconstructor.reconstruct(List.of(
            fill(1, 1, "BUY", "LONG", "1", "0", "0.1"),
            fill(2, 2, "SELL", "SHORT", "2", "0", "0.2"),
            fill(3, 3, "SELL", "LONG", "1", "4", "0.1"),
            fill(4, 4, "BUY", "SHORT", "2", "6", "0.2")
        ));

        assertThat(episodes).hasSize(2);
        assertThat(episodes).extracting(PositionEpisodeReconstructor.EpisodeDraft::positionKey)
            .containsExactlyInAnyOrder("LONG", "SHORT");
    }

    @Test
    void rejectsHedgeOverClose() {
        assertThatThrownBy(() -> reconstructor.reconstruct(List.of(
            fill(1, 1, "BUY", "LONG", "1", "0", "0.1"),
            fill(2, 2, "SELL", "LONG", "2", "3", "0.2")
        ))).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("cannot cross through zero");
    }

    private TradingFill fill(
        long id,
        long second,
        String side,
        String positionSide,
        String quantity,
        String realizedPnl,
        String commission
    ) {
        return new TradingFill(
            id, 10, "BTCUSDT", id, id + 100, 1_000L + second,
            Instant.ofEpochMilli(1_000L + second), side, positionSide,
            new BigDecimal("100"), new BigDecimal(quantity), new BigDecimal(quantity).multiply(new BigDecimal("100")),
            new BigDecimal(commission), "USDT", new BigDecimal(realizedPnl), false
        );
    }
}
