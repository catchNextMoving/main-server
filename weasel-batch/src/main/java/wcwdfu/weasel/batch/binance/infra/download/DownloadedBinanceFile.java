package wcwdfu.weasel.batch.binance.infra.download;

import java.nio.file.Path;

public record DownloadedBinanceFile(
    Path path,
    long fileSizeBytes,
    String checksum,
    String checksumAlgorithm
) {
}
