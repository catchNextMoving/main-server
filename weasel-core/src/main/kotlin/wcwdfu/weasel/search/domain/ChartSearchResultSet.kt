package wcwdfu.weasel.search.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.OneToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

@Entity
@Table(name = "chart_search_result_set")
class ChartSearchResultSet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "search_request_id", nullable = false, unique = true)
    var searchRequest: ChartSearchRequest? = null
        protected set

    @Column(name = "result_count", nullable = false)
    var resultCount: Int = 0
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "summary_json", columnDefinition = "jsonb")
    var summaryJson: MutableMap<String, Any?>? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "results_json", nullable = false, columnDefinition = "jsonb")
    var resultsJson: MutableMap<String, Any?>? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        searchRequest: ChartSearchRequest?,
        resultCount: Int,
        summaryJson: MutableMap<String, Any?>?,
        resultsJson: MutableMap<String, Any?>?
    ) {
        this.searchRequest = searchRequest
        this.resultCount = resultCount
        this.summaryJson = summaryJson
        this.resultsJson = resultsJson
    }

    fun replaceResults(
        resultCount: Int,
        summaryJson: MutableMap<String, Any?>?,
        resultsJson: MutableMap<String, Any?>?
    ) {
        this.resultCount = resultCount
        this.summaryJson = summaryJson
        this.resultsJson = resultsJson
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
