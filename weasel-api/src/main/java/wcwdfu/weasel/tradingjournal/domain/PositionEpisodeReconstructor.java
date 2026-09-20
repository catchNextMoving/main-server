package wcwdfu.weasel.tradingjournal.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class PositionEpisodeReconstructor {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    public List<EpisodeDraft> reconstruct(List<TradingFill> fills) {
        Map<PositionKey, List<TradingFill>> grouped = new LinkedHashMap<>();
        fills.stream()
            .sorted(Comparator.comparing(TradingFill::executedAt).thenComparingLong(TradingFill::tradeId))
            .forEach(fill -> grouped.computeIfAbsent(
                new PositionKey(fill.marketSymbolId(), fill.symbol(), fill.positionSide()),
                ignored -> new ArrayList<>()
            ).add(fill));

        List<EpisodeDraft> result = new ArrayList<>();
        grouped.forEach((key, group) -> reconstructGroup(key, group, result));
        result.sort(Comparator.comparing(EpisodeDraft::openedAt).thenComparing(EpisodeDraft::symbol));
        return result;
    }

    private void reconstructGroup(PositionKey key, List<TradingFill> fills, List<EpisodeDraft> result) {
        MutableEpisode current = null;
        BigDecimal signedPosition = ZERO;
        for (TradingFill fill : fills) {
            BigDecimal signedFill = signedQuantity(fill);
            if (signedPosition.signum() == 0) {
                current = MutableEpisode.open(key, direction(signedFill), fill);
                signedPosition = signedFill;
                continue;
            }
            if (signedPosition.signum() == signedFill.signum()) {
                current.add(fill, fill.quantity(), "SCALE_IN", signedPosition.add(signedFill).abs(),
                    fill.realizedPnl(), fill.commission());
                current.entryQuantity = current.entryQuantity.add(fill.quantity());
                current.addFinancials(fill, BigDecimal.ONE);
                signedPosition = signedPosition.add(signedFill);
                continue;
            }

            BigDecimal closingQuantity = signedPosition.abs().min(fill.quantity());
            BigDecimal remainingQuantity = fill.quantity().subtract(closingQuantity);
            BigDecimal closeRatio = closingQuantity.divide(fill.quantity(), 18, RoundingMode.HALF_UP);
            BigDecimal closingCommission = fill.commission().multiply(closeRatio);
            BigDecimal positionAfterClose = signedPosition.abs().subtract(closingQuantity);
            current.exitQuantity = current.exitQuantity.add(closingQuantity);
            current.addCommission(closingCommission);
            current.realizedPnl = current.realizedPnl.add(fill.realizedPnl());
            current.add(
                fill,
                closingQuantity,
                positionAfterClose.signum() == 0 ? "FINAL_EXIT" : "PARTIAL_EXIT",
                positionAfterClose,
                fill.realizedPnl(),
                closingCommission
            );
            signedPosition = signedPosition.add(signedFill);

            if (positionAfterClose.signum() == 0) {
                current.closedAt = fill.executedAt();
                result.add(current.freeze());
                current = null;
            }
            if (remainingQuantity.signum() > 0) {
                if (!"BOTH".equals(fill.positionSide())) {
                    throw new IllegalArgumentException("Hedge-mode fill cannot cross through zero.");
                }
                BigDecimal openingCommission = fill.commission().subtract(closingCommission);
                current = MutableEpisode.open(
                    key, direction(signedFill), fill, remainingQuantity, openingCommission, false
                );
                signedPosition = signedFill.signum() > 0 ? remainingQuantity : remainingQuantity.negate();
            }
        }
        if (current != null) result.add(current.freeze());
    }

    private BigDecimal signedQuantity(TradingFill fill) {
        return switch (fill.positionSide()) {
            case "LONG" -> "BUY".equals(fill.side()) ? fill.quantity() : fill.quantity().negate();
            case "SHORT" -> "SELL".equals(fill.side()) ? fill.quantity().negate() : fill.quantity();
            case "BOTH" -> "BUY".equals(fill.side()) ? fill.quantity() : fill.quantity().negate();
            default -> throw new IllegalArgumentException("Unsupported positionSide: " + fill.positionSide());
        };
    }

    private String direction(BigDecimal signedQuantity) {
        return signedQuantity.signum() > 0 ? "LONG" : "SHORT";
    }

    public record EpisodeDraft(
        long marketSymbolId,
        String symbol,
        String positionKey,
        String direction,
        Instant openedAt,
        Instant closedAt,
        BigDecimal entryQuantity,
        BigDecimal exitQuantity,
        BigDecimal realizedPnl,
        BigDecimal commission,
        List<EventDraft> events
    ) {
    }

    public record EventDraft(
        long fillId,
        String type,
        BigDecimal allocatedQuantity,
        BigDecimal positionQuantityAfter,
        BigDecimal allocatedRealizedPnl,
        BigDecimal allocatedCommission
    ) {
    }

    private record PositionKey(long marketSymbolId, String symbol, String positionSide) {
    }

    private static final class MutableEpisode {
        private final PositionKey key;
        private final String direction;
        private final Instant openedAt;
        private final List<EventDraft> events = new ArrayList<>();
        private Instant closedAt;
        private BigDecimal entryQuantity;
        private BigDecimal exitQuantity = ZERO;
        private BigDecimal realizedPnl = ZERO;
        private BigDecimal commission = ZERO;

        private MutableEpisode(PositionKey key, String direction, TradingFill fill, BigDecimal quantity) {
            this.key = key;
            this.direction = direction;
            this.openedAt = fill.executedAt();
            this.entryQuantity = quantity;
        }

        static MutableEpisode open(PositionKey key, String direction, TradingFill fill) {
            return open(key, direction, fill, fill.quantity(), fill.commission(), true);
        }

        static MutableEpisode open(
            PositionKey key,
            String direction,
            TradingFill fill,
            BigDecimal quantity,
            BigDecimal allocatedCommission,
            boolean includeRealizedPnl
        ) {
            MutableEpisode episode = new MutableEpisode(key, direction, fill, quantity);
            episode.add(fill, quantity, "INITIAL_ENTRY", quantity,
                includeRealizedPnl ? fill.realizedPnl() : ZERO,
                allocatedCommission);
            episode.addCommission(allocatedCommission);
            if (includeRealizedPnl) episode.realizedPnl = episode.realizedPnl.add(fill.realizedPnl());
            return episode;
        }

        void add(
            TradingFill fill,
            BigDecimal quantity,
            String type,
            BigDecimal positionAfter,
            BigDecimal allocatedRealizedPnl,
            BigDecimal allocatedCommission
        ) {
            events.add(new EventDraft(
                fill.id(), type, quantity, positionAfter, allocatedRealizedPnl, allocatedCommission
            ));
        }

        void addFinancials(TradingFill fill, BigDecimal ratio) {
            realizedPnl = realizedPnl.add(fill.realizedPnl());
            addCommission(fill, ratio);
        }

        void addCommission(TradingFill fill, BigDecimal ratio) {
            commission = commission.add(fill.commission().multiply(ratio));
        }

        void addCommission(BigDecimal amount) {
            commission = commission.add(amount);
        }

        EpisodeDraft freeze() {
            return new EpisodeDraft(
                key.marketSymbolId(),
                key.symbol(),
                key.positionSide(),
                direction,
                openedAt,
                closedAt,
                entryQuantity,
                exitQuantity,
                realizedPnl,
                commission,
                List.copyOf(events)
            );
        }
    }
}
