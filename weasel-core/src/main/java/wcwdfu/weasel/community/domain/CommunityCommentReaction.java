package wcwdfu.weasel.community.domain;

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
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "community_comment_reaction")
public class CommunityCommentReaction {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "comment_id") private CommunityComment comment;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "user_id") private UserAccount user;
    @Enumerated(EnumType.STRING) @Column(name = "reaction_type", nullable = false, length = 20)
    private CommunityReactionType reactionType;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected CommunityCommentReaction() {}
    public CommunityCommentReaction(CommunityComment comment, UserAccount user, CommunityReactionType reactionType) {
        this.comment = comment; this.user = user; this.reactionType = reactionType;
    }
    public Long getId() { return id; }
    public CommunityComment getComment() { return comment; }
    public UserAccount getUser() { return user; }
    public CommunityReactionType getReactionType() { return reactionType; }
    public void changeTo(CommunityReactionType reactionType) { this.reactionType = reactionType; }
    @PrePersist void onCreate() { Instant now = Instant.now(); createdAt = now; updatedAt = now; }
    @PreUpdate void onUpdate() { updatedAt = Instant.now(); }
}
