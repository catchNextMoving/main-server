package wcwdfu.weasel.chat.domain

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
import jakarta.persistence.Table

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "chat_message")
class ChatMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "thread_id", nullable = false)
    var thread: ChatThread? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    var userAccount: UserAccount? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var role: ChatMessageRole? = null
        protected set

    @Column(nullable = false, columnDefinition = "text")
    var content: String? = null
        protected set

    @Column(name = "content_json", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    var contentJson: MutableMap<String, Any?>? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        thread: ChatThread?,
        userAccount: UserAccount?,
        role: ChatMessageRole?,
        content: String?,
        contentJson: MutableMap<String, Any?>?
    ) {
        this.thread = thread
        this.userAccount = userAccount
        this.role = role
        this.content = content
        this.contentJson = contentJson
    }

    fun replaceContent(content: String?, contentJson: MutableMap<String, Any?>?) {
        this.content = content
        this.contentJson = contentJson
    }

    @PrePersist
    fun onCreate() { this.createdAt = Instant.now() }
}
