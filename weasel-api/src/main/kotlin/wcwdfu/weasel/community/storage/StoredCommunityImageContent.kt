package wcwdfu.weasel.community.storage

import org.springframework.core.io.Resource

@kotlin.jvm.JvmRecord
data class StoredCommunityImageContent(val resource: Resource?, val contentType: String?, val fileSizeBytes: Long)
