package wcwdfu.weasel.search.infra;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
record SearchEngineErrorResponse(
    String status,
    Error error
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Error(
        String code,
        String message
    ) {
    }
}
