package wcwdfu.weasel.chat.storage;

public record ImageStorageOptions(
    boolean createHighQualityVariant
) {

    private static final ImageStorageOptions STANDARD = new ImageStorageOptions(false);
    private static final ImageStorageOptions WITH_HIGH_QUALITY_VARIANT = new ImageStorageOptions(true);

    public static ImageStorageOptions standard() {
        return STANDARD;
    }

    public static ImageStorageOptions withHighQualityVariant() {
        return WITH_HIGH_QUALITY_VARIANT;
    }
}
