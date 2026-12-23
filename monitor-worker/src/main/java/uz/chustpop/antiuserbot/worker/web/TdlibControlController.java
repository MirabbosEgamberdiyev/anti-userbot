package uz.chustpop.antiuserbot.worker.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.worker.tdlib.TdlibAuthCoordinator;
import uz.chustpop.antiuserbot.worker.tdlib.TdlibAuthCoordinator.AuthSubmissionResult;
import uz.chustpop.antiuserbot.worker.tdlib.TdlibAuthCoordinator.WorkerAuthStatus;

@RestController
@RequestMapping("/internal/v1/tdlib")
public class TdlibControlController {

    private final TdlibAuthCoordinator coordinator;

    public TdlibControlController(TdlibAuthCoordinator coordinator) {
        this.coordinator = coordinator;
    }

    @GetMapping("/status")
    public WorkerAuthStatus status() {
        return coordinator.currentStatus();
    }

    @PostMapping("/auth/code")
    public AuthSubmissionResult submitCode(@Valid @RequestBody CodeRequest request) {
        return coordinator.submitCode(request.code());
    }

    @PostMapping("/auth/password")
    public AuthSubmissionResult submitPassword(@Valid @RequestBody PasswordRequest request) {
        return coordinator.submitPassword(request.password());
    }

    public record CodeRequest(@NotBlank String code) {}

    public record PasswordRequest(@NotBlank String password) {}
}
