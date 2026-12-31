package uz.chustpop.antiuserbot.admin.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.port.out.UserPreferenceRepository;
import uz.chustpop.antiuserbot.admin.application.usecase.AnalyticsAndReportsService;
import uz.chustpop.antiuserbot.admin.application.usecase.AnalyticsAndReportsService.AnalyticsReport;
import uz.chustpop.antiuserbot.admin.application.usecase.AnalyticsAndReportsService.DailyDigestReport;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AccessibleChat;
import uz.chustpop.antiuserbot.admin.application.usecase.DetectionFeedbackService;
import uz.chustpop.antiuserbot.admin.application.usecase.DetectionFeedbackService.FeedbackSummary;
import uz.chustpop.antiuserbot.shared.domain.BotLanguage;

/**
 * Real-data analytics charts API, 24-hour daily digest report API, and synced user language
 * preference API.
 */
@RestController
@RequestMapping("/api/v1")
public class AdminAnalyticsAndReportsController {

    private final AnalyticsAndReportsService analyticsService;
    private final DetectionFeedbackService feedbackService;
    private final ChatAccessAuthorizationService authorizationService;
    private final UserPreferenceRepository preferenceRepository;
    private final Clock clock;

    public AdminAnalyticsAndReportsController(
            AnalyticsAndReportsService analyticsService,
            DetectionFeedbackService feedbackService,
            ChatAccessAuthorizationService authorizationService,
            UserPreferenceRepository preferenceRepository,
            Clock clock) {
        this.analyticsService = analyticsService;
        this.feedbackService = feedbackService;
        this.authorizationService = authorizationService;
        this.preferenceRepository = preferenceRepository;
        this.clock = clock;
    }

    @GetMapping("/stats/analytics")
    public AnalyticsReport analytics(
            @RequestParam(required = false) UUID chatId,
            @RequestParam(defaultValue = "7") int days,
            @AuthenticationPrincipal Jwt jwt) {
        UUID scoped = resolveReadableScope(chatId, jwt);
        return analyticsService.getAnalytics(scoped, days);
    }

    @GetMapping("/reports/digest")
    public DailyDigestReport dailyDigest(
            @RequestParam(required = false) UUID chatId, @AuthenticationPrincipal Jwt jwt) {
        UUID scoped = resolveReadableScope(chatId, jwt);
        return analyticsService.getDailyDigest(scoped);
    }

    @GetMapping("/stats/feedback-summary")
    public FeedbackSummary feedbackSummary(
            @RequestParam(required = false) UUID chatId, @AuthenticationPrincipal Jwt jwt) {
        UUID scoped = resolveReadableScope(chatId, jwt);
        return feedbackService.getSummary(scoped);
    }

    @GetMapping("/preferences/language")
    public LanguagePreferenceResponse getLanguage(@AuthenticationPrincipal Jwt jwt) {
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        BotLanguage lang =
                tgId != null
                        ? preferenceRepository.findLanguage(tgId).orElse(BotLanguage.UZL)
                        : BotLanguage.UZL;
        return new LanguagePreferenceResponse(lang.code(), lang.nativeLabel());
    }

    @PutMapping("/preferences/language")
    public LanguagePreferenceResponse setLanguage(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateLanguageRequest request) {
        BotLanguage lang = BotLanguage.fromCode(request.languageCode());
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        if (tgId != null) {
            preferenceRepository.saveLanguage(tgId, lang, clock.instant());
        }
        return new LanguagePreferenceResponse(lang.code(), lang.nativeLabel());
    }

    private UUID resolveReadableScope(UUID chatId, Jwt jwt) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        if (chatId != null) {
            authorizationService.requireReadAccess(chatId, role, tgId);
            return chatId;
        }
        if (authorizationService.isGlobalRole(role)) {
            return null;
        }
        List<AccessibleChat> accessible = authorizationService.listAccessibleChats(role, tgId);
        if (accessible.isEmpty()) {
            throw new AccessDeniedException("No active chat access");
        }
        return accessible.getFirst().chat().id();
    }

    public record UpdateLanguageRequest(@NotBlank String languageCode) {}

    public record LanguagePreferenceResponse(String languageCode, String label) {}
}
