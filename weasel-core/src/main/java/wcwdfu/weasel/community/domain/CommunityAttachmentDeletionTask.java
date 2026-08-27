package wcwdfu.weasel.community.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "community_attachment_deletion_task")
public class CommunityAttachmentDeletionTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "storage_provider", nullable = false, length = 30)
    private String storageProvider;

    @Column(name = "storage_key", nullable = false, unique = true, columnDefinition = "text")
    private String storageKey;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CommunityAttachmentDeletionTaskStatus status;

    @Column(name = "dead_at")
    private Instant deadAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private long version;

    protected CommunityAttachmentDeletionTask() {
    }

    public CommunityAttachmentDeletionTask(String storageProvider, String storageKey) {
        this.storageProvider = storageProvider;
        this.storageKey = storageKey;
        this.nextAttemptAt = Instant.now();
        this.status = CommunityAttachmentDeletionTaskStatus.PENDING;
    }

    public Long getId() { return id; }
    public String getStorageProvider() { return storageProvider; }
    public String getStorageKey() { return storageKey; }
    public int getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public String getLastError() { return lastError; }
    public CommunityAttachmentDeletionTaskStatus getStatus() { return status; }
    public Instant getDeadAt() { return deadAt; }

    public boolean markFailure(String error, Instant failedAt, Instant retryAt, int maxAttempts) {
        attempts++;
        lastError = error == null ? "unknown storage deletion error" : error.substring(0, Math.min(error.length(), 2000));
        if (attempts >= maxAttempts) {
            status = CommunityAttachmentDeletionTaskStatus.DEAD;
            deadAt = failedAt;
            nextAttemptAt = failedAt;
            return false;
        }
        nextAttemptAt = retryAt;
        return true;
    }

    public boolean isPending() { return status == CommunityAttachmentDeletionTaskStatus.PENDING; }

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
