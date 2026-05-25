package wcwdfu.weasel.search.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "chart_search_result_set")
public class ChartSearchResultSet {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "search_request_id", nullable = false, unique = true)
    private ChartSearchRequest searchRequest;

    @Column(name = "result_count", nullable = false)
    private int resultCount;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "summary_json", columnDefinition = "jsonb")
    private Map<String, Object> summaryJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "results_json", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> resultsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChartSearchResultSet() {
    }

    public ChartSearchResultSet(
        ChartSearchRequest searchRequest,
        int resultCount,
        Map<String, Object> summaryJson,
        Map<String, Object> resultsJson
    ) {
        this.searchRequest = searchRequest;
        this.resultCount = resultCount;
        this.summaryJson = summaryJson;
        this.resultsJson = resultsJson;
    }

    public Long getId() {
        return id;
    }

    public ChartSearchRequest getSearchRequest() {
        return searchRequest;
    }

    public int getResultCount() {
        return resultCount;
    }

    public Map<String, Object> getSummaryJson() {
        return summaryJson;
    }

    public Map<String, Object> getResultsJson() {
        return resultsJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void replaceResults(
        int resultCount,
        Map<String, Object> summaryJson,
        Map<String, Object> resultsJson
    ) {
        this.resultCount = resultCount;
        this.summaryJson = summaryJson;
        this.resultsJson = resultsJson;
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
}
