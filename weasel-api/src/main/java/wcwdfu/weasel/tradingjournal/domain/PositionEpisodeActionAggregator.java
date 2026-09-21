package wcwdfu.weasel.tradingjournal.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class PositionEpisodeActionAggregator {

    private static final int PRICE_SCALE = 18;

    public List<ActionDraft> aggregate(List<ActionEvent> events) {
        List<ActionEvent> ordered = events.stream()
            .sorted(Comparator.comparingInt(ActionEvent::sequence))
            .toList();
        List<ActionDraft> actions = new ArrayList<>();
        int eventIndex = 0;
        while (eventIndex < ordered.size()) {
            ActionEvent first = ordered.get(eventIndex);
            List<ActionEvent> group = new ArrayList<>();
            group.add(first);
            eventIndex++;
            if (isEntry(first) || isExit(first)) {
                while (eventIndex < ordered.size()) {
                    ActionEvent next = ordered.get(eventIndex);
                    if (!sameActionFamily(first, next) || next.orderId() != first.orderId()) break;
                    group.add(next);
                    eventIndex++;
                }
            }
            actions.add(action(actions.size(), group));
        }
        return actions;
    }

    private ActionDraft action(int sequence, List<ActionEvent> events) {
        ActionEvent first = events.getFirst();
        ActionEvent last = events.getLast();
        BigDecimal totalQuantity = events.stream()
            .map(ActionEvent::allocatedQuantity)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal weightedPrice = events.stream()
            .map(event -> event.price().multiply(event.allocatedQuantity()))
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .divide(totalQuantity, PRICE_SCALE, RoundingMode.HALF_UP);
        BigDecimal realizedPnl = events.stream()
            .map(ActionEvent::allocatedRealizedPnl)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal commission = events.stream()
            .map(ActionEvent::allocatedCommission)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        String type = isExit(first)
            ? (last.positionQuantityAfter().signum() == 0 ? "FINAL_EXIT" : "PARTIAL_EXIT")
            : first.type();
        return new ActionDraft(
            sequence, type, first.orderId(), events.size(), totalQuantity, weightedPrice,
            realizedPnl, commission, first.executedAtEpochMs(), last.executedAtEpochMs(),
            last.positionQuantityAfter(), events.size() > 1, first.sequence(), last.sequence()
        );
    }

    private boolean isExit(ActionEvent event) {
        return "PARTIAL_EXIT".equals(event.type()) || "FINAL_EXIT".equals(event.type());
    }

    private boolean isEntry(ActionEvent event) {
        return "INITIAL_ENTRY".equals(event.type()) || "SCALE_IN".equals(event.type());
    }

    private boolean sameActionFamily(ActionEvent first, ActionEvent next) {
        return isEntry(first) && isEntry(next) || isExit(first) && isExit(next);
    }

    public record ActionEvent(
        int sequence,
        String type,
        long orderId,
        long executedAtEpochMs,
        BigDecimal price,
        BigDecimal allocatedQuantity,
        BigDecimal allocatedRealizedPnl,
        BigDecimal allocatedCommission,
        BigDecimal positionQuantityAfter
    ) {
    }

    public record ActionDraft(
        int sequence,
        String type,
        long orderId,
        int fillCount,
        BigDecimal totalAllocatedQuantity,
        BigDecimal weightedAveragePrice,
        BigDecimal summedAllocatedRealizedPnl,
        BigDecimal summedAllocatedCommission,
        long firstExecutedAtEpochMs,
        long lastExecutedAtEpochMs,
        BigDecimal positionQuantityAfter,
        boolean aggregated,
        int firstEventSequence,
        int representativeEventSequence
    ) {
    }
}
