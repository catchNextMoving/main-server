package wcwdfu.weasel.market.collection.domain;

/** Observed durations for one successful feature attempt, in milliseconds. */
public record FeatureStageDurations(long preparationMs, long queueMs, long writeMs) {
    public FeatureStageDurations {
        if (preparationMs < 0 || queueMs < 0 || writeMs < 0) {
            throw new IllegalArgumentException("Feature durations must not be negative");
        }
    }
}
