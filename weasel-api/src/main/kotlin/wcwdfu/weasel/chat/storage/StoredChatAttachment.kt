package wcwdfu.weasel.chat.storage

@kotlin.jvm.JvmRecord
data class StoredChatAttachment(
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
    val storageKeys: MutableList<String>?,
    val highQualityVariant: StoredImageVariant?
)
