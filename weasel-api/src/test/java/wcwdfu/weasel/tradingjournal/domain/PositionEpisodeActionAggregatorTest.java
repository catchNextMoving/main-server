package wcwdfu.weasel.tradingjournal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator.ActionEvent;

class PositionEpisodeActionAggregatorTest {

    private final PositionEpisodeActionAggregator aggregator = new PositionEpisodeActionAggregator();

    @Test
    void tenExitFillsForSameOrderBecomeOneFinalExitAction() {
        List<ActionEvent> events = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            events.add(event(
                index, "PARTIAL_EXIT", 881L, 1_000L + index, "100", "0.1", "1", "0.01",
                index == 9 ? "0" : BigDecimal.valueOf(9 - index, 1).toPlainString()
            ));
        }

        var actions = aggregator.aggregate(events);

        assertThat(actions).singleElement().satisfies(action -> {
            assertThat(action.type()).isEqualTo("FINAL_EXIT");
            assertThat(action.orderId()).isEqualTo(881L);
            assertThat(action.fillCount()).isEqualTo(10);
            assertThat(action.aggregated()).isTrue();
            assertThat(action.positionQuantityAfter()).isEqualByComparingTo("0");
        });
    }

    @Test
    void splitInitialEntryOrderBecomesOneInitialEntryAction() {
        var actions = aggregator.aggregate(List.of(
            event(0, "INITIAL_ENTRY", 700L, 1_000L, "100", "0.2", "0", "0.01", "0.2"),
            event(1, "SCALE_IN", 700L, 1_100L, "110", "0.3", "0", "0.02", "0.5"),
            event(2, "SCALE_IN", 701L, 2_000L, "120", "0.1", "0", "0.01", "0.6")
        ));

        assertThat(actions).hasSize(2);
        assertThat(actions.getFirst()).satisfies(action -> {
            assertThat(action.sequence()).isZero();
            assertThat(action.type()).isEqualTo("INITIAL_ENTRY");
            assertThat(action.orderId()).isEqualTo(700L);
            assertThat(action.fillCount()).isEqualTo(2);
            assertThat(action.totalAllocatedQuantity()).isEqualByComparingTo("0.5");
            assertThat(action.weightedAveragePrice()).isEqualByComparingTo("106");
            assertThat(action.representativeEventSequence()).isOne();
        });
        assertThat(actions.get(1).type()).isEqualTo("SCALE_IN");
        assertThat(actions.get(1).orderId()).isEqualTo(701L);
    }

    @Test
    void consecutiveScaleInFillsGroupOnlyWithinTheSameLaterOrder() {
        var actions = aggregator.aggregate(List.of(
            event(0, "INITIAL_ENTRY", 700L, 1_000L, "100", "0.2", "0", "0.01", "0.2"),
            event(1, "SCALE_IN", 701L, 2_000L, "110", "0.1", "0", "0.01", "0.3"),
            event(2, "SCALE_IN", 701L, 2_100L, "112", "0.1", "0", "0.01", "0.4"),
            event(3, "SCALE_IN", 702L, 2_200L, "114", "0.1", "0", "0.01", "0.5")
        ));

        assertThat(actions).extracting(PositionEpisodeActionAggregator.ActionDraft::type)
            .containsExactly("INITIAL_ENTRY", "SCALE_IN", "SCALE_IN");
        assertThat(actions.get(1).fillCount()).isEqualTo(2);
        assertThat(actions.get(1).orderId()).isEqualTo(701L);
        assertThat(actions.get(2).fillCount()).isOne();
        assertThat(actions.get(2).orderId()).isEqualTo(702L);
    }

    @Test
    void partialOrderFollowedByFinalOrderRemainTwoActions() {
        var actions = aggregator.aggregate(List.of(
            event(0, "PARTIAL_EXIT", 100L, 1_000L, "100", "0.5", "5", "0.1", "0.5"),
            event(1, "FINAL_EXIT", 200L, 2_000L, "110", "0.5", "6", "0.1", "0")
        ));

        assertThat(actions).extracting(PositionEpisodeActionAggregator.ActionDraft::type)
            .containsExactly("PARTIAL_EXIT", "FINAL_EXIT");
        assertThat(actions).extracting(PositionEpisodeActionAggregator.ActionDraft::orderId)
            .containsExactly(100L, 200L);
    }

    @Test
    void differentOrdersAtSameMillisecondAreNeverMerged() {
        var actions = aggregator.aggregate(List.of(
            event(0, "PARTIAL_EXIT", 100L, 1_000L, "100", "0.25", "1", "0.1", "0.75"),
            event(1, "PARTIAL_EXIT", 200L, 1_000L, "100", "0.25", "1", "0.1", "0.5")
        ));

        assertThat(actions).hasSize(2);
        assertThat(actions).extracting(PositionEpisodeActionAggregator.ActionDraft::orderId)
            .containsExactly(100L, 200L);
    }

    @Test
    void flipAndHedgeLanesStayInsideTheirOwnEpisode() {
        var closingEpisode = aggregator.aggregate(List.of(
            event(0, "FINAL_EXIT", 300L, 1_000L, "100", "1", "4", "0.1", "0")
        ));
        var flippedEpisode = aggregator.aggregate(List.of(
            event(0, "INITIAL_ENTRY", 300L, 1_000L, "100", "0.5", "0", "0.05", "0.5")
        ));
        var hedgeLongEpisode = aggregator.aggregate(List.of(
            event(0, "PARTIAL_EXIT", 400L, 2_000L, "101", "0.2", "1", "0.02", "0.8")
        ));
        var hedgeShortEpisode = aggregator.aggregate(List.of(
            event(0, "PARTIAL_EXIT", 400L, 2_000L, "101", "0.3", "2", "0.03", "0.7")
        ));

        assertThat(closingEpisode).singleElement()
            .extracting(PositionEpisodeActionAggregator.ActionDraft::type).isEqualTo("FINAL_EXIT");
        assertThat(flippedEpisode).singleElement()
            .extracting(PositionEpisodeActionAggregator.ActionDraft::type).isEqualTo("INITIAL_ENTRY");
        assertThat(hedgeLongEpisode).singleElement()
            .satisfies(action -> assertThat(action.totalAllocatedQuantity()).isEqualByComparingTo("0.2"));
        assertThat(hedgeShortEpisode).singleElement()
            .satisfies(action -> assertThat(action.totalAllocatedQuantity()).isEqualByComparingTo("0.3"));
    }

    @Test
    void aggregationUsesAllocatedQuantityWeightedPriceAndSumsFinancials() {
        var action = aggregator.aggregate(List.of(
            event(0, "PARTIAL_EXIT", 500L, 1_000L, "100", "0.1", "1", "0.01", "0.9"),
            event(1, "PARTIAL_EXIT", 500L, 1_100L, "110", "0.2", "2", "0.02", "0.7")
        )).getFirst();

        assertThat(action.totalAllocatedQuantity()).isEqualByComparingTo("0.3");
        assertThat(action.weightedAveragePrice()).isEqualByComparingTo("106.666666666666666667");
        assertThat(action.summedAllocatedRealizedPnl()).isEqualByComparingTo("3");
        assertThat(action.summedAllocatedCommission()).isEqualByComparingTo("0.03");
        assertThat(action.firstExecutedAtEpochMs()).isEqualTo(1_000L);
        assertThat(action.lastExecutedAtEpochMs()).isEqualTo(1_100L);
        assertThat(action.positionQuantityAfter()).isEqualByComparingTo("0.7");
    }

    private ActionEvent event(
        int sequence,
        String type,
        long orderId,
        long executedAtEpochMs,
        String price,
        String allocatedQuantity,
        String allocatedRealizedPnl,
        String allocatedCommission,
        String positionQuantityAfter
    ) {
        return new ActionEvent(
            sequence, type, orderId, executedAtEpochMs, new BigDecimal(price),
            new BigDecimal(allocatedQuantity), new BigDecimal(allocatedRealizedPnl),
            new BigDecimal(allocatedCommission), new BigDecimal(positionQuantityAfter)
        );
    }
}
