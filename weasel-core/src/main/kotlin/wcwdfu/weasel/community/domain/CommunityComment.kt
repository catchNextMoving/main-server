package wcwdfu.weasel.community.domain

import kotlin.math.max
import jakarta.persistence.Column
import jakarta.persistence.Entity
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
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "community_comment")
class CommunityComment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "post_id", nullable = false)
    var post: CommunityPost? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_comment_id")
    var parentComment: CommunityComment? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    var author: UserAccount? = null
        protected set

    @Column(nullable = false)
    var depth: Short = 0
        protected set

    @Column(length = 2000)
    var content: String? = null
        protected set

    @Column(name = "like_count", nullable = false)
    var likeCount: Long = 0
        protected set

    @Column(name = "dislike_count", nullable = false)
    var dislikeCount: Long = 0
        protected set

    @Column(name = "is_deleted", nullable = false)
    var deleted: Boolean = false
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    @Column(name = "edited_at")
    var editedAt: Instant? = null
        protected set

    @Version
    @Column(nullable = false)
    private var version: Long = 0

    protected constructor()

    constructor(
        post: CommunityPost?,
        parentComment: CommunityComment?,
        author: UserAccount?,
        depth: Short,
        content: String?
    ) {
        this.post = post
        this.parentComment = parentComment
        this.author = author
        this.depth = depth
        this.content = content
    }

    fun updateContent(content: String?) {
        this.content = content
        this.editedAt = Instant.now()
    }

    fun changeReactionCounts(previous: CommunityReactionType?, next: CommunityReactionType?) {
        if (previous == CommunityReactionType.LIKE) likeCount = max(0, likeCount - 1)
        if (previous == CommunityReactionType.DISLIKE) dislikeCount = max(0, dislikeCount - 1)
        if (next == CommunityReactionType.LIKE) likeCount++
        if (next == CommunityReactionType.DISLIKE) dislikeCount++
    }

    fun delete() {
        this.deleted = true
        content = null
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        createdAt = now
        updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { updatedAt = Instant.now() }
}
