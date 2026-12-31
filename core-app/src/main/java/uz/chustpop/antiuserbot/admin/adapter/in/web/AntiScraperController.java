package uz.chustpop.antiuserbot.admin.adapter.in.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import uz.chustpop.antiuserbot.admin.adapter.in.security.JwtPrincipalClaims;
import uz.chustpop.antiuserbot.admin.application.usecase.AntiScraperService;
import uz.chustpop.antiuserbot.admin.application.usecase.AntiScraperService.InspectAdResult;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService;
import uz.chustpop.antiuserbot.admin.application.usecase.ChatAccessAuthorizationService.AuthorizedChat;
import uz.chustpop.antiuserbot.admin.domain.CanaryTrap;
import uz.chustpop.antiuserbot.admin.domain.LeakSuspectSummary;
import uz.chustpop.antiuserbot.admin.domain.ScraperWatchlistPattern;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort.CrossGroupSilentMemberRow;
import uz.chustpop.antiuserbot.monitoring.application.port.in.AntiScraperLookupPort.SilentJoinerRow;

/**
 * Tenant-scoped Anti-Scraper REST API (canary traps, wrapped order-card inspection, leak-window
 * suspect candidates, competitor bot watchlist, and OWNER-only cross-group silent intersection).
 */
@RestController
@RequestMapping("/api/v1")
public class AntiScraperController {

    private final ChatAccessAuthorizationService authorizationService;
    private final AntiScraperService antiScraperService;

    public AntiScraperController(
            ChatAccessAuthorizationService authorizationService,
            AntiScraperService antiScraperService) {
        this.authorizationService = authorizationService;
        this.antiScraperService = antiScraperService;
    }

    @PostMapping("/chats/{chatId}/anti-scraper/inspect")
    public InspectAdResponse inspectCard(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @Valid @RequestBody InspectAdRequest request) {
        AuthorizedChat auth = requireWrite(jwt, chatId);
        long actorId = actorTelegramId(jwt);
        InspectAdResult result =
                antiScraperService.inspectSuspectedAd(
                        auth.chat().id(), request.text(), actorId, auth.effectiveRole());
        return new InspectAdResponse(
                result.matched(),
                result.matchReason(),
                result.similarityPercent(),
                result.canaryCode(),
                result.originalTelegramMessageId(),
                result.originalAuthorTelegramId(),
                result.originalAuthorUsername(),
                result.originalAuthorDisplayName(),
                result.originalSentAt(),
                result.delaySeconds(),
                result.parsedCard().cardDetected(),
                result.parsedCard().sourceBacklinkChat(),
                result.parsedCard().sourceBacklinkMessageId(),
                result.parsedCard().extractedSenderTelegramId(),
                result.parsedCard().extractedSourceTitle(),
                result.summaryUz(),
                result.silentJoinersAtLeak());
    }

    @GetMapping("/chats/{chatId}/anti-scraper/canaries")
    public List<CanaryTrap> listCanaries(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @RequestParam(defaultValue = "50") int limit) {
        AuthorizedChat auth = requireRead(jwt, chatId);
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return antiScraperService.listCanaryTraps(auth.chat().id(), safeLimit);
    }

    @PostMapping("/chats/{chatId}/anti-scraper/canaries")
    public ResponseEntity<CanaryTrap> createCanary(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @Valid @RequestBody CreateCanaryRequest request) {
        AuthorizedChat auth = requireWrite(jwt, chatId);
        CanaryTrap created =
                antiScraperService.createCanaryTrap(
                        auth.chat().id(),
                        request.messageText(),
                        request.phoneNumber(),
                        request.notes(),
                        actorTelegramId(jwt),
                        auth.effectiveRole());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/chats/{chatId}/anti-scraper/canaries/{canaryId}/expire")
    public ResponseEntity<Void> expireCanary(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @PathVariable UUID canaryId) {
        AuthorizedChat auth = requireWrite(jwt, chatId);
        boolean ok =
                antiScraperService.expireCanaryTrap(
                        auth.chat().id(), canaryId, actorTelegramId(jwt), auth.effectiveRole());
        return ok ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    @GetMapping("/chats/{chatId}/anti-scraper/suspects")
    public SuspectListResponse listLeakSuspects(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @RequestParam(defaultValue = "1") int minHits,
            @RequestParam(defaultValue = "50") int limit) {
        AuthorizedChat auth = requireRead(jwt, chatId);
        int safeMinHits = Math.max(1, Math.min(minHits, 50));
        int safeLimit = Math.max(1, Math.min(limit, 200));
        List<LeakSuspectSummary> items =
                antiScraperService.findSuspectCandidates(auth.chat().id(), safeMinHits, safeLimit);
        return new SuspectListResponse(
                items,
                "Bu ro‘yxat bevosita isbot emas: tasdiqlangan e’lon sizishi paytida yaqinda kirgan va deyarli yozmagan akkauntlar tekshiruv uchun ko‘rsatilmoqda.");
    }

    @GetMapping("/chats/{chatId}/anti-scraper/watchlist")
    public List<ScraperWatchlistPattern> listWatchlist(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID chatId) {
        AuthorizedChat auth = requireRead(jwt, chatId);
        return antiScraperService.listWatchlist(auth.chat().id());
    }

    @PostMapping("/chats/{chatId}/anti-scraper/watchlist")
    public ResponseEntity<ScraperWatchlistPattern> addWatchlist(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @Valid @RequestBody CreateWatchlistRequest request) {
        AuthorizedChat auth = requireWrite(jwt, chatId);
        UUID scopeChatId =
                Boolean.TRUE.equals(request.global()) && "OWNER".equals(auth.effectiveRole())
                        ? null
                        : auth.chat().id();
        ScraperWatchlistPattern created =
                antiScraperService.addWatchlistPattern(
                        scopeChatId,
                        request.patternType(),
                        request.patternValue(),
                        request.label(),
                        request.severity(),
                        actorTelegramId(jwt),
                        auth.effectiveRole());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PatchMapping("/chats/{chatId}/anti-scraper/watchlist/{patternId}")
    public ResponseEntity<Void> toggleWatchlist(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @PathVariable UUID patternId,
            @RequestBody ToggleWatchlistRequest request) {
        AuthorizedChat auth = requireWrite(jwt, chatId);
        UUID scopedChat = "OWNER".equals(auth.effectiveRole()) ? null : auth.chat().id();
        boolean ok =
                antiScraperService.toggleWatchlistPattern(
                        patternId,
                        scopedChat,
                        Boolean.TRUE.equals(request.active()),
                        actorTelegramId(jwt),
                        auth.effectiveRole());
        return ok ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    @DeleteMapping("/chats/{chatId}/anti-scraper/watchlist/{patternId}")
    public ResponseEntity<Void> deleteWatchlist(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID chatId,
            @PathVariable UUID patternId) {
        AuthorizedChat auth = requireWrite(jwt, chatId);
        UUID scopedChat = "OWNER".equals(auth.effectiveRole()) ? null : auth.chat().id();
        boolean ok =
                antiScraperService.deleteWatchlistPattern(
                        patternId, scopedChat, actorTelegramId(jwt), auth.effectiveRole());
        return ok ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    @GetMapping("/owner/cross-group-suspects")
    public CrossGroupSuspectResponse crossGroupSuspects(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam String chatIds,
            @RequestParam(defaultValue = "50") int limit) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        if (!"OWNER".equalsIgnoreCase(role)) {
            throw new AccessDeniedException(
                    "Bu bo‘lim faqat platforma egasi uchun ruxsat etilgan.");
        }
        List<UUID> parsed = new ArrayList<>();
        for (String part : chatIds.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                UUID id = UUID.fromString(trimmed);
                if (!parsed.contains(id)) {
                    parsed.add(id);
                }
                if (parsed.size() > 20) {
                    throw new IllegalArgumentException(
                            "Kesishma tahlili uchun bir vaqtda ko‘pi bilan 20 ta guruh tanlanishi mumkin.");
                }
            }
        }
        if (parsed.size() < 2) {
            throw new IllegalArgumentException(
                    "Kesishma tahlili uchun kamida 2 ta guruh tanlanishi kerak.");
        }
        int safeLimit = Math.max(1, Math.min(limit, 200));
        List<CrossGroupSilentMemberRow> items =
                antiScraperService.findCrossGroupSuspects(parsed, safeLimit);
        return new CrossGroupSuspectResponse(
                items,
                "Tanlangan guruhlarning kamida 2 tasida bir vaqtning o‘zida jim o‘tirgan (0 xabar) akkauntlar. Bu bevosita isbot emas, tekshiruv uchun nomzodlar.");
    }

    private AuthorizedChat requireRead(Jwt jwt, UUID chatId) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        return authorizationService.requireReadAccess(chatId, role, tgId);
    }

    private AuthorizedChat requireWrite(Jwt jwt, UUID chatId) {
        String role = JwtPrincipalClaims.highestRole(jwt, "VIEWER");
        Long tgId = JwtPrincipalClaims.telegramUserId(jwt);
        return authorizationService.requireWriteAccess(chatId, role, tgId);
    }

    private static long actorTelegramId(Jwt jwt) {
        Long id = JwtPrincipalClaims.telegramUserId(jwt);
        return id != null ? id : 0L;
    }

    public record InspectAdRequest(@NotBlank @Size(max = 4000) String text) {}

    public record InspectAdResponse(
            boolean matched,
            String matchReason,
            int similarityPercent,
            String canaryCode,
            Long originalTelegramMessageId,
            Long originalAuthorTelegramId,
            String originalAuthorUsername,
            String originalAuthorDisplayName,
            Instant originalSentAt,
            long delaySeconds,
            boolean cardDetected,
            String backlinkChat,
            Long backlinkMessageId,
            Long extractedSenderTelegramId,
            String extractedSourceTitle,
            String summaryUz,
            List<SilentJoinerRow> silentJoinersAtLeak) {}

    public record CreateCanaryRequest(
            @Size(max = 500) String messageText,
            @Size(max = 32) String phoneNumber,
            @Size(max = 300) String notes) {}

    public record CreateWatchlistRequest(
            @NotBlank String patternType,
            @NotBlank @Size(min = 3, max = 120) String patternValue,
            @Size(max = 120) String label,
            String severity,
            Boolean global) {}

    public record ToggleWatchlistRequest(Boolean active) {}

    public record SuspectListResponse(List<LeakSuspectSummary> items, String disclaimer) {}

    public record CrossGroupSuspectResponse(
            List<CrossGroupSilentMemberRow> items, String disclaimer) {}
}
