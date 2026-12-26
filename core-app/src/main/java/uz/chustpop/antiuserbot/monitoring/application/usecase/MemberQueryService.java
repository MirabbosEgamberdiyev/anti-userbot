package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberNoteRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository.UpsertMemberCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.out.TelegramMembershipClient;
import uz.chustpop.antiuserbot.monitoring.domain.MemberNote;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class MemberQueryService implements MemberQueryPort, MemberDirectoryQueryPort {

    private final MemberRepository memberRepository;
    private final MemberNoteRepository memberNoteRepository;
    private final TelegramMembershipClient membershipClient;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final Clock clock;

    public MemberQueryService(
            MemberRepository memberRepository,
            MemberNoteRepository memberNoteRepository,
            TelegramMembershipClient membershipClient,
            MonitoredGroupProvider monitoredGroupProvider,
            Clock clock) {
        this.memberRepository = memberRepository;
        this.memberNoteRepository = memberNoteRepository;
        this.membershipClient = membershipClient;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MemberSnapshot> findByTelegramUserId(long telegramUserId) {
        return memberRepository
                .findByTelegramUserId(telegramUserId)
                .map(MemberQueryService::toSnapshot);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MemberSnapshot> findByChatAndTelegramUserId(
            UUID monitoredChatId, long telegramUserId) {
        return memberRepository
                .findByChatAndTelegramUserId(monitoredChatId, telegramUserId)
                .map(MemberQueryService::toSnapshot);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MemberSnapshot> findByUsername(String username) {
        return memberRepository.findByUsername(username).map(MemberQueryService::toSnapshot);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MemberSnapshot> findById(UUID memberId) {
        return memberRepository.findById(memberId).map(MemberQueryService::toSnapshot);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findPreviousUsernames(UUID memberId) {
        return memberRepository.findUsernameHistory(memberId);
    }

    @Override
    @Transactional(readOnly = true)
    public long countRecentJoinersSince(Instant since) {
        return memberRepository.countJoinersSince(since);
    }

    /** Not transactional: waits for Telegram. */
    @Override
    public Optional<MemberSnapshot> checkAndSyncGroupMembership(
            long telegramUserId, String fallbackUsername) {
        long groupId = monitoredGroupProvider.monitoredGroupId();
        UUID chatId = monitoredGroupProvider.primaryMonitoredChatId().orElse(null);
        return checkAndSyncGroupMembership(chatId, groupId, telegramUserId, fallbackUsername);
    }

    /** Not transactional: waits for Telegram. */
    @Override
    public Optional<MemberSnapshot> checkAndSyncGroupMembership(
            UUID monitoredChatId,
            long groupTelegramChatId,
            long telegramUserId,
            String fallbackUsername) {
        Optional<MemberProfile> existing =
                monitoredChatId != null
                        ? memberRepository.findByChatAndTelegramUserId(
                                monitoredChatId, telegramUserId)
                        : memberRepository.findByTelegramUserId(telegramUserId);
        if (existing.isPresent() && existing.get().membershipStatus().isActiveInGroup()) {
            return existing.map(MemberQueryService::toSnapshot);
        }

        if (groupTelegramChatId == 0L) {
            return Optional.empty();
        }
        Optional<MembershipStatus> remoteStatus =
                membershipClient.findMemberStatus(groupTelegramChatId, telegramUserId);
        if (remoteStatus.isEmpty() || !remoteStatus.get().isActiveInGroup()) {
            return Optional.empty();
        }

        MemberProfile saved =
                memberRepository.upsertMember(
                        new UpsertMemberCommand(
                                monitoredChatId,
                                telegramUserId,
                                fallbackUsername,
                                null,
                                null,
                                null,
                                null,
                                null,
                                remoteStatus.get(),
                                clock.instant(),
                                false,
                                false,
                                false));
        return Optional.of(toSnapshot(saved));
    }

    /** Not transactional: waits for Telegram. */
    @Override
    public boolean isLiveGroupAdmin(long telegramUserId) {
        return isLiveGroupAdmin(monitoredGroupProvider.monitoredGroupId(), telegramUserId);
    }

    /** Not transactional: waits for Telegram. */
    @Override
    public boolean isLiveGroupAdmin(long groupTelegramChatId, long telegramUserId) {
        if (groupTelegramChatId == 0L) {
            return false;
        }
        return membershipClient
                .findMemberStatus(groupTelegramChatId, telegramUserId)
                .map(MembershipStatus::isGroupAdmin)
                .orElse(false);
    }

    @Override
    @Transactional
    public void markMembershipStatus(UUID memberId, String newStatus) {
        memberRepository.updateStatus(
                memberId, MembershipStatus.valueOf(newStatus), clock.instant());
    }

    @Override
    @Transactional
    public void markMutedStatus(UUID memberId, String newStatus, Instant mutedUntil) {
        memberRepository.updateMutedStatus(
                memberId, MembershipStatus.valueOf(newStatus), mutedUntil, clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public ChatMemberPage listMembers(MemberDirectoryFilter filter) {
        return memberRepository.listChatMembers(filter, clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public ChatMemberStats getMemberStats(UUID monitoredChatId) {
        return memberRepository.computeChatMemberStats(monitoredChatId, clock.instant());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ChatMemberSummary> findMemberInChat(UUID monitoredChatId, long telegramUserId) {
        return memberRepository.findChatMemberSummary(monitoredChatId, telegramUserId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MemberNote> listNotes(UUID monitoredChatId, UUID memberId, int limit) {
        return memberNoteRepository.findByChatAndMember(monitoredChatId, memberId, limit);
    }

    @Override
    @Transactional
    public MemberNote addNote(
            UUID monitoredChatId,
            long telegramUserId,
            Long authorTelegramId,
            String authorDisplayName,
            String noteText) {
        if (noteText == null || noteText.isBlank() || noteText.trim().length() > 500) {
            throw new IllegalArgumentException("Note text must be between 1 and 500 characters");
        }
        MemberProfile member =
                memberRepository
                        .findByChatAndTelegramUserId(monitoredChatId, telegramUserId)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "Member not found in chat for telegramUserId="
                                                        + telegramUserId));
        return memberNoteRepository.insert(
                UuidV7.generate(clock),
                monitoredChatId,
                member.id(),
                authorTelegramId,
                authorDisplayName != null && !authorDisplayName.isBlank()
                        ? authorDisplayName
                        : "Admin",
                noteText.trim(),
                clock.instant());
    }

    private static MemberSnapshot toSnapshot(MemberProfile profile) {
        return new MemberSnapshot(
                profile.id(),
                profile.monitoredChatId(),
                profile.telegramUserId(),
                profile.currentUsername(),
                profile.firstName(),
                profile.lastName(),
                profile.bio(),
                profile.hasProfilePhoto(),
                profile.joinedAt(),
                profile.membershipStatus().name(),
                profile.membershipStatus().isActiveInGroup(),
                profile.membershipStatus().isGroupAdmin(),
                profile.messageCount(),
                profile.mutedUntil(),
                profile.lastSeenAt());
    }
}
