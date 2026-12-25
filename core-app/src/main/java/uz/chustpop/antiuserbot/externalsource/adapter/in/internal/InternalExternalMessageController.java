package uz.chustpop.antiuserbot.externalsource.adapter.in.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.externalsource.application.port.in.IngestExternalMessageUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.IngestExternalMessageUseCase.IngestExternalMessageCommand;
import uz.chustpop.antiuserbot.externalsource.application.port.in.IngestExternalMessageUseCase.IngestResult;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;

@RestController
@RequestMapping("/internal/v1")
public class InternalExternalMessageController {

    private final IngestExternalMessageUseCase ingestUseCase;
    private final ManageExternalSourcesUseCase manageSourcesUseCase;
    private final MonitorWorkerHeartbeatUseCase heartbeatUseCase;

    public InternalExternalMessageController(
            IngestExternalMessageUseCase ingestUseCase,
            ManageExternalSourcesUseCase manageSourcesUseCase,
            MonitorWorkerHeartbeatUseCase heartbeatUseCase) {
        this.ingestUseCase = ingestUseCase;
        this.manageSourcesUseCase = manageSourcesUseCase;
        this.heartbeatUseCase = heartbeatUseCase;
    }

    @PostMapping("/external-messages")
    public IngestResult ingestExternalMessage(@Valid @RequestBody ExternalMessageRequest request) {
        return ingestUseCase.ingest(
                new IngestExternalMessageCommand(
                        request.sourceChatId(),
                        request.messageId(),
                        request.externalAuthorId(),
                        request.externalAuthorUsername(),
                        request.messageLink(),
                        request.rawText(),
                        request.publishedAt(),
                        request.forwardOriginUserId(),
                        request.forwardOriginChatId(),
                        Boolean.TRUE.equals(request.edited())));
    }

    @GetMapping("/external-sources/active")
    public List<ExternalSourceView> listActiveSources() {
        return manageSourcesUseCase.listActive();
    }

    @PostMapping("/monitor-worker/heartbeat")
    public void recordHeartbeat(@Valid @RequestBody WorkerHeartbeatRequest request) {
        heartbeatUseCase.recordHeartbeat(
                request.workerId(),
                request.status(),
                request.activeSourcesCount(),
                request.authState(),
                request.detail());
        if (request.unopenedSourceChatIds() != null) {
            heartbeatUseCase.recordUnopenedSources(request.unopenedSourceChatIds());
        }
    }

    public record ExternalMessageRequest(
            @NotNull Long sourceChatId,
            @NotNull Long messageId,
            Long externalAuthorId,
            String externalAuthorUsername,
            String messageLink,
            @NotBlank @Size(max = 8192) String rawText,
            @NotNull Instant publishedAt,
            Long forwardOriginUserId,
            Long forwardOriginChatId,
            Boolean edited) {}

    public record WorkerHeartbeatRequest(
            @NotBlank @Size(max = 64) String workerId,
            @NotBlank @Pattern(regexp = "STARTING|UP|DOWN|AUTH_REQUIRED|DEGRADED") String status,
            @PositiveOrZero int activeSourcesCount,
            @Size(max = 64) String authState,
            @Size(max = 500) String detail,
            List<@NotNull Long> unopenedSourceChatIds) {}
}
