package wcwdfu.weasel.community.domain

import kotlin.math.min
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import jakarta.persistence.Version

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "community_attachment_deletion_task")
class CommunityAttachmentDeletionTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(name = "storage_provider", nullable = false, length = 30)
    var storageProvider: String? = null
        protected set

    @Column(name = "storage_key", nullable = false, unique = true, columnDefinition = "text")
    var storageKey: String? = null
        protected set

    @Column(nullable = false)
    var attempts: Int = 0
        protected set

    @Column(name = "next_attempt_at", nullable = false)
    var nextAttemptAt: Instant? = null
        protected set

    @Column(name = "last_error", columnDefinition = "text")
    var lastError: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: CommunityAttachmentDeletionTaskStatus? = null
        protected set

    @Column(name = "dead_at")
    var deadAt: Instant? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    @Version
    @Column(nullable = false)
    private var version: Long = 0

    protected constructor()

    constructor(storageProvider: String?, storageKey: String?) {
        this.storageProvider = storageProvider
        this.storageKey = storageKey
        this.nextAttemptAt = Instant.now()
        this.status = CommunityAttachmentDeletionTaskStatus.PENDING
    }

    fun markFailure(error: String?, failedAt: Instant?, retryAt: Instant?, maxAttempts: Int): Boolean {
        attempts++
        lastError = if (error == null) "unknown storage deletion error" else error.substring(0, min(error.length, 2000))
        if (attempts >= maxAttempts) {
            status = CommunityAttachmentDeletionTaskStatus.DEAD
            deadAt = failedAt
            nextAttemptAt = failedAt
            return false
        }
        nextAttemptAt = retryAt
        return true
    }

    val isPending: Boolean
        get() = status == CommunityAttachmentDeletionTaskStatus.PENDING

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        createdAt = now
        updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { updatedAt = Instant.now() }
}
