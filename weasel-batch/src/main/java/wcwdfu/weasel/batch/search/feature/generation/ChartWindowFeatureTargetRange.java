package wcwdfu.weasel.batch.search.feature.generation;

import java.time.Instant;

record ChartWindowFeatureTargetRange(
    Instant startTime,
    Instant endTime,
    Instant requestEndTime,
    boolean includeLeadingOverlap
) {
}
