package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository.UpsertMemberCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.out.TelegramMembershipClient;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;

@Service
public class MemberQueryService implements MemberQueryPort {

    private final MemberRepository memberRepository;
    private final TelegramMembershipClient membershipClient;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final Clock clock;

    public MemberQueryService(
            MemberRepository memberRepository,
            TelegramMembershipClient membershipClient,
            MonitoredGroupProvider monitoredGroupProvider,
            Clock clock) {
        this.memberRepository = memberRepository;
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
        Optional<MemberProfile> existing = memberRepository.findByTelegramUserId(telegramUserId);
        if (existing.isPresent() && existing.get().membershipStatus().isActiveInGroup()) {
            return existing.map(MemberQueryService::toSnapshot);
        }

        long groupId = monitoredGroupProvider.monitoredGroupId();
        if (groupId == 0L) {
            return Optional.empty();
        }
        Optional<MembershipStatus> remoteStatus =
                membershipClient.findMemberStatus(groupId, telegramUserId);
        if (remoteStatus.isEmpty() || !remoteStatus.get().isActiveInGroup()) {
            return Optional.empty();
        }

        MemberProfile saved =
                memberRepository.upsertMember(
                        new UpsertMemberCommand(
                                telegramUserId,
                                fallbackUsername,
                                null,
                                null,
                                null,
                                null,
                                null,
                                remoteStatus.get(),
                                clock.instant()));
        return Optional.of(toSnapshot(saved));
    }

    /** Not transactional: waits for Telegram. */
    @Override
    public boolean isLiveGroupAdmin(long telegramUserId) {
        long groupId = monitoredGroupProvider.monitoredGroupId();
        if (groupId == 0L) {
            return false;
        }
        try {
            return membershipClient
                    .findMemberStatus(groupId, telegramUserId)
                    .map(MembershipStatus::isGroupAdmin)
                    .orElse(false);
        } catch (MembershipUnavailableException ex) {
            return false;
        }
    }

    @Override
    @Transactional
    public void markMembershipStatus(UUID memberId, String newStatus) {
        memberRepository.updateStatus(
                memberId, MembershipStatus.valueOf(newStatus), clock.instant());
    }

    private static MemberSnapshot toSnapshot(MemberProfile profile) {
        return new MemberSnapshot(
                profile.id(),
                profile.telegramUserId(),
                profile.currentUsername(),
                profile.firstName(),
                profile.lastName(),
                profile.bio(),
                profile.hasProfilePhoto(),
                profile.joinedAt(),
                profile.membershipStatus().name(),
                profile.membershipStatus().isActiveInGroup(),
                profile.membershipStatus().isGroupAdmin());
    }
}
