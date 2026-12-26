package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;

class InMemoryMemberRepository implements MemberRepository {

    private final Map<Long, MemberProfile> byTelegramId = new ConcurrentHashMap<>();
    private final Map<UUID, List<String>> usernameHistory = new ConcurrentHashMap<>();

    @Override
    public MemberProfile upsertMember(UpsertMemberCommand cmd) {
        MemberProfile existing = byTelegramId.get(cmd.telegramUserId());
        UUID id = existing != null ? existing.id() : UUID.randomUUID();
        String prevUsername = existing != null ? existing.currentUsername() : null;
        String nextUsername = cmd.username() != null ? cmd.username() : prevUsername;
        MembershipStatus nextStatus =
                cmd.statusIfKnown() != null && cmd.statusIfKnown() != MembershipStatus.UNKNOWN
                        ? cmd.statusIfKnown()
                        : (existing != null
                                ? existing.membershipStatus()
                                : MembershipStatus.UNKNOWN);

        MemberProfile profile =
                new MemberProfile(
                        id,
                        cmd.telegramUserId(),
                        nextUsername,
                        cmd.firstName() != null
                                ? cmd.firstName()
                                : (existing != null ? existing.firstName() : null),
                        cmd.lastName() != null
                                ? cmd.lastName()
                                : (existing != null ? existing.lastName() : null),
                        cmd.bio() != null ? cmd.bio() : (existing != null ? existing.bio() : null),
                        cmd.hasProfilePhoto() != null
                                ? cmd.hasProfilePhoto()
                                : (existing != null ? existing.hasProfilePhoto() : null),
                        existing != null && existing.joinedAt() != null
                                ? existing.joinedAt()
                                : cmd.joinedAt(),
                        nextStatus,
                        existing != null ? existing.firstSeenAt() : cmd.seenAt(),
                        cmd.seenAt());
        byTelegramId.put(cmd.telegramUserId(), profile);

        if (cmd.username() != null && !Objects.equals(prevUsername, cmd.username())) {
            usernameHistory.computeIfAbsent(id, k -> new ArrayList<>()).add(cmd.username());
        }
        return profile;
    }

    @Override
    public Optional<MemberProfile> findByTelegramUserId(long telegramUserId) {
        return Optional.ofNullable(byTelegramId.get(telegramUserId));
    }

    @Override
    public Optional<MemberProfile> findByUsername(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        String norm = username.startsWith("@") ? username.substring(1) : username;
        return byTelegramId.values().stream()
                .filter(
                        m ->
                                m.currentUsername() != null
                                        && m.currentUsername().equalsIgnoreCase(norm))
                .findFirst();
    }

    @Override
    public Optional<MemberProfile> findById(UUID memberId) {
        return byTelegramId.values().stream().filter(m -> m.id().equals(memberId)).findFirst();
    }

    @Override
    public List<String> findUsernameHistory(UUID memberId) {
        return List.copyOf(usernameHistory.getOrDefault(memberId, List.of()));
    }

    @Override
    public long countJoinersSince(Instant since) {
        return byTelegramId.values().stream()
                .filter(m -> m.joinedAt() != null && !m.joinedAt().isBefore(since))
                .count();
    }

    @Override
    public void forgetMemberships(Instant now) {
        for (MemberProfile member : List.copyOf(byTelegramId.values())) {
            updateStatus(member.id(), MembershipStatus.UNKNOWN, now);
        }
    }

    @Override
    public void updateStatus(UUID memberId, MembershipStatus status, Instant now) {
        findById(memberId)
                .ifPresent(
                        m ->
                                byTelegramId.put(
                                        m.telegramUserId(),
                                        new MemberProfile(
                                                m.id(),
                                                m.telegramUserId(),
                                                m.currentUsername(),
                                                m.firstName(),
                                                m.lastName(),
                                                m.bio(),
                                                m.hasProfilePhoto(),
                                                m.joinedAt(),
                                                status,
                                                m.firstSeenAt(),
                                                now)));
    }
}
