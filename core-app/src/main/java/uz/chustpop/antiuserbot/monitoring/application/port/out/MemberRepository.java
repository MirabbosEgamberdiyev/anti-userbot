package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;

public interface MemberRepository {

    MemberProfile upsertMember(UpsertMemberCommand command);

    Optional<MemberProfile> findByTelegramUserId(long telegramUserId);

    Optional<MemberProfile> findByUsername(String username);

    Optional<MemberProfile> findById(UUID memberId);

    List<String> findUsernameHistory(UUID memberId);

    long countJoinersSince(Instant since);

    void updateStatus(UUID memberId, MembershipStatus status, Instant now);

    /** Another group is watched from now on: who is in it has to be learnt anew. */
    void forgetMemberships(Instant now);

    /**
     * @param joinedAt set only for a real join (inactive to active); a rejoin replaces the old
     *     value so that "recently joined" signals see the new join.
     * @param profileAuthoritative the name fields come from a Telegram {@code User} object, where a
     *     missing username means the user has none (it was removed), not "unknown".
     * @param statusInferred the status is inferred from activity (a message or reaction) and must
     *     not downgrade a known ADMIN/CREATOR/RESTRICTED status.
     */
    record UpsertMemberCommand(
            long telegramUserId,
            String username,
            String firstName,
            String lastName,
            String bio,
            Boolean hasProfilePhoto,
            Instant joinedAt,
            MembershipStatus statusIfKnown,
            Instant seenAt,
            boolean profileAuthoritative,
            boolean statusInferred) {

        public UpsertMemberCommand(
                long telegramUserId,
                String username,
                String firstName,
                String lastName,
                String bio,
                Boolean hasProfilePhoto,
                Instant joinedAt,
                MembershipStatus statusIfKnown,
                Instant seenAt) {
            this(
                    telegramUserId,
                    username,
                    firstName,
                    lastName,
                    bio,
                    hasProfilePhoto,
                    joinedAt,
                    statusIfKnown,
                    seenAt,
                    false,
                    false);
        }
    }
}
