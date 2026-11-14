package wcwdfu.weasel.batch.binance.infra.download

import java.nio.file.Path

@kotlin.jvm.JvmRecord
data class DownloadedBinanceFile(
    val path: Path?,
    val fileSizeBytes: Long,
    val checksum: String?,
    val checksumAlgorithm: String?
)
