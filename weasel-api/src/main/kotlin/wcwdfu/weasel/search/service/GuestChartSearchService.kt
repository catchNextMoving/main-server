package wcwdfu.weasel.search.service

import wcwdfu.weasel.search.infra.SearchEngineClient
import wcwdfu.weasel.search.infra.SearchEngineFailureCodeMapper
import wcwdfu.weasel.search.infra.SearchEngineRequestException
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.chat.storage.ImageUploadValidator
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import wcwdfu.weasel.search.api.response.GuestChartSearchResponse
import wcwdfu.weasel.search.config.GuestSearchProperties
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import java.time.Duration

@Service
class GuestChartSearchService(
    private val admission: GuestSearchAdmissionPolicy, private val properties: GuestSearchProperties,
    private val engine: SearchEngineClient, private val availability: SearchEngineAvailabilityService
) {
    fun search(identity: GuestSearchIdentity.Identity?, image: MultipartFile?): GuestChartSearchResponse {
        val permit = admission.acquire(identity)
        var refund = true
        val deadline = System.nanoTime() + properties.timeout()!!.toNanos()
        try {
            val content = imageContent(image)
            val request = SearchEngineSearchRequest.forGuest(permit.requestId, availability.defaultEngineId())
            val filename = if ("image/png" == content.mimeType) "chart.png" else "chart.jpg"
            val input = engine.inputPatternOnce(request, filename, content, remaining(deadline)!!)
            validateResponse(request.requestId!!, input!!)
            if ("needs_clarification" == input.status) {
                val response = needsInput(input, input.missingFields)
                refund = false
                return response
            }
            if ("ok" != input.status) throw failure(input)
            ChartSearchProgressiveContract.requirePayload(input, "input_pattern", input.inputPattern)
            ChartSearchProgressiveContract.requirePayload(input, "search_context", input.searchContext)
            ChartSearchProgressiveContract.validateEffectiveOptions(input)
            val missing = ChartSearchScopeMetadataValidator.missingRequiredMetadata(request, input.inputPattern!!)
            if (!missing!!.isEmpty()) {
                val response = needsInput(input, missing)
                refund = false
                return response
            }
            val resultsRequest = SearchEngineResultsRequest(
                request.requestId, request.accountTier,
                request.searchPipelineVersion, input.inputPattern, input.searchContext,
                if (input.effectiveSearchOptions == null) request.searchOptions else input.effectiveSearchOptions
            )
            val results = engine.resultsOnce(resultsRequest, remaining(deadline)!!)
            validateResponse(request.requestId, results!!)
            if ("needs_clarification" == results.status) {
                val response = needsInput(results, results.missingFields, input.inputPattern)
                refund = false
                return response
            }
            if ("ok" != results.status && "not_found" != results.status) throw failure(results)
            ChartSearchProgressiveContract.requirePayload(results, "result_set", results.resultSet)
            val count = ChartSearchResultPayloadMapper.resultCount(results)
            val resultSet = ChartSearchResultPayloadMapper.resultSet(
                results,
                count,
                ChartSearchResultPayloadMapper.summary(results, count)
            )
            val response = GuestChartSearchResponse(
                request.requestId,
                if (count == 0) "NOT_FOUND" else "SUCCEEDED",
                input.inputPattern,
                resultSet,
                null,
                mutableListOf<String>(),
                ChartSearchClarificationContract.warningCodes(results.warnings, null)
            )
            refund = false
            return response
        } catch (exception: SearchEngineRequestException) {
            refund = !chargeable(exception.publicErrorCode().name)
            log.warn(
                "Guest search engine request failed. requestId={}, errorCode={}",
                permit.requestId,
                exception.publicErrorCode()
            )
            throw publicFailure(exception.publicErrorCode())
        } catch (exception: ChatApiException) {
            refund = !chargeable(exception.code)
            throw exception
        } catch (exception: RuntimeException) {
            log.error("Guest search failed. requestId={}", permit.requestId, exception)
            throw publicFailure(ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR)
        } finally {
            admission.finish(permit, refund)
        }
    }

    private fun imageContent(file: MultipartFile?): StoredChatAttachmentContent {
        val validated = ImageUploadValidator.validate(file, properties.maxImageBytes, properties.maxPixelCount)
        return StoredChatAttachmentContent(
            ByteArrayResource(validated.bytes!!),
            validated.mimeType,
            validated.bytes.size.toLong()
        )
    }

    private fun remaining(deadline: Long): Duration? {
        val nanos = deadline - System.nanoTime()
        if (nanos <= 0) throw publicFailure(ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT)
        return Duration.ofNanos(nanos)
    }

    private fun validateResponse(requestId: String, response: SearchEngineSearchResponse?) {
        check(!(response == null || requestId != response.requestId)) { "Search engine returned a missing or mismatched response." }
    }

    private fun needsInput(
        response: SearchEngineSearchResponse,
        missing: MutableList<String>?,
        pattern: ChartSearchInputPattern? = response.inputPattern
    ): GuestChartSearchResponse {
        val replacement = response.warnings != null && response.warnings.stream()
            .anyMatch { warning: SearchEngineSearchResponse.Warning? -> warning != null && ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED == warning.code }
        val errorCode =
            if (replacement) "IMAGE_REPLACEMENT_REQUIRED" else ChartSearchClarificationContract.SEARCH_NEEDS_INPUT
        return GuestChartSearchResponse(
            response.requestId, "NEEDS_INPUT", if (replacement) null else pattern, null, errorCode,
            if (replacement) mutableListOf<String>("image") else ChartSearchClarificationContract.normalizeMissingFields(
                missing
            ),
            ChartSearchClarificationContract.warningCodes(
                response.warnings, if (replacement)
                    ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED
                else
                    ChartSearchClarificationContract.MISSING_CHART_METADATA
            )
        )
    }

    private fun failure(response: SearchEngineSearchResponse): ChatApiException {
        val warning = if (response.warnings == null) null else response.warnings.stream()
            .filter { value: SearchEngineSearchResponse.Warning? -> value != null && value.code != null }
            .map<String> { value -> value!!.code }.findFirst().orElse(null)
        return publicFailure(SearchEngineFailureCodeMapper.fromResponse(response.status, warning))
    }

    private fun chargeable(code: String?): Boolean {
        return "INVALID_REQUEST" == code || "IMAGE_ANALYSIS_FAILED" == code || "PATTERN_EXTRACTION_FAILED" == code
    }

    private fun publicFailure(code: ChartSearchErrorCode): ChatApiException {
        val status = if (chargeable(code.name))
            HttpStatus.UNPROCESSABLE_ENTITY
        else
            if (code == ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT) HttpStatus.GATEWAY_TIMEOUT else HttpStatus.SERVICE_UNAVAILABLE
        return ChatApiException(status, code.name, "Chart search could not be completed.", java.util.Map.of<String, Any?>())
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(GuestChartSearchService::class.java) }
}
