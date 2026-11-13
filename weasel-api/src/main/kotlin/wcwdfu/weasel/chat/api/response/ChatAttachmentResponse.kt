package wcwdfu.weasel.chat.api.response

@kotlin.jvm.JvmRecord
data class ChatAttachmentResponse(
    val id: Long?,
    val type: String?,
    val storageProvider: String?,
    val storageKey: String?,
    val originalFilename: String?,
    val mimeType: String?,
    val fileSizeBytes: Long,
    val width: Int?,
    val height: Int?,
    val sha256: String?,
    val metadataJson: MutableMap<String, Any?>?,
    val contentUrl: String?,
    val createdAt: Long
)
