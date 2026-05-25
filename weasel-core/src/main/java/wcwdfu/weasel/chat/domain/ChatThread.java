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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "chat_thread")
public class ChatThread {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount userAccount;

    @Column(nullable = false, length = 120)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChatThreadStatus status;

    @Column(name = "message_count", nullable = false)
    private long messageCount;

    @Column(name = "last_message_preview", length = 200)
    private String lastMessagePreview;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChatThread() {
    }

    public ChatThread(UserAccount userAccount, String title) {
        this.userAccount = userAccount;
        this.title = title;
        this.status = ChatThreadStatus.ACTIVE;
        this.messageCount = 0L;
    }

    public Long getId() {
        return id;
    }

    public UserAccount getUserAccount() {
        return userAccount;
    }

    public String getTitle() {
        return title;
    }

    public ChatThreadStatus getStatus() {
        return status;
    }

    public long getMessageCount() {
        return messageCount;
    }

    public String getLastMessagePreview() {
        return lastMessagePreview;
    }

    public Instant getLastMessageAt() {
        return lastMessageAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void updateTitle(String title) {
        this.title = title;
    }

    public void archive() {
        this.status = ChatThreadStatus.ARCHIVED;
    }

    public void delete() {
        this.status = ChatThreadStatus.DELETED;
    }

    public void recordMessage(String preview, Instant messageCreatedAt) {
        this.messageCount += 1L;
        this.lastMessagePreview = preview;
        this.lastMessageAt = messageCreatedAt;
    }

    public void replaceLastMessagePreview(String preview, Instant messageCreatedAt) {
        this.lastMessagePreview = preview;
        this.lastMessageAt = messageCreatedAt;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.lastMessageAt == null) {
            this.lastMessageAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
