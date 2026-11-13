package wcwdfu.weasel.community.domain

import kotlin.math.max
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
import jakarta.persistence.Version

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import tools.jackson.databind.JsonNode
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "community_post")
class CommunityPost {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var category: CommunityCategory? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    var author: UserAccount? = null
        protected set

    @Column(length = 160)
    var title: String? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content_document", columnDefinition = "jsonb")
    var contentDocument: JsonNode? = null
        protected set

    @Column(name = "content_text", columnDefinition = "text")
    var contentText: String? = null
        protected set

    @Column(name = "content_schema_version")
    var contentSchemaVersion: Int? = null
        protected set

    @Column(name = "is_pinned", nullable = false)
    var pinned: Boolean = false

    @Column(name = "view_count", nullable = false)
    var viewCount: Long = 0
        protected set

    @Column(name = "comment_count", nullable = false)
    var commentCount: Long = 0
        protected set

    @Column(name = "like_count", nullable = false)
    var likeCount: Long = 0
        protected set

    @Column(name = "dislike_count", nullable = false)
    var dislikeCount: Long = 0
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    @Column(name = "deleted_at")
    var deletedAt: Instant? = null
        protected set

    @Version
    @Column(nullable = false)
    private var version: Long = 0

    protected constructor()

    constructor(
        category: CommunityCategory?,
        author: UserAccount?,
        title: String?,
        contentDocument: JsonNode?,
        contentText: String?,
        contentSchemaVersion: Int?
    ) {
        this.category = category
        this.author = author
        updateContent(title, contentDocument, contentText, contentSchemaVersion)
    }

    val deleted: Boolean
        get() = deletedAt != null

    fun updateContent(
        title: String?,
        contentDocument: JsonNode?,
        contentText: String?,
        contentSchemaVersion: Int?
    ) {
        this.title = title
        this.contentDocument = contentDocument
        this.contentText = contentText
        this.contentSchemaVersion = contentSchemaVersion
    }

    fun incrementCommentCount() { commentCount++ }

    fun decrementCommentCount() { commentCount = max(0, commentCount - 1) }

    fun changeReactionCounts(previous: CommunityReactionType?, next: CommunityReactionType?) {
        if (previous == CommunityReactionType.LIKE) likeCount = max(0, likeCount - 1)
        if (previous == CommunityReactionType.DISLIKE) dislikeCount = max(0, dislikeCount - 1)
        if (next == CommunityReactionType.LIKE) likeCount++
        if (next == CommunityReactionType.DISLIKE) dislikeCount++
    }

    fun delete() {
        deletedAt = Instant.now()
        this.pinned = false
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        createdAt = now
        updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { updatedAt = Instant.now() }

    companion object {
        fun notice(author: UserAccount?): CommunityPost {
            return CommunityPost(CommunityCategory.NOTICES, author, null, null, null, null)
        }
    }
}
