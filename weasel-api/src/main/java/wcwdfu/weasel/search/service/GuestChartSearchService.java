package wcwdfu.weasel.search.service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.chat.storage.ImageUploadValidator;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.api.response.GuestChartSearchResponse;
import wcwdfu.weasel.search.config.GuestSearchProperties;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import wcwdfu.weasel.search.infra.SearchEngineFailureCodeMapper;
import wcwdfu.weasel.search.infra.SearchEngineRequestException;
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

@Service
public class GuestChartSearchService {
    private static final Logger log = LoggerFactory.getLogger(GuestChartSearchService.class);
    private final GuestSearchAdmissionPolicy admission;
    private final GuestSearchProperties properties;
    private final SearchEngineClient engine;
    private final SearchEngineAvailabilityService availability;

    public GuestChartSearchService(GuestSearchAdmissionPolicy admission, GuestSearchProperties properties,
        SearchEngineClient engine, SearchEngineAvailabilityService availability) {
        this.admission = admission;
        this.properties = properties;
        this.engine = engine;
        this.availability = availability;
    }

    public GuestChartSearchResponse search(GuestSearchIdentity.Identity identity, MultipartFile image) {
        var permit = admission.acquire(identity);
        boolean refund = true;
        long deadline = System.nanoTime() + properties.timeout().toNanos();
        try {
            StoredChatAttachmentContent content = imageContent(image);
            var request = SearchEngineSearchRequest.forGuest(permit.requestId(), availability.defaultEngineId());
            String filename = "image/png".equals(content.mimeType()) ? "chart.png" : "chart.jpg";
            var input = engine.inputPatternOnce(request, filename, content, remaining(deadline));
            validateResponse(request.requestId(), input);
            if ("needs_clarification".equals(input.status())) {
                var response = needsInput(input, input.missingFields());
                refund = false;
                return response;
            }
            if (!"ok".equals(input.status())) throw failure(input);
            ChartSearchProgressiveContract.requirePayload(input, "input_pattern", input.inputPattern());
            ChartSearchProgressiveContract.requirePayload(input, "search_context", input.searchContext());
            ChartSearchProgressiveContract.validateEffectiveOptions(input);
            List<String> missing = ChartSearchScopeMetadataValidator.missingRequiredMetadata(request, input.inputPattern());
            if (!missing.isEmpty()) {
                var response = needsInput(input, missing);
                refund = false;
                return response;
            }
            var resultsRequest = new SearchEngineResultsRequest(request.requestId(), request.accountTier(),
                request.searchPipelineVersion(), input.inputPattern(), input.searchContext(),
                input.effectiveSearchOptions() == null ? request.searchOptions() : input.effectiveSearchOptions());
            var results = engine.resultsOnce(resultsRequest, remaining(deadline));
            validateResponse(request.requestId(), results);
            if ("needs_clarification".equals(results.status())) {
                var response = needsInput(results, results.missingFields());
                refund = false;
                return response;
            }
            if (!"ok".equals(results.status()) && !"not_found".equals(results.status())) throw failure(results);
            ChartSearchProgressiveContract.requirePayload(results, "result_set", results.resultSet());
            int count = ChartSearchResultPayloadMapper.resultCount(results);
            var resultSet = ChartSearchResultPayloadMapper.resultSet(results, count, ChartSearchResultPayloadMapper.summary(results, count));
            var response = new GuestChartSearchResponse(request.requestId(), count == 0 ? "NOT_FOUND" : "SUCCEEDED",
                input.inputPattern(), resultSet, null, List.of(), ChartSearchClarificationContract.warningCodes(results.warnings(), null));
            refund = false;
            return response;
        } catch (SearchEngineRequestException exception) {
            refund = !chargeable(exception.publicErrorCode().name());
            log.warn("Guest search engine request failed. requestId={}, errorCode={}", permit.requestId(), exception.publicErrorCode());
            throw publicFailure(exception.publicErrorCode());
        } catch (ChatApiException exception) {
            refund = !chargeable(exception.getCode());
            throw exception;
        } catch (RuntimeException exception) {
            log.error("Guest search failed. requestId={}", permit.requestId(), exception);
            throw publicFailure(ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR);
        } finally {
            admission.finish(permit, refund);
        }
    }

    private StoredChatAttachmentContent imageContent(MultipartFile file) {
        var validated = ImageUploadValidator.validate(file, properties.maxImageBytes(), properties.maxPixelCount());
        return new StoredChatAttachmentContent(new ByteArrayResource(validated.bytes()), validated.mimeType(), validated.bytes().length);
    }

    private Duration remaining(long deadline) {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) throw publicFailure(ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT);
        return Duration.ofNanos(nanos);
    }

    private void validateResponse(String requestId, SearchEngineSearchResponse response) {
        if (response == null || !requestId.equals(response.requestId())) {
            throw new IllegalStateException("Search engine returned a missing or mismatched response.");
        }
    }

    private GuestChartSearchResponse needsInput(SearchEngineSearchResponse response, List<String> missing) {
        boolean replacement = response.warnings() != null && response.warnings().stream().anyMatch(warning ->
            warning != null && ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED.equals(warning.code()));
        String errorCode = replacement ? "IMAGE_REPLACEMENT_REQUIRED" : ChartSearchClarificationContract.SEARCH_NEEDS_INPUT;
        ChartSearchInputPattern pattern = replacement ? null : response.inputPattern();
        return new GuestChartSearchResponse(response.requestId(), "NEEDS_INPUT", pattern, null, errorCode,
            replacement ? List.of("image") : ChartSearchClarificationContract.normalizeMissingFields(missing),
            ChartSearchClarificationContract.warningCodes(response.warnings(), replacement
                ? ChartSearchClarificationContract.IMAGE_REPLACEMENT_REQUIRED : ChartSearchClarificationContract.MISSING_CHART_METADATA));
    }

    private ChatApiException failure(SearchEngineSearchResponse response) {
        String warning = response.warnings() == null ? null : response.warnings().stream()
            .filter(value -> value != null && value.code() != null).map(SearchEngineSearchResponse.Warning::code).findFirst().orElse(null);
        return publicFailure(SearchEngineFailureCodeMapper.fromResponse(response.status(), warning));
    }

    private boolean chargeable(String code) {
        return "INVALID_REQUEST".equals(code) || "IMAGE_ANALYSIS_FAILED".equals(code) || "PATTERN_EXTRACTION_FAILED".equals(code);
    }

    private ChatApiException publicFailure(ChartSearchErrorCode code) {
        HttpStatus status = chargeable(code.name()) ? HttpStatus.UNPROCESSABLE_ENTITY
            : code == ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.SERVICE_UNAVAILABLE;
        return new ChatApiException(status, code.name(), "Chart search could not be completed.", Map.of());
    }
}
