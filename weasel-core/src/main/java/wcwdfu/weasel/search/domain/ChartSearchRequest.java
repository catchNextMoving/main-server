package wcwdfu.weasel.search.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.AccountTier;

@Entity
@Table(name = "chart_search_request")
public class ChartSearchRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_tier", nullable = false, updatable = false, length = 20)
    private AccountTier accountTier = AccountTier.FREE;

    @Column(name = "search_engine_id", nullable = false, updatable = false, length = 80)
    private String searchEngineId = "v1";

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "thread_id", nullable = false)
    private ChatThread thread;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_message_id", nullable = false)
    private ChatMessage userMessage;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "image_attachment_id", nullable = false)
    private ChatAttachment imageAttachment;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assistant_message_id")
    private ChatMessage assistantMessage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ChartSearchRequestStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private ChartSearchStage stage;

    @Enumerated(EnumType.STRING)
    @Column(name = "search_mode", nullable = false, length = 30)
    private ChartSearchMode searchMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "market_scope", length = 30)
    private ChartSearchMarketScope marketScope;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_scope", nullable = false, length = 30)
    private ChartSearchAssetScope assetScope;

    @Enumerated(EnumType.STRING)
    @Column(name = "instrument_type_scope", nullable = false, length = 30)
    private ChartSearchInstrumentTypeScope instrumentTypeScope;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_form_scope", nullable = false, length = 30)
    private ChartSearchProductFormScope productFormScope;

    @Enumerated(EnumType.STRING)
    @Column(name = "timeframe_mode", nullable = false, length = 30)
    private ChartSearchTimeframeMode timeframeMode;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "timeframe_code")
    private KlineInterval timeframe;

    @Enumerated(EnumType.STRING)
    @Column(name = "symbol_mode", nullable = false, length = 30)
    private ChartSearchSymbolMode symbolMode;

    @Column(name = "symbol_text", length = 40)
    private String symbolText;

    @Column(name = "prompt_text", columnDefinition = "text")
    private String promptText;

    @Column(name = "result_limit", nullable = false)
    private int resultLimit;

    @Column(name = "result_offset", nullable = false)
    private int resultOffset;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "search_settings_json", columnDefinition = "jsonb")
    private Map<String, Object> searchSettingsJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "detected_metadata_json", columnDefinition = "jsonb")
    private Map<String, Object> detectedMetadataJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "interpreted_intent_json", columnDefinition = "jsonb")
    private Map<String, Object> interpretedIntentJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "query_feature_json", columnDefinition = "jsonb")
    private Map<String, Object> queryFeatureJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_pattern_json", columnDefinition = "jsonb")
    private ChartSearchInputPattern inputPatternJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "search_context_json", columnDefinition = "jsonb")
    private Map<String, Object> searchContextJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "effective_search_options_json", columnDefinition = "jsonb")
    private ChartSearchEffectiveOptions effectiveSearchOptionsJson;

    @Column(name = "effective_search_options_hash", length = 64)
    private String effectiveSearchOptionsHash;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "analysis_image_json", columnDefinition = "jsonb")
    private Map<String, Object> analysisImageJson;

    @Column(name = "error_code", length = 80)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "execution_owner", length = 64)
    private String executionOwner;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    protected ChartSearchRequest() {
    }

    public ChartSearchRequest(
        UserAccount userAccount,
        AccountTier accountTier,
        ChatThread thread,
        ChatMessage userMessage,
        ChatAttachment imageAttachment,
        ChartSearchMode searchMode,
        ChartSearchMarketScope marketScope,
        ChartSearchAssetScope assetScope,
        ChartSearchInstrumentTypeScope instrumentTypeScope,
        ChartSearchTimeframeMode timeframeMode,
        KlineInterval timeframe,
        ChartSearchSymbolMode symbolMode,
        String symbolText,
        String promptText,
        int resultLimit,
        int resultOffset,
        Map<String, Object> searchSettingsJson
    ) {
        this(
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
        );
    }

    public ChartSearchRequest(
        UserAccount userAccount,
        AccountTier accountTier,
        ChatThread thread,
        ChatMessage userMessage,
        ChatAttachment imageAttachment,
        ChartSearchMode searchMode,
        ChartSearchMarketScope marketScope,
        ChartSearchAssetScope assetScope,
        ChartSearchInstrumentTypeScope instrumentTypeScope,
        ChartSearchProductFormScope productFormScope,
        ChartSearchTimeframeMode timeframeMode,
        KlineInterval timeframe,
        ChartSearchSymbolMode symbolMode,
        String symbolText,
        String promptText,
        int resultLimit,
        int resultOffset,
        Map<String, Object> searchSettingsJson
    ) {
        this(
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
        );
    }

    public ChartSearchRequest(
        UserAccount userAccount,
        AccountTier accountTier,
        String searchEngineId,
        ChatThread thread,
        ChatMessage userMessage,
        ChatAttachment imageAttachment,
        ChartSearchMode searchMode,
        ChartSearchMarketScope marketScope,
        ChartSearchAssetScope assetScope,
        ChartSearchInstrumentTypeScope instrumentTypeScope,
        ChartSearchProductFormScope productFormScope,
        ChartSearchTimeframeMode timeframeMode,
        KlineInterval timeframe,
        ChartSearchSymbolMode symbolMode,
        String symbolText,
        String promptText,
        int resultLimit,
        int resultOffset,
        Map<String, Object> searchSettingsJson
    ) {
        this.userAccount = userAccount;
        this.accountTier = Objects.requireNonNull(accountTier, "Account tier is required.");
        this.searchEngineId = Objects.requireNonNull(
            searchEngineId,
            "Search engine id is required."
        );
        this.thread = thread;
        this.userMessage = userMessage;
        this.imageAttachment = imageAttachment;
        this.status = ChartSearchRequestStatus.PENDING;
        this.stage = ChartSearchStage.REQUEST_ACCEPTED;
        this.searchMode = searchMode;
        this.marketScope = marketScope;
        this.assetScope = assetScope;
        this.instrumentTypeScope = instrumentTypeScope;
        this.productFormScope = productFormScope;
        this.timeframeMode = timeframeMode;
        this.timeframe = timeframe;
        this.symbolMode = symbolMode;
        this.symbolText = symbolText;
        this.promptText = promptText;
        this.resultLimit = resultLimit;
        this.resultOffset = resultOffset;
        this.searchSettingsJson = searchSettingsJson;
    }

    public Long getId() {
        return id;
    }

    public UserAccount getUserAccount() {
        return userAccount;
    }

    public AccountTier getAccountTier() {
        return accountTier;
    }

    public String getSearchEngineId() {
        return searchEngineId;
    }

    public ChatThread getThread() {
        return thread;
    }

    public ChatMessage getUserMessage() {
        return userMessage;
    }

    public ChatAttachment getImageAttachment() {
        return imageAttachment;
    }

    public ChatMessage getAssistantMessage() {
        return assistantMessage;
    }

    public ChartSearchRequestStatus getStatus() {
        return status;
    }

    public ChartSearchStage getStage() {
        return stage;
    }

    public ChartSearchMode getSearchMode() {
        return searchMode;
    }

    public ChartSearchMarketScope getMarketScope() {
        return marketScope;
    }

    public ChartSearchAssetScope getAssetScope() {
        return assetScope;
    }

    public ChartSearchInstrumentTypeScope getInstrumentTypeScope() {
        return instrumentTypeScope;
    }

    public ChartSearchProductFormScope getProductFormScope() {
        return productFormScope;
    }

    public ChartSearchTimeframeMode getTimeframeMode() {
        return timeframeMode;
    }

    public KlineInterval getTimeframe() {
        return timeframe;
    }

    public ChartSearchSymbolMode getSymbolMode() {
        return symbolMode;
    }

    public String getSymbolText() {
        return symbolText;
    }

    public String getPromptText() {
        return promptText;
    }

    public int getResultLimit() {
        return resultLimit;
    }

    public int getResultOffset() {
        return resultOffset;
    }

    public Map<String, Object> getSearchSettingsJson() {
        return searchSettingsJson;
    }

    public Map<String, Object> getDetectedMetadataJson() {
        return detectedMetadataJson;
    }

    public Map<String, Object> getInterpretedIntentJson() {
        return interpretedIntentJson;
    }

    public Map<String, Object> getQueryFeatureJson() {
        return queryFeatureJson;
    }

    public ChartSearchInputPattern getInputPatternJson() {
        return inputPatternJson;
    }

    public Map<String, Object> getSearchContextJson() {
        return searchContextJson;
    }

    public ChartSearchEffectiveOptions getEffectiveSearchOptionsJson() {
        return effectiveSearchOptionsJson;
    }

    public String getEffectiveSearchOptionsHash() {
        return effectiveSearchOptionsHash;
    }

    public Map<String, Object> getAnalysisImageJson() {
        return analysisImageJson;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public String getExecutionOwner() {
        return executionOwner;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public void reserveExecution(String executionOwner, Instant leaseExpiresAt) {
        this.executionOwner = executionOwner;
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public void markRunning(String executionOwner, Instant startedAt, Instant leaseExpiresAt) {
        if (this.status != ChartSearchRequestStatus.PENDING) {
            throw new IllegalStateException("Only a pending chart search can start running.");
        }
        this.status = ChartSearchRequestStatus.RUNNING;
        this.stage = ChartSearchStage.ANALYZING_IMAGE;
        this.executionOwner = executionOwner;
        this.startedAt = startedAt;
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public void renewExecutionLease(String executionOwner, Instant leaseExpiresAt) {
        if (this.status != ChartSearchRequestStatus.RUNNING) {
            return;
        }
        if (this.executionOwner != null && !this.executionOwner.equals(executionOwner)) {
            throw new IllegalStateException("Chart search execution owner does not match.");
        }
        this.executionOwner = executionOwner;
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public void attachAssistantMessage(ChatMessage assistantMessage) {
        this.assistantMessage = assistantMessage;
    }

    public void markNeedsInput(String errorCode, String errorMessage) {
        this.status = ChartSearchRequestStatus.NEEDS_INPUT;
        if (this.inputPatternJson != null) {
            this.stage = ChartSearchStage.INPUT_PATTERN_READY;
        }
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.leaseExpiresAt = null;
    }

    public void requireImageReplacement(String message) {
        this.inputPatternJson = null;
        this.searchContextJson = null;
        this.effectiveSearchOptionsJson = null;
        this.effectiveSearchOptionsHash = null;
        attachAnalysisData(null, null, null);
        this.stage = ChartSearchStage.ANALYZING_IMAGE;
        this.imageAttachment.requireImageReplacement();
        markNeedsInput("IMAGE_REPLACEMENT_REQUIRED", message);
        this.completedAt = Instant.now();
    }

    public void markSucceeded(ChatMessage assistantMessage) {
        this.status = ChartSearchRequestStatus.SUCCEEDED;
        this.stage = ChartSearchStage.COMPLETED;
        this.assistantMessage = assistantMessage;
        this.completedAt = Instant.now();
        this.errorCode = null;
        this.errorMessage = null;
        this.leaseExpiresAt = null;
    }

    public void markFailed(String errorCode, String errorMessage) {
        this.status = ChartSearchRequestStatus.FAILED;
        this.stage = ChartSearchStage.FAILED;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.completedAt = Instant.now();
        this.leaseExpiresAt = null;
    }

    public void markCancelled(String errorCode, String errorMessage, Instant cancelledAt) {
        if (this.status != ChartSearchRequestStatus.PENDING
            && this.status != ChartSearchRequestStatus.RUNNING) return;
        this.status = ChartSearchRequestStatus.CANCELLED;
        this.stage = ChartSearchStage.FAILED;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.completedAt = cancelledAt;
        this.executionOwner = null;
        this.leaseExpiresAt = null;
    }

    public void attachInputPattern(ChartSearchInputPattern inputPatternJson) {
        if (inputPatternJson == null) {
            return;
        }
        this.inputPatternJson = inputPatternJson;
        if (this.status == ChartSearchRequestStatus.RUNNING) {
            this.stage = ChartSearchStage.INPUT_PATTERN_READY;
        }
    }

    public void attachSearchContext(Map<String, Object> searchContextJson) {
        if (searchContextJson == null) {
            return;
        }
        this.searchContextJson = searchContextJson;
    }

    public void attachEffectiveSearchOptions(
        ChartSearchEffectiveOptions effectiveSearchOptionsJson,
        String effectiveSearchOptionsHash
    ) {
        if (effectiveSearchOptionsJson == null) {
            return;
        }
        this.effectiveSearchOptionsJson = effectiveSearchOptionsJson;
        this.effectiveSearchOptionsHash = normalizeBlankToNull(effectiveSearchOptionsHash);
    }

    public void attachAnalysisImage(Map<String, Object> analysisImageJson) {
        if (analysisImageJson == null || analysisImageJson.isEmpty()) {
            return;
        }
        this.analysisImageJson = analysisImageJson;
    }

    public void markAnalysisImageDeleted(Instant deletedAt) {
        if (this.analysisImageJson == null) {
            return;
        }
        Map<String, Object> updated = new LinkedHashMap<>(this.analysisImageJson);
        updated.put("deletedAt", deletedAt.toString());
        this.analysisImageJson = updated;
    }

    public void attachAnalysisData(
        Map<String, Object> detectedMetadataJson,
        Map<String, Object> interpretedIntentJson,
        Map<String, Object> queryFeatureJson
    ) {
        this.detectedMetadataJson = detectedMetadataJson;
        this.interpretedIntentJson = interpretedIntentJson;
        this.queryFeatureJson = queryFeatureJson;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    private String normalizeBlankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
