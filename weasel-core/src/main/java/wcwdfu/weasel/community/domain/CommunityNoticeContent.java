package wcwdfu.weasel.community.domain;

import tools.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "community_notice_content")
public class CommunityNoticeContent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "post_id", nullable = false)
    private CommunityPost post;

    @Column(nullable = false, length = 10)
    private String locale;

    @Column(nullable = false, length = 160)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content_document", nullable = false, columnDefinition = "jsonb")
    private JsonNode contentDocument;

    @Column(name = "content_text", nullable = false, columnDefinition = "text")
    private String contentText;

    @Column(name = "content_schema_version", nullable = false)
    private int contentSchemaVersion;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CommunityNoticeContent() {
    }

    public CommunityNoticeContent(
        CommunityPost post,
        String locale,
        String title,
        JsonNode contentDocument,
        String contentText,
        int contentSchemaVersion
    ) {
        this.post = post;
        this.locale = locale;
        this.title = title;
        this.contentDocument = contentDocument;
        this.contentText = contentText;
        this.contentSchemaVersion = contentSchemaVersion;
    }

    public Long getId() { return id; }
    public CommunityPost getPost() { return post; }
    public String getLocale() { return locale; }
    public String getTitle() { return title; }
    public JsonNode getContentDocument() { return contentDocument; }
    public String getContentText() { return contentText; }
    public int getContentSchemaVersion() { return contentSchemaVersion; }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

}
