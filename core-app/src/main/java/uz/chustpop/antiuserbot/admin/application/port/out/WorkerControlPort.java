package uz.chustpop.antiuserbot.admin.application.port.out;

import java.util.Optional;

public interface WorkerControlPort {

    boolean isConfigured();

    Optional<WorkerControlStatus> fetchStatus();

    AuthRelayResult submitCode(String code);

    AuthRelayResult submitPassword(String password);

    record WorkerControlStatus(
            String status,
            String authState,
            String detail,
            int activeSourcesCount,
            boolean awaitingCode,
            boolean awaitingPassword) {}

    record AuthRelayResult(boolean accepted, String message) {}
}
