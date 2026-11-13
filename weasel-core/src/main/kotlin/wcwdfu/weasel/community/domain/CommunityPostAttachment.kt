package wcwdfu.weasel.community.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.Table
import java.util.UUID

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.*

@Entity
@Table(name = "community_post_attachment")
class CommunityPostAttachment {
    @Id
    var id: UUID? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "post_id")
    var post: CommunityPost? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "uploader_id")
    var uploader: UserAccount? = null
        protected set

    @Column(name = "storage_provider", nullable = false, length = 30)
    var storageProvider: String? = null
        protected set

    @Column(name = "storage_key", nullable = false, unique = true, columnDefinition = "text")
    var storageKey: String? = null
        protected set

    @Column(name = "original_file_name", nullable = false, length = 255)
    var originalFileName: String? = null
        protected set

    @Column(name = "content_type", nullable = false, length = 120)
    var contentType: String? = null
        protected set

    @Column(name = "file_size_bytes", nullable = false)
    var fileSizeBytes: Long = 0
        protected set

    @Column(name = "sort_order", nullable = false)
    var sortOrder: Int = 0
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    protected constructor()
    constructor(
        id: UUID?, uploader: UserAccount?, storageProvider: String?, storageKey: String?,
        originalFileName: String?, contentType: String?, fileSizeBytes: Long
    ) {
        this.id = id
        this.uploader = uploader
        this.storageProvider = storageProvider
        this.storageKey = storageKey
        this.originalFileName = originalFileName
        this.contentType = contentType
        this.fileSizeBytes = fileSizeBytes
    }

    fun attachTo(post: CommunityPost?, sortOrder: Int) {
        this.post = post
        this.sortOrder = sortOrder
    }

    @PrePersist
    fun onCreate() { createdAt = Instant.now() }
}
