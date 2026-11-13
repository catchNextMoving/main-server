package wcwdfu.weasel.chat.storage

@kotlin.jvm.JvmRecord
data class StoredImageVariant(
    val storageProvider: String?,
    val storageKey: String?,
    val filename: String?,
    val mimeType: String?,
    val fileSizeBytes: Long,
    val width: Int?,
    val height: Int?,
    val sha256: String?
)
