package wcwdfu.weasel.chat.storage

import org.springframework.web.multipart.MultipartFile

interface ChatAttachmentStorage {
    fun storeImage(userId: Long?, file: MultipartFile?, options: ImageStorageOptions?): StoredChatAttachment

    fun load(
        storageProvider: String,
        storageKey: String,
        mimeType: String?,
        fileSizeBytes: Long
    ): StoredChatAttachmentContent

    fun delete(storageProvider: String?, storageKey: String)
}
