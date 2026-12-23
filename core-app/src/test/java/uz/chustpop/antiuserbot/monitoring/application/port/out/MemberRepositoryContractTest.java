package uz.chustpop.antiuserbot.monitoring.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository.UpsertMemberCommand;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;

public abstract class MemberRepositoryContractTest {

    protected abstract MemberRepository repository();

    @Test
    void upsertsMemberAndTracksUsernameHistory() {
        Instant t1 = Instant.parse("2026-12-15T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-15T10:05:00Z");

        MemberProfile first =
                repository()
                        .upsertMember(
                                new UpsertMemberCommand(
                                        555001L,
                                        "first_user",
                                        "Ali",
                                        "Valiyev",
                                        null,
                                        true,
                                        t1,
                                        MembershipStatus.MEMBER,
                                        t1));
        assertThat(first.telegramUserId()).isEqualTo(555001L);
        assertThat(first.currentUsername()).isEqualTo("first_user");

        MemberProfile updated =
                repository()
                        .upsertMember(
                                new UpsertMemberCommand(
                                        555001L,
                                        "renamed_user",
                                        "Ali",
                                        "Valiyev",
                                        null,
                                        null,
                                        null,
                                        MembershipStatus.MEMBER,
                                        t2));
        assertThat(updated.id()).isEqualTo(first.id());
        assertThat(updated.currentUsername()).isEqualTo("renamed_user");
        assertThat(repository().findUsernameHistory(first.id()))
                .contains("first_user", "renamed_user");
    }
}
