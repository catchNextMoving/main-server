package wcwdfu.weasel.search.service

import java.util.LinkedHashMap

import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.infra.CandidateListingDto
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse.Scores
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse.SearchOptions
import java.time.Instant
import java.util.*

object ChartSearchResultPayloadMapper {
    private const val CHART_PREVIEW_LIMIT = 4

    fun summary(response: SearchEngineSearchResponse, resultCount: Int): MutableMap<String, Any?> {
        val summary: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        summary.put("status", response.status)
        summary.put("requestId", response.requestId)
        summary.put("searchProfile", response.searchProfile)
        summary.put("querySource", response.querySource)
        summary.put("resultCount", resultCount)
        summary.put("topScore", topScore(response))
        return summary
    }

    fun resultSet(
        response: SearchEngineSearchResponse,
        resultCount: Int,
        summary: MutableMap<String, Any?>?
    ): MutableMap<String, Any?> {
        if (response.resultSet != null && !response.resultSet.isEmpty()) {
            validateCandidateListingInvariant(response.resultSet)
            val resultSet: MutableMap<String, Any?> = LinkedHashMap<String, Any?>(response.resultSet)
            resultSet.putIfAbsent("resultCount", resultCount)
            resultSet.putIfAbsent("chartPreviewLimit", CHART_PREVIEW_LIMIT)
            resultSet.putIfAbsent("summary", summary)
            return resultSet
        }
        val resultSet: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        resultSet.put("status", response.status)
        resultSet.put("searchProfile", response.searchProfile)
        resultSet.put("querySource", response.querySource)
        resultSet.put("resultCount", resultCount)
        resultSet.put("chartPreviewLimit", CHART_PREVIEW_LIMIT)
        resultSet.put("warnings", warningCodes(response.warnings))
        resultSet.put("missingFields", listOrEmpty<String>(response.missingFields))
        resultSet.put("query", query(response.query))
        resultSet.put("appliedOptions", searchOptions(response.searchOptions))
        resultSet.put("results", results(response.results))
        resultSet.put("summary", summary)
        return resultSet
    }

    fun resultCount(response: SearchEngineSearchResponse): Int {
        if (response.resultSet != null) {
            val value = response.resultSet.get("resultCount")
            if (value is Number) return value.toInt()
        }
        return if (response.results == null) 0 else response.results.size
    }

    fun inputPattern(response: SearchEngineSearchResponse): ChartSearchInputPattern? { return response.inputPattern }

    fun searchContext(response: SearchEngineSearchResponse): MutableMap<String, Any?>? { return response.searchContext }

    fun queryFeature(response: SearchEngineSearchResponse): MutableMap<String, Any?> {
        val queryFeature: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        queryFeature.put("querySource", response.querySource)
        queryFeature.put("query", query(response.query))
        queryFeature.put("appliedOptions", searchOptions(response.searchOptions))
        queryFeature.put("warnings", warnings(response.warnings))
        queryFeature.put("missingFields", listOrEmpty<String>(response.missingFields))
        return queryFeature
    }

    private fun query(query: SearchEngineSearchResponse.Query?): MutableMap<String, Any?> {
        if (query == null) return java.util.Map.of<String, Any?>()
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("symbol", query.symbol)
        value.put("interval", query.interval)
        value.put("rangeStart", query.rangeStart)
        value.put("rangeEnd", query.rangeEnd)
        value.put("detectedCandleCount", query.detectedCandleCount)
        value.put("searchProfile", query.searchProfile)
        value.put("windowSize", query.windowSize)
        value.put("distanceMetric", query.distanceMetric)
        value.put("featureVersion", query.featureVersion)
        return value
    }

    private fun searchOptions(options: SearchOptions?): MutableMap<String, Any?> {
        if (options == null) return java.util.Map.of<String, Any?>()
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("searchProfile", options.searchProfile)
        value.put("interval", options.interval)
        value.put("windowSize", options.windowSize)
        value.put("distanceMetric", options.distanceMetric)
        value.put("topK", options.topK)
        value.put("filters", filters(options.filters))
        value.put("rerankWeights", rerankWeights(options.rerankWeights))
        return value
    }

    private fun filters(filters: SearchEngineSearchResponse.Filters?): MutableMap<String, Any?> {
        if (filters == null) return java.util.Map.of<String, Any?>()
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("marketTypes", listOrEmpty<String>(filters.marketTypes))
        value.put("timeframeMode", filters.timeframeMode)
        value.put("symbolMode", filters.symbolMode)
        value.put("assetScope", filters.assetScope)
        value.put("instrumentTypeScope", filters.instrumentTypeScope)
        value.put("productFormScope", filters.productFormScope)
        value.put("startTimeFrom", filters.startTimeFrom)
        value.put("endTimeTo", filters.endTimeTo)
        value.put("excludeSymbols", listOrEmpty<String>(filters.excludeSymbols))
        value.put("minAvgQuoteVolume", filters.minAvgQuoteVolume)
        value.put("minMaxQuoteVolume", filters.minMaxQuoteVolume)
        value.put("minTotalQuoteVolume", filters.minTotalQuoteVolume)
        value.put("minVolumeSpikeRatio", filters.minVolumeSpikeRatio)
        return value
    }

    private fun rerankWeights(weights: SearchEngineSearchResponse.RerankWeights?): MutableMap<String, Any?> {
        if (weights == null) return java.util.Map.of<String, Any?>()
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("priceShape", weights.priceShape)
        value.put("candleShape", weights.candleShape)
        value.put("wick", weights.wick)
        value.put("volumePattern", weights.volumePattern)
        value.put("volatility", weights.volatility)
        return value
    }

    private fun results(results: MutableList<SearchEngineSearchResponse.Result>?): MutableList<MutableMap<String, Any?>> {
        if (results == null || results.isEmpty()) return mutableListOf<MutableMap<String, Any?>>()
        return results.stream()
            .map<MutableMap<String, Any?>> { obj: SearchEngineSearchResponse.Result? -> ChartSearchResultPayloadMapper.result(obj!!) }
            .toList()
    }

    private fun result(result: SearchEngineSearchResponse.Result): MutableMap<String, Any?> {
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("rank", result.rank)
        value.put("interval", result.interval)
        value.put("startTime", result.startTime)
        value.put("endTime", result.endTime)
        value.put("distance", result.distance)
        value.put("score", result.score)
        value.put("similarityScore", similarityScore(result))
        value.put("candidateListing", candidateListing(result.candidateListing))
        value.put("chartDataRef", result.chartDataRef)
        value.put("chartTarget", chartTarget(result))
        value.put("window", window(result))
        value.put("scores", scores(result.scores))
        value.put("metadata", metadata(result.metadata))
        value.put("explanation", result.explanation)
        return value
    }

    private fun candidateListing(candidateListing: CandidateListingDto?): MutableMap<String, Any?> {
        if (candidateListing == null) return java.util.Map.of<String, Any?>()
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("listingId", candidateListing.listingId)
        value.put("symbol", candidateListing.symbol)
        value.put("displayName", candidateListing.displayName)
        value.put("assetClass", candidateListing.assetClass)
        value.put("exchange", candidateListing.exchange)
        value.put("marketType", candidateListing.marketType)
        value.put("instrumentType", candidateListing.instrumentType)
        value.put("productForm", candidateListing.productForm)
        value.put("dataProvider", candidateListing.dataProvider)
        value.put("currency", candidateListing.currency)
        return value
    }

    private fun chartTarget(result: SearchEngineSearchResponse.Result): MutableMap<String, Any?> {
        if (result.chartTarget != null) {
            val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
            value.put("listingId", result.chartTarget.listingId)
            value.put("timeframe", result.chartTarget.timeframe)
            value.put("startTime", result.chartTarget.startTime)
            value.put("endTime", result.chartTarget.endTime)
            value.put("highlightStartTime", result.chartTarget.highlightStartTime)
            value.put("highlightEndTime", result.chartTarget.highlightEndTime)
            return value
        }
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put(
            "listingId",
            if (result.candidateListing == null) null else result.candidateListing.listingId
        )
        value.put("timeframe", result.interval)
        value.put("startTime", epochSecond(result.startTime))
        value.put("endTime", epochSecond(result.endTime))
        value.put("highlightStartTime", epochSecond(result.startTime))
        value.put("highlightEndTime", epochSecond(result.endTime))
        value.put("chartDataRef", result.chartDataRef)
        return value
    }

    private fun epochSecond(instant: Instant?): Long? { return if (instant == null) null else instant.getEpochSecond() }

    private fun window(result: SearchEngineSearchResponse.Result): MutableMap<String, Any?> {
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("startTime", epochSecond(result.startTime))
        value.put("endTime", epochSecond(result.endTime))
        if (result.window != null) {
            value.put("searchProfile", result.window.searchProfile)
            value.put("windowSize", result.window.windowSize)
        }
        return value
    }

    private fun scores(scores: Scores?): MutableMap<String, Any?> {
        if (scores == null) return java.util.Map.of<String, Any?>()
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("total", scores.total)
        value.put("priceShape", scores.priceShape)
        value.put("candleShape", scores.candleShape)
        value.put("wick", scores.wick)
        value.put("volumePattern", scores.volumePattern)
        value.put("volatility", scores.volatility)
        return value
    }

    private fun metadata(metadata: SearchEngineSearchResponse.Metadata?): MutableMap<String, Any?> {
        if (metadata == null) return java.util.Map.of<String, Any?>()
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("marketType", metadata.marketType)
        value.put("priceChangePct", metadata.priceChangePct)
        value.put("volatility", metadata.volatility)
        value.put("avgQuoteVolume", metadata.avgQuoteVolume)
        value.put("maxQuoteVolume", metadata.maxQuoteVolume)
        value.put("totalQuoteVolume", metadata.totalQuoteVolume)
        value.put("volumeSpikeRatio", metadata.volumeSpikeRatio)
        value.put("volumeTrendSlope", metadata.volumeTrendSlope)
        value.put("featureVersion", metadata.featureVersion)
        return value
    }

    private fun topScore(response: SearchEngineSearchResponse): Double? {
        if (response.results == null || response.results.isEmpty()) return null
        return similarityScore(response.results.get(0))
    }

    private fun similarityScore(result: SearchEngineSearchResponse.Result): Double? {
        return if (result.similarityScore == null) result.score else result.similarityScore
    }

    private fun validateCandidateListingInvariant(resultSet: MutableMap<String, Any?>) {
        val resultsValue = resultSet.get("results")
        if (resultsValue !is MutableList<*>) return
        for (resultValue in resultsValue) {
            if (resultValue !is MutableMap<*, *>) continue
            val candidateListingId = nestedString(resultValue.get("candidateListing"), "listingId")
            val chartTargetListingId = nestedString(resultValue.get("chartTarget"), "listingId")
            require(
                !(candidateListingId != null && chartTargetListingId != null && (candidateListingId != chartTargetListingId)
                        )
            ) { "candidateListing.listingId must match chartTarget.listingId." }
        }
    }

    private fun nestedString(value: Any?, key: String?): String? {
        if (value !is MutableMap<*, *>) return null
        val nestedValue: Any? = value.get(key)
        return if (nestedValue is String) nestedValue else null
    }

    private fun warningCodes(warnings: List<SearchEngineSearchResponse.Warning?>?): MutableList<String> {
        if (warnings == null || warnings.isEmpty()) return mutableListOf<String>()
        return warnings.stream()
            .map<String> { warning -> warning!!.code }
            .filter { obj: String? -> Objects.nonNull(obj) }
            .toList()
    }

    private fun warnings(warnings: List<SearchEngineSearchResponse.Warning?>?): MutableList<MutableMap<String, Any?>> {
        if (warnings == null || warnings.isEmpty()) return mutableListOf<MutableMap<String, Any?>>()
        return warnings.stream()
            .map<MutableMap<String, Any?>> { obj: SearchEngineSearchResponse.Warning? -> ChartSearchResultPayloadMapper.warning(obj!!) }
            .toList()
    }

    private fun warning(warning: SearchEngineSearchResponse.Warning): MutableMap<String, Any?> {
        val value: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        value.put("code", warning.code)
        value.put("message", warning.message)
        return value
    }

    private fun <T> listOrEmpty(values: MutableList<T>?): MutableList<T> {
        return if (values == null) mutableListOf<T>() else values
    }
}
