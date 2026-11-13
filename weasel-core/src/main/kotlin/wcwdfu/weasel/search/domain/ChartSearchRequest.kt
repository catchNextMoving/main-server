package wcwdfu.weasel.search.domain

import wcwdfu.weasel.common.text.isJavaBlank

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import java.util.LinkedHashMap
import java.util.Objects

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.*

@Entity
@Table(name = "chart_search_request")
class ChartSearchRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    var userAccount: UserAccount? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "account_tier", nullable = false, updatable = false, length = 20)
    var accountTier: AccountTier = AccountTier.FREE
        protected set

    @Column(name = "search_engine_id", nullable = false, updatable = false, length = 80)
    var searchEngineId: String = "v1"
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "thread_id", nullable = false)
    var thread: ChatThread? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_message_id", nullable = false)
    var userMessage: ChatMessage? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "image_attachment_id", nullable = false)
    private var imageAttachment: ChatAttachment? = null

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assistant_message_id")
    var assistantMessage: ChatMessage? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: ChartSearchRequestStatus? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    var stage: ChartSearchStage? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "search_mode", nullable = false, length = 30)
    var searchMode: ChartSearchMode? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "market_scope", length = 30)
    var marketScope: ChartSearchMarketScope? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_scope", nullable = false, length = 30)
    var assetScope: ChartSearchAssetScope? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "instrument_type_scope", nullable = false, length = 30)
    var instrumentTypeScope: ChartSearchInstrumentTypeScope? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "product_form_scope", nullable = false, length = 30)
    var productFormScope: ChartSearchProductFormScope? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "timeframe_mode", nullable = false, length = 30)
    var timeframeMode: ChartSearchTimeframeMode? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "timeframe_code")
    var timeframe: KlineInterval? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "symbol_mode", nullable = false, length = 30)
    var symbolMode: ChartSearchSymbolMode? = null
        protected set

    @Column(name = "symbol_text", length = 40)
    var symbolText: String? = null
        protected set

    @Column(name = "prompt_text", columnDefinition = "text")
    var promptText: String? = null
        protected set

    @Column(name = "result_limit", nullable = false)
    var resultLimit: Int = 0
        protected set

    @Column(name = "result_offset", nullable = false)
    var resultOffset: Int = 0
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "search_settings_json", columnDefinition = "jsonb")
    var searchSettingsJson: MutableMap<String, Any?>? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "detected_metadata_json", columnDefinition = "jsonb")
    var detectedMetadataJson: MutableMap<String, Any?>? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "interpreted_intent_json", columnDefinition = "jsonb")
    var interpretedIntentJson: MutableMap<String, Any?>? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "query_feature_json", columnDefinition = "jsonb")
    var queryFeatureJson: MutableMap<String, Any?>? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_pattern_json", columnDefinition = "jsonb")
    var inputPatternJson: ChartSearchInputPattern? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "search_context_json", columnDefinition = "jsonb")
    var searchContextJson: MutableMap<String, Any?>? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "effective_search_options_json", columnDefinition = "jsonb")
    var effectiveSearchOptionsJson: ChartSearchEffectiveOptions? = null
        protected set

    @Column(name = "effective_search_options_hash", length = 64)
    var effectiveSearchOptionsHash: String? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "analysis_image_json", columnDefinition = "jsonb")
    var analysisImageJson: MutableMap<String, Any?>? = null
        protected set

    @Column(name = "error_code", length = 80)
    var errorCode: String? = null
        protected set

    @Column(name = "error_message", columnDefinition = "text")
    var errorMessage: String? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    @Column(name = "completed_at")
    var completedAt: Instant? = null
        protected set

    @Column(name = "started_at")
    var startedAt: Instant? = null
        protected set

    @Column(name = "execution_owner", length = 64)
    var executionOwner: String? = null
        protected set

    @Column(name = "lease_expires_at")
    var leaseExpiresAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        userAccount: UserAccount?,
        accountTier: AccountTier,
        thread: ChatThread?,
        userMessage: ChatMessage?,
        imageAttachment: ChatAttachment,
        searchMode: ChartSearchMode?,
        marketScope: ChartSearchMarketScope?,
        assetScope: ChartSearchAssetScope?,
        instrumentTypeScope: ChartSearchInstrumentTypeScope?,
        timeframeMode: ChartSearchTimeframeMode?,
        timeframe: KlineInterval?,
        symbolMode: ChartSearchSymbolMode?,
        symbolText: String?,
        promptText: String?,
        resultLimit: Int,
        resultOffset: Int,
        searchSettingsJson: MutableMap<String, Any?>?
    ) : this(
        userAccount,
        accountTier,
        "v1",
        thread,
        userMessage,
        imageAttachment,
        searchMode,
        marketScope,
        assetScope,
        instrumentTypeScope,
        ChartSearchProductFormScope.ANY,
        timeframeMode,
        timeframe,
        symbolMode,
        symbolText,
        promptText,
        resultLimit,
        resultOffset,
        searchSettingsJson
    )

    constructor(
        userAccount: UserAccount?,
        accountTier: AccountTier,
        thread: ChatThread?,
        userMessage: ChatMessage?,
        imageAttachment: ChatAttachment,
        searchMode: ChartSearchMode?,
        marketScope: ChartSearchMarketScope?,
        assetScope: ChartSearchAssetScope?,
        instrumentTypeScope: ChartSearchInstrumentTypeScope?,
        productFormScope: ChartSearchProductFormScope?,
        timeframeMode: ChartSearchTimeframeMode?,
        timeframe: KlineInterval?,
        symbolMode: ChartSearchSymbolMode?,
        symbolText: String?,
        promptText: String?,
        resultLimit: Int,
        resultOffset: Int,
        searchSettingsJson: MutableMap<String, Any?>?
    ) : this(
        userAccount,
        accountTier,
        "v1",
        thread,
        userMessage,
        imageAttachment,
        searchMode,
        marketScope,
        assetScope,
        instrumentTypeScope,
        productFormScope,
        timeframeMode,
        timeframe,
        symbolMode,
        symbolText,
        promptText,
        resultLimit,
        resultOffset,
        searchSettingsJson
    )

    constructor(
        userAccount: UserAccount?,
        accountTier: AccountTier,
        searchEngineId: String,
        thread: ChatThread?,
        userMessage: ChatMessage?,
        imageAttachment: ChatAttachment,
        searchMode: ChartSearchMode?,
        marketScope: ChartSearchMarketScope?,
        assetScope: ChartSearchAssetScope?,
        instrumentTypeScope: ChartSearchInstrumentTypeScope?,
        productFormScope: ChartSearchProductFormScope?,
        timeframeMode: ChartSearchTimeframeMode?,
        timeframe: KlineInterval?,
        symbolMode: ChartSearchSymbolMode?,
        symbolText: String?,
        promptText: String?,
        resultLimit: Int,
        resultOffset: Int,
        searchSettingsJson: MutableMap<String, Any?>?
    ) {
        this.userAccount = userAccount
        this.accountTier = Objects.requireNonNull<AccountTier?>(accountTier, "Account tier is required.")
        this.searchEngineId = Objects.requireNonNull<String?>(
            searchEngineId,
            "Search engine id is required."
        )
        this.thread = thread
        this.userMessage = userMessage
        this.imageAttachment = imageAttachment
        this.status = ChartSearchRequestStatus.PENDING
        this.stage = ChartSearchStage.REQUEST_ACCEPTED
        this.searchMode = searchMode
        this.marketScope = marketScope
        this.assetScope = assetScope
        this.instrumentTypeScope = instrumentTypeScope
        this.productFormScope = productFormScope
        this.timeframeMode = timeframeMode
        this.timeframe = timeframe
        this.symbolMode = symbolMode
        this.symbolText = symbolText
        this.promptText = promptText
        this.resultLimit = resultLimit
        this.resultOffset = resultOffset
        this.searchSettingsJson = searchSettingsJson
    }

    fun getImageAttachment(): ChatAttachment { return imageAttachment!! }

    fun reserveExecution(executionOwner: String?, leaseExpiresAt: Instant?) {
        this.executionOwner = executionOwner
        this.leaseExpiresAt = leaseExpiresAt
    }

    fun markRunning(executionOwner: String?, startedAt: Instant?, leaseExpiresAt: Instant?) {
        check(this.status == ChartSearchRequestStatus.PENDING) { "Only a pending chart search can start running." }
        this.status = ChartSearchRequestStatus.RUNNING
        this.stage = ChartSearchStage.ANALYZING_IMAGE
        this.executionOwner = executionOwner
        this.startedAt = startedAt
        this.leaseExpiresAt = leaseExpiresAt
    }

    fun renewExecutionLease(executionOwner: String?, leaseExpiresAt: Instant?) {
        if (this.status != ChartSearchRequestStatus.RUNNING) return
        check(!(this.executionOwner != null && this.executionOwner != executionOwner)) { "Chart search execution owner does not match." }
        this.executionOwner = executionOwner
        this.leaseExpiresAt = leaseExpiresAt
    }

    fun attachAssistantMessage(assistantMessage: ChatMessage?) { this.assistantMessage = assistantMessage }

    fun markNeedsInput(errorCode: String?, errorMessage: String?) {
        this.status = ChartSearchRequestStatus.NEEDS_INPUT
        if (this.inputPatternJson != null) this.stage = ChartSearchStage.INPUT_PATTERN_READY
        this.errorCode = errorCode
        this.errorMessage = errorMessage
        this.leaseExpiresAt = null
    }

    fun requireImageReplacement(message: String?) {
        this.inputPatternJson = null
        this.searchContextJson = null
        this.effectiveSearchOptionsJson = null
        this.effectiveSearchOptionsHash = null
        attachAnalysisData(null, null, null)
        this.stage = ChartSearchStage.ANALYZING_IMAGE
        this.imageAttachment!!.requireImageReplacement()
        markNeedsInput("IMAGE_REPLACEMENT_REQUIRED", message)
        this.completedAt = Instant.now()
    }

    fun markSucceeded(assistantMessage: ChatMessage?) {
        this.status = ChartSearchRequestStatus.SUCCEEDED
        this.stage = ChartSearchStage.COMPLETED
        this.assistantMessage = assistantMessage
        this.completedAt = Instant.now()
        this.errorCode = null
        this.errorMessage = null
        this.leaseExpiresAt = null
    }

    fun markFailed(errorCode: String?, errorMessage: String?) {
        this.status = ChartSearchRequestStatus.FAILED
        this.stage = ChartSearchStage.FAILED
        this.errorCode = errorCode
        this.errorMessage = errorMessage
        this.completedAt = Instant.now()
        this.leaseExpiresAt = null
    }

    fun markCancelled(errorCode: String?, errorMessage: String?, cancelledAt: Instant?) {
        if (this.status != ChartSearchRequestStatus.PENDING
            && this.status != ChartSearchRequestStatus.RUNNING
        ) return
        this.status = ChartSearchRequestStatus.CANCELLED
        this.stage = ChartSearchStage.FAILED
        this.errorCode = errorCode
        this.errorMessage = errorMessage
        this.completedAt = cancelledAt
        this.executionOwner = null
        this.leaseExpiresAt = null
    }

    fun attachInputPattern(inputPatternJson: ChartSearchInputPattern?) {
        if (inputPatternJson == null) return
        this.inputPatternJson = inputPatternJson
        if (this.status == ChartSearchRequestStatus.RUNNING) this.stage = ChartSearchStage.INPUT_PATTERN_READY
    }

    fun attachSearchContext(searchContextJson: MutableMap<String, Any?>?) {
        if (searchContextJson == null) return
        this.searchContextJson = searchContextJson
    }

    fun attachEffectiveSearchOptions(
        effectiveSearchOptionsJson: ChartSearchEffectiveOptions?,
        effectiveSearchOptionsHash: String?
    ) {
        if (effectiveSearchOptionsJson == null) return
        this.effectiveSearchOptionsJson = effectiveSearchOptionsJson
        this.effectiveSearchOptionsHash = normalizeBlankToNull(effectiveSearchOptionsHash)
    }

    fun attachAnalysisImage(analysisImageJson: MutableMap<String, Any?>?) {
        if (analysisImageJson == null || analysisImageJson.isEmpty()) return
        this.analysisImageJson = analysisImageJson
    }

    fun markAnalysisImageDeleted(deletedAt: Instant) {
        if (this.analysisImageJson == null) return
        val updated: MutableMap<String, Any?> = LinkedHashMap<String, Any?>(this.analysisImageJson)
        updated.put("deletedAt", deletedAt.toString())
        this.analysisImageJson = updated
    }

    fun attachAnalysisData(
        detectedMetadataJson: MutableMap<String, Any?>?,
        interpretedIntentJson: MutableMap<String, Any?>?,
        queryFeatureJson: MutableMap<String, Any?>?
    ) {
        this.detectedMetadataJson = detectedMetadataJson
        this.interpretedIntentJson = interpretedIntentJson
        this.queryFeatureJson = queryFeatureJson
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }

    private fun normalizeBlankToNull(value: String?): String? {
        return if (value == null || value.isJavaBlank()) null else value
    }
}
