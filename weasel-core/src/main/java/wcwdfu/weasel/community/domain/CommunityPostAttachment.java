package wcwdfu.weasel.community.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "community_post_attachment")
public class CommunityPostAttachment {
    @Id private UUID id;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "post_id") private CommunityPost post;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "uploader_id") private UserAccount uploader;
    @Column(name = "storage_provider", nullable = false, length = 30) private String storageProvider;
    @Column(name = "storage_key", nullable = false, unique = true, columnDefinition = "text") private String storageKey;
    @Column(name = "original_file_name", nullable = false, length = 255) private String originalFileName;
    @Column(name = "content_type", nullable = false, length = 120) private String contentType;
    @Column(name = "file_size_bytes", nullable = false) private long fileSizeBytes;
    @Column(name = "sort_order", nullable = false) private int sortOrder;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    protected CommunityPostAttachment() {}
    public CommunityPostAttachment(
        UUID id, UserAccount uploader, String storageProvider, String storageKey,
        String originalFileName, String contentType, long fileSizeBytes
    ) {
        this.id = id; this.uploader = uploader; this.storageProvider = storageProvider;
        this.storageKey = storageKey; this.originalFileName = originalFileName;
        this.contentType = contentType; this.fileSizeBytes = fileSizeBytes;
    }
    public UUID getId() { return id; }
    public CommunityPost getPost() { return post; }
    public UserAccount getUploader() { return uploader; }
    public String getStorageProvider() { return storageProvider; }
    public String getStorageKey() { return storageKey; }
    public String getOriginalFileName() { return originalFileName; }
    public String getContentType() { return contentType; }
    public long getFileSizeBytes() { return fileSizeBytes; }
    public int getSortOrder() { return sortOrder; }
    public Instant getCreatedAt() { return createdAt; }
    public void attachTo(CommunityPost post, int sortOrder) { this.post = post; this.sortOrder = sortOrder; }
    @PrePersist void onCreate() { createdAt = Instant.now(); }
}
