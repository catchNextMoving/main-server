package wcwdfu.weasel.search.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

@JsonIgnoreProperties(ignoreUnknown = false)
public record ChartSearchSourceDateRange(
    @JsonProperty("start_time")
    Instant startTime,
    @JsonProperty("end_time")
    Instant endTime
) {
}
