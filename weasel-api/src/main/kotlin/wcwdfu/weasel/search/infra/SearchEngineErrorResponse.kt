package wcwdfu.weasel.search.infra

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

@JsonIgnoreProperties(ignoreUnknown = true)
@kotlin.jvm.JvmRecord
data class SearchEngineErrorResponse(
    val status: String?,
    val error: Error?
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    @kotlin.jvm.JvmRecord
    data class Error(
        val code: String?,
        val message: String?
    )
}
