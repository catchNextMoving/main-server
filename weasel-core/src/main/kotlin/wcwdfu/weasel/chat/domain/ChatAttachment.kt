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
import java.time.Instant

@Entity
@Table(name = "chat_attachment")
class ChatAttachment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "message_id", nullable = false)
    var message: ChatMessage? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var type: ChatAttachmentType? = null
        protected set

    @Column(name = "storage_provider", nullable = false, length = 30)
    var storageProvider: String? = null
        protected set

    @Column(name = "storage_key", nullable = false, columnDefinition = "text")
    var storageKey: String? = null
        protected set

    @Column(name = "original_filename", length = 255)
    var originalFilename: String? = null
        protected set

    @Column(name = "mime_type", nullable = false, length = 120)
    var mimeType: String? = null
        protected set

    @Column(name = "file_size_bytes", nullable = false)
    var fileSizeBytes: Long = 0
        protected set

    @Column
    var width: Int? = null
        protected set

    @Column
    var height: Int? = null
        protected set

    @Column(length = 64)
    var sha256: String? = null
        protected set

    @Column(name = "metadata_json", columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    var metadataJson: MutableMap<String, Any?>? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        message: ChatMessage?,
        type: ChatAttachmentType?,
        storageProvider: String?,
        storageKey: String?,
        originalFilename: String?,
        mimeType: String?,
        fileSizeBytes: Long,
        width: Int?,
        height: Int?,
        sha256: String?,
        metadataJson: MutableMap<String, Any?>?
    ) {
        this.message = message
        this.type = type
        this.storageProvider = storageProvider
        this.storageKey = storageKey
        this.originalFilename = originalFilename
        this.mimeType = mimeType
        this.fileSizeBytes = fileSizeBytes
        this.width = width
        this.height = height
        this.sha256 = sha256
        this.metadataJson = metadataJson
    }

    val isImageReplacementRequired: Boolean
        get() = metadataJson != null && true == metadataJson!!.get("imageReplacementRequired")

    val isContentDeleted: Boolean
        get() = metadataJson != null && metadataJson!!.get("contentDeletedAt") != null

    fun requireImageReplacement() {
        val updated: MutableMap<String, Any?> =
            LinkedHashMap<String, Any?>(if (metadataJson == null) java.util.Map.of<String, Any?>() else metadataJson)
        updated.put("imageReplacementRequired", true)
        this.metadataJson = updated
    }

    fun markContentDeleted(deletedAt: Instant) {
        val updated: MutableMap<String, Any?> =
            LinkedHashMap<String, Any?>(if (metadataJson == null) java.util.Map.of<String, Any?>() else metadataJson)
        updated.put("contentDeletedAt", deletedAt.toString())
        this.metadataJson = updated
    }

    @PrePersist
    fun onCreate() { this.createdAt = Instant.now() }
}
