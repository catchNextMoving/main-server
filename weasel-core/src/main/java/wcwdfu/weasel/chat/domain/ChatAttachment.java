package wcwdfu.weasel.chat.domain;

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
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "chat_attachment")
public class ChatAttachment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "message_id", nullable = false)
    private ChatMessage message;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChatAttachmentType type;

    @Column(name = "storage_provider", nullable = false, length = 30)
    private String storageProvider;

    @Column(name = "storage_key", nullable = false, columnDefinition = "text")
    private String storageKey;

    @Column(name = "original_filename", length = 255)
    private String originalFilename;

    @Column(name = "mime_type", nullable = false, length = 120)
    private String mimeType;

    @Column(name = "file_size_bytes", nullable = false)
    private long fileSizeBytes;

    @Column
    private Integer width;

    @Column
    private Integer height;

    @Column(length = 64)
    private String sha256;

    @Column(name = "metadata_json", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> metadataJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ChatAttachment() {
    }

    public ChatAttachment(
        ChatMessage message,
        ChatAttachmentType type,
        String storageProvider,
        String storageKey,
        String originalFilename,
        String mimeType,
        long fileSizeBytes,
        Integer width,
        Integer height,
        String sha256,
        Map<String, Object> metadataJson
    ) {
        this.message = message;
        this.type = type;
        this.storageProvider = storageProvider;
        this.storageKey = storageKey;
        this.originalFilename = originalFilename;
        this.mimeType = mimeType;
        this.fileSizeBytes = fileSizeBytes;
        this.width = width;
        this.height = height;
        this.sha256 = sha256;
        this.metadataJson = metadataJson;
    }

    public Long getId() {
        return id;
    }

    public ChatMessage getMessage() {
        return message;
    }

    public ChatAttachmentType getType() {
        return type;
    }

    public String getStorageProvider() {
        return storageProvider;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getMimeType() {
        return mimeType;
    }

    public long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public Integer getWidth() {
        return width;
    }

    public Integer getHeight() {
        return height;
    }

    public String getSha256() {
        return sha256;
    }

    public Map<String, Object> getMetadataJson() {
        return metadataJson;
    }

    public boolean isImageReplacementRequired() {
        return metadataJson != null && Boolean.TRUE.equals(metadataJson.get("imageReplacementRequired"));
    }

    public boolean isContentDeleted() {
        return metadataJson != null && metadataJson.get("contentDeletedAt") != null;
    }

    public void requireImageReplacement() {
        Map<String, Object> updated = new LinkedHashMap<>(metadataJson == null ? Map.of() : metadataJson);
        updated.put("imageReplacementRequired", true);
        this.metadataJson = updated;
    }

    public void markContentDeleted(Instant deletedAt) {
        Map<String, Object> updated = new LinkedHashMap<>(metadataJson == null ? Map.of() : metadataJson);
        updated.put("contentDeletedAt", deletedAt.toString());
        this.metadataJson = updated;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }
}
