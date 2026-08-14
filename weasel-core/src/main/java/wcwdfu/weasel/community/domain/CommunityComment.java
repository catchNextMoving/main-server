package wcwdfu.weasel.community.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "community_comment")
public class CommunityComment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "post_id", nullable = false)
    private CommunityPost post;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_comment_id")
    private CommunityComment parentComment;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    private UserAccount author;

    @Column(nullable = false)
    private short depth;

    @Column(length = 2000)
    private String content;

    @Column(name = "like_count", nullable = false)
    private long likeCount;

    @Column(name = "dislike_count", nullable = false)
    private long dislikeCount;

    @Column(name = "is_deleted", nullable = false)
    private boolean deleted;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "edited_at")
    private Instant editedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected CommunityComment() {
    }

    public CommunityComment(
        CommunityPost post,
        CommunityComment parentComment,
        UserAccount author,
        short depth,
        String content
    ) {
        this.post = post;
        this.parentComment = parentComment;
        this.author = author;
        this.depth = depth;
        this.content = content;
    }

    public Long getId() { return id; }
    public CommunityPost getPost() { return post; }
    public CommunityComment getParentComment() { return parentComment; }
    public UserAccount getAuthor() { return author; }
    public short getDepth() { return depth; }
    public String getContent() { return content; }
    public long getLikeCount() { return likeCount; }
    public long getDislikeCount() { return dislikeCount; }
    public boolean isDeleted() { return deleted; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getEditedAt() { return editedAt; }

    public void updateContent(String content) {
        this.content = content;
        this.editedAt = Instant.now();
    }

    public void changeReactionCounts(CommunityReactionType previous, CommunityReactionType next) {
        if (previous == CommunityReactionType.LIKE) likeCount = Math.max(0, likeCount - 1);
        if (previous == CommunityReactionType.DISLIKE) dislikeCount = Math.max(0, dislikeCount - 1);
        if (next == CommunityReactionType.LIKE) likeCount++;
        if (next == CommunityReactionType.DISLIKE) dislikeCount++;
    }

    public void delete() {
        deleted = true;
        content = null;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() { updatedAt = Instant.now(); }
}
