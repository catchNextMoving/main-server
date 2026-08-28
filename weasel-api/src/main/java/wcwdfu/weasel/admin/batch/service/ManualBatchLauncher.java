package wcwdfu.weasel.admin.batch.service;

public interface ManualBatchLauncher {

    String mode();

    LaunchResult launch(Long requestId);

    record LaunchResult(boolean started, String mode, String message) {
    }
}
