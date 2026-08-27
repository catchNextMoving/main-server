package wcwdfu.weasel.community.domain;

import tools.jackson.databind.JsonNode;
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
import jakarta.persistence.Version;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "community_post")
public class CommunityPost {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CommunityCategory category;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    private UserAccount author;

    @Column(length = 160)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content_document", columnDefinition = "jsonb")
    private JsonNode contentDocument;

    @Column(name = "content_text", columnDefinition = "text")
    private String contentText;

    @Column(name = "content_schema_version")
    private Integer contentSchemaVersion;

    @Column(name = "is_pinned", nullable = false)
    private boolean pinned;

    @Column(name = "view_count", nullable = false)
    private long viewCount;

    @Column(name = "comment_count", nullable = false)
    private long commentCount;

    @Column(name = "like_count", nullable = false)
    private long likeCount;

    @Column(name = "dislike_count", nullable = false)
    private long dislikeCount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected CommunityPost() {
    }

    public CommunityPost(
        CommunityCategory category,
        UserAccount author,
        String title,
        JsonNode contentDocument,
        String contentText,
        Integer contentSchemaVersion
    ) {
        this.category = category;
        this.author = author;
        updateContent(title, contentDocument, contentText, contentSchemaVersion);
    }

    public static CommunityPost notice(UserAccount author) {
        return new CommunityPost(CommunityCategory.NOTICES, author, null, null, null, null);
    }

    public Long getId() { return id; }
    public CommunityCategory getCategory() { return category; }
    public UserAccount getAuthor() { return author; }
    public String getTitle() { return title; }
    public JsonNode getContentDocument() { return contentDocument; }
    public String getContentText() { return contentText; }
    public Integer getContentSchemaVersion() { return contentSchemaVersion; }
    public boolean isPinned() { return pinned; }
    public long getViewCount() { return viewCount; }
    public long getCommentCount() { return commentCount; }
    public long getLikeCount() { return likeCount; }
    public long getDislikeCount() { return dislikeCount; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public boolean isDeleted() { return deletedAt != null; }

    public void updateContent(
        String title,
        JsonNode contentDocument,
        String contentText,
        Integer contentSchemaVersion
    ) {
        this.title = title;
        this.contentDocument = contentDocument;
        this.contentText = contentText;
        this.contentSchemaVersion = contentSchemaVersion;
    }

    public void setPinned(boolean pinned) {
        this.pinned = pinned;
    }

    public void incrementCommentCount() { commentCount++; }
    public void decrementCommentCount() { commentCount = Math.max(0, commentCount - 1); }

    public void changeReactionCounts(CommunityReactionType previous, CommunityReactionType next) {
        if (previous == CommunityReactionType.LIKE) likeCount = Math.max(0, likeCount - 1);
        if (previous == CommunityReactionType.DISLIKE) dislikeCount = Math.max(0, dislikeCount - 1);
        if (next == CommunityReactionType.LIKE) likeCount++;
        if (next == CommunityReactionType.DISLIKE) dislikeCount++;
    }

    public void delete() {
        deletedAt = Instant.now();
        pinned = false;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
