package wcwdfu.weasel.tradingjournal.domain

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft
import java.math.BigDecimal
import java.time.Instant

class PositionEpisodeReconstructorTest {
    private val reconstructor = PositionEpisodeReconstructor()

    @Test
    fun reconstructsScaleInPartialExitAndFinalExit() {
        val episodes = reconstructor.reconstruct(
            java.util.List.of<TradingFill>(
                fill(1, 1, "BUY", "BOTH", "2", "0", "0.2"),
                fill(2, 2, "BUY", "BOTH", "1", "0", "0.1"),
                fill(3, 3, "SELL", "BOTH", "1", "5", "0.1"),
                fill(4, 4, "SELL", "BOTH", "2", "10", "0.2")
            )
        )

        Assertions.assertThat<EpisodeDraft?>(episodes).hasSize(1)
        val episode: EpisodeDraft = episodes.first()
        Assertions.assertThat(episode.entryQuantity).isEqualByComparingTo("3")
        Assertions.assertThat(episode.exitQuantity).isEqualByComparingTo("3")
        Assertions.assertThat(episode.realizedPnl).isEqualByComparingTo("15")
        Assertions.assertThat<EventDraft?>(episode.events).extracting<String?, RuntimeException?>(EventDraft::type)
            .containsExactly("INITIAL_ENTRY", "SCALE_IN", "PARTIAL_EXIT", "FINAL_EXIT")
    }

    @Test
    fun splitsOneWayFlipAndKeepsRealizedPnlOnClosingEpisode() {
        val episodes = reconstructor.reconstruct(
            java.util.List.of<TradingFill>(
                fill(1, 1, "BUY", "BOTH", "2", "0", "0.2"),
                fill(2, 2, "SELL", "BOTH", "5", "20", "0.5")
            )
        )

        Assertions.assertThat<EpisodeDraft?>(episodes).hasSize(2)
        Assertions.assertThat(episodes.get(0).direction).isEqualTo("LONG")
        Assertions.assertThat(episodes.get(0).realizedPnl).isEqualByComparingTo("20")
        Assertions.assertThat(episodes.get(0).commission).isEqualByComparingTo("0.4")
        Assertions.assertThat(episodes.get(1).direction).isEqualTo("SHORT")
        Assertions.assertThat(episodes.get(1).realizedPnl).isZero()
        Assertions.assertThat(episodes.get(1).commission).isEqualByComparingTo("0.3")
    }

    @Test
    fun keepsHedgeLanesIndependent() {
        val episodes = reconstructor.reconstruct(
            java.util.List.of<TradingFill>(
                fill(1, 1, "BUY", "LONG", "1", "0", "0.1"),
                fill(2, 2, "SELL", "SHORT", "2", "0", "0.2"),
                fill(3, 3, "SELL", "LONG", "1", "4", "0.1"),
                fill(4, 4, "BUY", "SHORT", "2", "6", "0.2")
            )
        )

        Assertions.assertThat<EpisodeDraft?>(episodes).hasSize(2)
        Assertions.assertThat<EpisodeDraft?>(episodes).extracting<String?, RuntimeException?>(EpisodeDraft::positionKey)
            .containsExactlyInAnyOrder("LONG", "SHORT")
    }

    @Test
    fun rejectsHedgeOverClose() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            reconstructor.reconstruct(
                java.util.List.of<TradingFill>(
                    fill(1, 1, "BUY", "LONG", "1", "0", "0.1"),
                    fill(2, 2, "SELL", "LONG", "2", "3", "0.2")
                )
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("cannot cross through zero")
    }

    private fun fill(
        id: Long,
        second: Long,
        side: String?,
        positionSide: String?,
        quantity: String,
        realizedPnl: String,
        commission: String
    ): TradingFill {
        return TradingFill(
            id, 10, "BTCUSDT", id, id + 100, 1000L + second,
            Instant.ofEpochMilli(1000L + second), side, positionSide,
            BigDecimal("100"), BigDecimal(quantity), BigDecimal(quantity).multiply(BigDecimal("100")),
            BigDecimal(commission), "USDT", BigDecimal(realizedPnl), false
        )
    }
}
