package uz.chustpop.antiuserbot.admin.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase;
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase.VersionedDetectionSettings;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;

@RestController
@RequestMapping("/api/v1/settings/detection")
public class AdminSettingsController {

    private final ManageDetectionSettingsUseCase settingsUseCase;
    private final RecordAdminActionUseCase auditUseCase;

    public AdminSettingsController(
            ManageDetectionSettingsUseCase settingsUseCase, RecordAdminActionUseCase auditUseCase) {
        this.settingsUseCase = settingsUseCase;
        this.auditUseCase = auditUseCase;
    }

    @GetMapping
    public ResponseEntity<VersionedDetectionSettings> getSettings() {
        VersionedDetectionSettings current = settingsUseCase.getSettings();
        return ResponseEntity.ok().eTag("\"" + current.version() + "\"").body(current);
    }

    @PutMapping
    public ResponseEntity<VersionedDetectionSettings> updateSettings(
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateDetectionSettingsRequest request) {
        DetectionThresholds before = settingsUseCase.getSettings().settings();
        VersionedDetectionSettings updated =
                settingsUseCase.updateSettings(
                        new DetectionThresholds(
                                request.simhashMinSimilarity(),
                                request.matchWindowHours(),
                                request.a2MaxDelaySeconds(),
                                request.a2MinCountIn24h(),
                                request.b1JoinWindowMinutes(),
                                request.b1MinWaveSize(),
                                request.c2RecentJoinHours()),
                        IfMatchParser.parse(ifMatch));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("version", updated.version());
        details.put("before", before);
        details.put("after", updated.settings());
        auditUseCase.record(
                new AdminAction(
                        JwtPrincipalClaims.telegramUserId(jwt),
                        JwtPrincipalClaims.actorName(jwt, "api-admin"),
                        JwtPrincipalClaims.highestRole(jwt, "VIEWER"),
                        "SETTINGS_UPDATED",
                        null,
                        details));
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").body(updated);
    }

    public record UpdateDetectionSettingsRequest(
            @DecimalMin("0.50") @DecimalMax("1.00") double simhashMinSimilarity,
            @Positive int matchWindowHours,
            @Positive long a2MaxDelaySeconds,
            @Positive int a2MinCountIn24h,
            @Positive int b1JoinWindowMinutes,
            @Positive int b1MinWaveSize,
            @Positive int c2RecentJoinHours) {}
}
