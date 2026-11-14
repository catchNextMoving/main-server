package wcwdfu.weasel.chat.storage

import org.springframework.core.io.Resource

@kotlin.jvm.JvmRecord
data class StoredChatAttachmentContent(
    val resource: Resource?,
    val mimeType: String?,
    val fileSizeBytes: Long
)
