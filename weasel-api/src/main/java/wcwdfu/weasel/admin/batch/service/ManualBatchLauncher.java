package wcwdfu.weasel.admin.batch.service;

public interface ManualBatchLauncher {

    LaunchResult launch(Long requestId);

    record LaunchResult(boolean started, String mode, String message) {
    }
}
