package wcwdfu.weasel.batch.search.feature;

import java.time.Instant;

record ChartWindowFeatureTargetRange(
    Instant startTime,
    Instant endTime,
    Instant requestEndTime,
    boolean includeLeadingOverlap
) {
}
