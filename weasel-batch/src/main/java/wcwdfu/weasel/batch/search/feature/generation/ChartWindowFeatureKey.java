package wcwdfu.weasel.batch.search.feature.generation;

import java.time.Instant;

record ChartWindowFeatureKey(Instant windowStartTime, Instant windowEndTime) {
}
