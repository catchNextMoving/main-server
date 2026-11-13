package wcwdfu.weasel.tradingjournal.domain

import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator.ActionEvent

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator.ActionDraft
import java.math.BigDecimal

class PositionEpisodeActionAggregatorTest {
    private val aggregator = PositionEpisodeActionAggregator()

    @Test
    fun tenExitFillsForSameOrderBecomeOneFinalExitAction() {
        val events: MutableList<PositionEpisodeActionAggregator.ActionEvent> =
            ArrayList<PositionEpisodeActionAggregator.ActionEvent>()
        for (index in 0..9) {
            events.add(
                event(
                    index, "PARTIAL_EXIT", 881L, 1000L + index, "100", "0.1", "1", "0.01",
                    if (index == 9) "0" else BigDecimal.valueOf((9 - index).toLong(), 1).toPlainString()
                )
            )
        }

        val actions = aggregator.aggregate(events)

        Assertions.assertThat<ActionDraft?>(actions).singleElement().satisfies(ThrowingConsumer { action: ActionDraft ->
            Assertions.assertThat(action.type).isEqualTo("FINAL_EXIT")
            Assertions.assertThat(action.orderId).isEqualTo(881L)
            Assertions.assertThat(action.fillCount).isEqualTo(10)
            Assertions.assertThat(action.aggregated).isTrue()
            Assertions.assertThat(action.positionQuantityAfter).isEqualByComparingTo("0")
        })
    }

    @Test
    fun splitInitialEntryOrderBecomesOneInitialEntryAction() {
        val actions = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "INITIAL_ENTRY", 700L, 1000L, "100", "0.2", "0", "0.01", "0.2"),
                event(1, "SCALE_IN", 700L, 1100L, "110", "0.3", "0", "0.02", "0.5"),
                event(2, "SCALE_IN", 701L, 2000L, "120", "0.1", "0", "0.01", "0.6")
            )
        )

        Assertions.assertThat<ActionDraft?>(actions).hasSize(2)
        Assertions.assertThat<ActionDraft?>(actions.first()).satisfies(ThrowingConsumer { action: ActionDraft ->
            Assertions.assertThat(action.sequence).isZero()
            Assertions.assertThat(action.type).isEqualTo("INITIAL_ENTRY")
            Assertions.assertThat(action.orderId).isEqualTo(700L)
            Assertions.assertThat(action.fillCount).isEqualTo(2)
            Assertions.assertThat(action.totalAllocatedQuantity).isEqualByComparingTo("0.5")
            Assertions.assertThat(action.weightedAveragePrice).isEqualByComparingTo("106")
            Assertions.assertThat(action.representativeEventSequence).isOne()
        })
        Assertions.assertThat(actions.get(1).type).isEqualTo("SCALE_IN")
        Assertions.assertThat(actions.get(1).orderId).isEqualTo(701L)
    }

    @Test
    fun consecutiveScaleInFillsGroupOnlyWithinTheSameLaterOrder() {
        val actions = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "INITIAL_ENTRY", 700L, 1000L, "100", "0.2", "0", "0.01", "0.2"),
                event(1, "SCALE_IN", 701L, 2000L, "110", "0.1", "0", "0.01", "0.3"),
                event(2, "SCALE_IN", 701L, 2100L, "112", "0.1", "0", "0.01", "0.4"),
                event(3, "SCALE_IN", 702L, 2200L, "114", "0.1", "0", "0.01", "0.5")
            )
        )

        Assertions.assertThat<ActionDraft?>(actions).extracting<String?, RuntimeException?>(ActionDraft::type)
            .containsExactly("INITIAL_ENTRY", "SCALE_IN", "SCALE_IN")
        Assertions.assertThat(actions.get(1).fillCount).isEqualTo(2)
        Assertions.assertThat(actions.get(1).orderId).isEqualTo(701L)
        Assertions.assertThat(actions.get(2).fillCount).isOne()
        Assertions.assertThat(actions.get(2).orderId).isEqualTo(702L)
    }

    @Test
    fun partialOrderFollowedByFinalOrderRemainTwoActions() {
        val actions = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "PARTIAL_EXIT", 100L, 1000L, "100", "0.5", "5", "0.1", "0.5"),
                event(1, "FINAL_EXIT", 200L, 2000L, "110", "0.5", "6", "0.1", "0")
            )
        )

        Assertions.assertThat<ActionDraft?>(actions).extracting<String?, RuntimeException?>(ActionDraft::type)
            .containsExactly("PARTIAL_EXIT", "FINAL_EXIT")
        Assertions.assertThat<ActionDraft?>(actions).extracting<Long?, RuntimeException?>(ActionDraft::orderId)
            .containsExactly(100L, 200L)
    }

    @Test
    fun differentOrdersAtSameMillisecondAreNeverMerged() {
        val actions = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "PARTIAL_EXIT", 100L, 1000L, "100", "0.25", "1", "0.1", "0.75"),
                event(1, "PARTIAL_EXIT", 200L, 1000L, "100", "0.25", "1", "0.1", "0.5")
            )
        )

        Assertions.assertThat<ActionDraft?>(actions).hasSize(2)
        Assertions.assertThat<ActionDraft?>(actions).extracting<Long?, RuntimeException?>(ActionDraft::orderId)
            .containsExactly(100L, 200L)
    }

    @Test
    fun flipAndHedgeLanesStayInsideTheirOwnEpisode() {
        val closingEpisode = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "FINAL_EXIT", 300L, 1000L, "100", "1", "4", "0.1", "0")
            )
        )
        val flippedEpisode = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "INITIAL_ENTRY", 300L, 1000L, "100", "0.5", "0", "0.05", "0.5")
            )
        )
        val hedgeLongEpisode = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "PARTIAL_EXIT", 400L, 2000L, "101", "0.2", "1", "0.02", "0.8")
            )
        )
        val hedgeShortEpisode = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "PARTIAL_EXIT", 400L, 2000L, "101", "0.3", "2", "0.03", "0.7")
            )
        )

        Assertions.assertThat<ActionDraft?>(closingEpisode).singleElement()
            .extracting<String?>(ActionDraft::type).isEqualTo("FINAL_EXIT")
        Assertions.assertThat<ActionDraft?>(flippedEpisode).singleElement()
            .extracting<String?>(ActionDraft::type).isEqualTo("INITIAL_ENTRY")
        Assertions.assertThat<ActionDraft?>(hedgeLongEpisode).singleElement()
            .satisfies(ThrowingConsumer { action: ActionDraft ->
                Assertions.assertThat(action.totalAllocatedQuantity).isEqualByComparingTo("0.2")
            })
        Assertions.assertThat<ActionDraft?>(hedgeShortEpisode).singleElement()
            .satisfies(ThrowingConsumer { action: ActionDraft ->
                Assertions.assertThat(action.totalAllocatedQuantity).isEqualByComparingTo("0.3")
            })
    }

    @Test
    fun aggregationUsesAllocatedQuantityWeightedPriceAndSumsFinancials() {
        val action: ActionDraft = aggregator.aggregate(
            java.util.List.of<PositionEpisodeActionAggregator.ActionEvent>(
                event(0, "PARTIAL_EXIT", 500L, 1000L, "100", "0.1", "1", "0.01", "0.9"),
                event(1, "PARTIAL_EXIT", 500L, 1100L, "110", "0.2", "2", "0.02", "0.7")
            )
        ).first()

        Assertions.assertThat(action.totalAllocatedQuantity).isEqualByComparingTo("0.3")
        Assertions.assertThat(action.weightedAveragePrice).isEqualByComparingTo("106.666666666666666667")
        Assertions.assertThat(action.summedAllocatedRealizedPnl).isEqualByComparingTo("3")
        Assertions.assertThat(action.summedAllocatedCommission).isEqualByComparingTo("0.03")
        Assertions.assertThat(action.firstExecutedAtEpochMs).isEqualTo(1000L)
        Assertions.assertThat(action.lastExecutedAtEpochMs).isEqualTo(1100L)
        Assertions.assertThat(action.positionQuantityAfter).isEqualByComparingTo("0.7")
    }

    private fun event(
        sequence: Int,
        type: String?,
        orderId: Long,
        executedAtEpochMs: Long,
        price: String,
        allocatedQuantity: String,
        allocatedRealizedPnl: String,
        allocatedCommission: String,
        positionQuantityAfter: String
    ): PositionEpisodeActionAggregator.ActionEvent {
        return PositionEpisodeActionAggregator.ActionEvent(
            sequence, type, orderId, executedAtEpochMs, BigDecimal(price),
            BigDecimal(allocatedQuantity), BigDecimal(allocatedRealizedPnl),
            BigDecimal(allocatedCommission), BigDecimal(positionQuantityAfter)
        )
    }
}
