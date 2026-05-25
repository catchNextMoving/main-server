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
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "chat_message")
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "thread_id", nullable = false)
    private ChatThread thread;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private UserAccount userAccount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChatMessageRole role;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "content_json", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> contentJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ChatMessage() {
    }

    public ChatMessage(
        ChatThread thread,
        UserAccount userAccount,
        ChatMessageRole role,
        String content,
        Map<String, Object> contentJson
    ) {
        this.thread = thread;
        this.userAccount = userAccount;
        this.role = role;
        this.content = content;
        this.contentJson = contentJson;
    }

    public Long getId() {
        return id;
    }

    public ChatThread getThread() {
        return thread;
    }

    public UserAccount getUserAccount() {
        return userAccount;
    }

    public ChatMessageRole getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public Map<String, Object> getContentJson() {
        return contentJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void replaceContent(String content, Map<String, Object> contentJson) {
        this.content = content;
        this.contentJson = contentJson;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }
}
