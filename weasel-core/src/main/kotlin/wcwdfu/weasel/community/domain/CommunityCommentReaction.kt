package wcwdfu.weasel.community.domain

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

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "community_comment_reaction")
class CommunityCommentReaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "comment_id")
    var comment: CommunityComment? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    var user: UserAccount? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "reaction_type", nullable = false, length = 20)
    var reactionType: CommunityReactionType? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()
    constructor(comment: CommunityComment?, user: UserAccount?, reactionType: CommunityReactionType?) {
        this.comment = comment
        this.user = user
        this.reactionType = reactionType
    }

    fun changeTo(reactionType: CommunityReactionType?) { this.reactionType = reactionType }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        createdAt = now
        updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { updatedAt = Instant.now() }
}
