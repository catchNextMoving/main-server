package wcwdfu.weasel.search.service

import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus

object ChartSearchAssistantContent {
    fun running(request: ChartSearchRequest, message: String?): MutableMap<String, Any?> {
        return base(request, "RUNNING", message, null)
    }

    fun succeeded(
        request: ChartSearchRequest,
        message: String?,
        resultSetJson: MutableMap<String, Any?>?
    ): MutableMap<String, Any?> { return base(request, "SUCCEEDED", message, resultSetJson) }

    fun failed(request: ChartSearchRequest, errorCode: ChartSearchErrorCode): MutableMap<String, Any?> {
        val json = base(request, "FAILED", null, null)
        json.put("errorCode", errorCode.name)
        return json
    }

    fun publicErrorMessage(request: ChartSearchRequest): String? {
        return when (request.status) {
            ChartSearchRequestStatus.FAILED, ChartSearchRequestStatus.NEEDS_INPUT -> null
            else -> request.errorMessage
        }
    }

    fun needsInput(
        request: ChartSearchRequest,
        errorCode: String?,
        missingFields: MutableList<String>?,
        warnings: MutableList<MutableMap<String, Any?>>?
    ): MutableMap<String, Any?> {
        val json = base(request, "NEEDS_INPUT", null, null)
        json.put("errorCode", errorCode)
        json.put("warnings", warnings)
        json.put("missingFields", missingFields)
        return json
    }

    private fun base(
        request: ChartSearchRequest,
        status: String?,
        message: String?,
        resultSetJson: MutableMap<String, Any?>?
    ): MutableMap<String, Any?> {
        val json: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        json.put("requestId", request.id)
        json.put("status", status)
        json.put("stage", if (request.stage == null) null else request.stage!!.name)
        json.put("message", message)
        json.put("requestedResultLimit", request.resultLimit)
        json.put("requestedResultOffset", request.resultOffset)
        json.put("searchEngineVersion", request.searchEngineId)
        json.put("inputPattern", request.inputPatternJson)
        json.put("resultSet", resultSetJson)
        return json
    }
}
