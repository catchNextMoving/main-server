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
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "chat_thread")
class ChatThread {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    var userAccount: UserAccount? = null
        protected set

    @Column(nullable = false, length = 120)
    var title: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ChatThreadStatus? = null
        protected set

    @Column(name = "message_count", nullable = false)
    var messageCount: Long = 0
        protected set

    @Column(name = "last_message_preview", length = 200)
    var lastMessagePreview: String? = null
        protected set

    @Column(name = "last_message_at", nullable = false)
    var lastMessageAt: Instant? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    protected constructor()

    constructor(userAccount: UserAccount?, title: String?) {
        this.userAccount = userAccount
        this.title = title
        this.status = ChatThreadStatus.ACTIVE
        this.messageCount = 0L
    }

    fun updateTitle(title: String?) { this.title = title }

    fun archive() { this.status = ChatThreadStatus.ARCHIVED }

    fun delete() { this.status = ChatThreadStatus.DELETED }

    fun recordMessage(preview: String?, messageCreatedAt: Instant?) {
        this.messageCount += 1L
        this.lastMessagePreview = preview
        this.lastMessageAt = messageCreatedAt
    }

    fun replaceLastMessagePreview(preview: String?, messageCreatedAt: Instant?) {
        this.lastMessagePreview = preview
        this.lastMessageAt = messageCreatedAt
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
        if (this.lastMessageAt == null) this.lastMessageAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
