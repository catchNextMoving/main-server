package wcwdfu.weasel.community.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.Table

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import tools.jackson.databind.JsonNode
import java.time.Instant

@Entity
@Table(name = "community_notice_content")
class CommunityNoticeContent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "post_id", nullable = false)
    var post: CommunityPost? = null
        protected set

    @Column(nullable = false, length = 10)
    var locale: String? = null
        protected set

    @Column(nullable = false, length = 160)
    var title: String? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content_document", nullable = false, columnDefinition = "jsonb")
    var contentDocument: JsonNode? = null
        protected set

    @Column(name = "content_text", nullable = false, columnDefinition = "text")
    var contentText: String? = null
        protected set

    @Column(name = "content_schema_version", nullable = false)
    var contentSchemaVersion: Int = 0
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        post: CommunityPost?,
        locale: String?,
        title: String?,
        contentDocument: JsonNode?,
        contentText: String?,
        contentSchemaVersion: Int
    ) {
        this.post = post
        this.locale = locale
        this.title = title
        this.contentDocument = contentDocument
        this.contentText = contentText
        this.contentSchemaVersion = contentSchemaVersion
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        createdAt = now
        updatedAt = now
    }
}
