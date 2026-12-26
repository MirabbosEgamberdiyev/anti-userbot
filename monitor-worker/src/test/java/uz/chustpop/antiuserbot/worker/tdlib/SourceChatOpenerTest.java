package uz.chustpop.antiuserbot.worker.tdlib;

import static org.assertj.core.api.Assertions.assertThat;

import it.tdlight.client.GenericResultHandler;
import it.tdlight.client.Result;
import it.tdlight.jni.TdApi;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ActiveSourceDto;

/** A source that could not be opened is opened again on the next source refresh. */
class SourceChatOpenerTest {

    private static final long CHAT_ID = -1_000_000_000_123L;
    private static final ActiveSourceDto SOURCE =
            new ActiveSourceDto("s1", CHAT_ID, "raqobat_taxi", "Raqobat", "GROUP", "ACTIVE");

    private final List<TdApi.Function<?>> requests = new ArrayList<>();
    private Function<TdApi.Function<?>, TdApi.Object> telegram;
    private final SourceChatOpener opener =
            new SourceChatOpener(new RecordingSender(), (operation, error) -> {});

    @Test
    void openChatFailureAfterSearchIsRetriedOnTheNextRefresh() {
        telegram =
                request ->
                        request instanceof TdApi.SearchPublicChat
                                ? chat()
                                : new TdApi.Error(400, "Chat not found");
        refreshSources();
        assertThat(openChatRequests()).isEqualTo(1);

        telegram =
                request -> request instanceof TdApi.SearchPublicChat ? chat() : new TdApi.Ok();
        refreshSources();
        assertThat(openChatRequests()).isEqualTo(2);

        // Open now: further refreshes leave it alone.
        refreshSources();
        assertThat(openChatRequests()).isEqualTo(2);
    }

    @Test
    void sourceThatDroppedItsUsernameIsOpenedByItsId() {
        telegram =
                request ->
                        request instanceof TdApi.SearchPublicChat
                                ? new TdApi.Error(400, "USERNAME_NOT_OCCUPIED")
                                : new TdApi.Ok();

        refreshSources();

        assertThat(openedIds()).containsExactly(CHAT_ID);
    }

    @Test
    void usernameTakenByAnotherChatStillOpensTheMonitoredOne() {
        telegram =
                request -> {
                    TdApi.Chat other = chat();
                    other.id = -100999L;
                    return request instanceof TdApi.SearchPublicChat ? other : new TdApi.Ok();
                };

        refreshSources();

        assertThat(openedIds()).containsExactly(CHAT_ID);
    }

    @Test
    void sourceThatKeepsFailingIsReportedUntilItOpens() {
        telegram = request -> new TdApi.Error(400, "Chat not found");
        refreshSources();
        assertThat(opener.unopenedChatIds()).isEmpty();
        refreshSources();
        refreshSources();
        assertThat(opener.unopenedChatIds()).containsExactly(CHAT_ID);

        telegram =
                request -> request instanceof TdApi.SearchPublicChat ? chat() : new TdApi.Ok();
        refreshSources();
        assertThat(opener.unopenedChatIds()).isEmpty();
    }

    @Test
    void openedPrivateSourceThatRemovedTheWorkerIsReportedUntilItReturns() {
        telegram =
                request -> request instanceof TdApi.SearchPublicChat ? chat() : new TdApi.Ok();
        refreshSources();

        opener.onAccessChanged(supergroup(new TdApi.ChatMemberStatusBanned()));
        assertThat(opener.unopenedChatIds()).containsExactly(CHAT_ID);
        refreshSources();
        assertThat(opener.unopenedChatIds()).containsExactly(CHAT_ID);

        opener.onAccessChanged(supergroup(new TdApi.ChatMemberStatusMember()));
        assertThat(opener.unopenedChatIds()).isEmpty();
        refreshSources();
        assertThat(openChatRequests()).isEqualTo(2);
    }

    @Test
    void publicSourceIsReadableWithoutMembershipAndOtherChatsDoNotMatter() {
        telegram =
                request -> request instanceof TdApi.SearchPublicChat ? chat() : new TdApi.Ok();
        refreshSources();

        TdApi.Supergroup open = supergroup(new TdApi.ChatMemberStatusLeft());
        open.usernames = new TdApi.Usernames();
        open.usernames.activeUsernames = new String[] {"raqobat_taxi"};
        opener.onAccessChanged(open);
        TdApi.Supergroup unrelated = supergroup(new TdApi.ChatMemberStatusBanned());
        unrelated.id = 999L;
        opener.onAccessChanged(unrelated);
        assertThat(opener.unopenedChatIds()).isEmpty();

        opener.onAccessChanged(supergroup(new TdApi.ChatMemberStatusLeft()));
        assertThat(opener.unopenedChatIds()).containsExactly(CHAT_ID);
    }

    private static TdApi.Supergroup supergroup(TdApi.ChatMemberStatus status) {
        TdApi.Supergroup group = new TdApi.Supergroup();
        group.id = -1_000_000_000_000L - CHAT_ID;
        group.status = status;
        return group;
    }

    private List<Long> openedIds() {
        return requests.stream()
                .filter(TdApi.OpenChat.class::isInstance)
                .map(r -> ((TdApi.OpenChat) r).chatId)
                .toList();
    }

    private void refreshSources() {
        opener.openMissing(List.of(SOURCE));
    }

    private long openChatRequests() {
        return requests.stream().filter(TdApi.OpenChat.class::isInstance).count();
    }

    private static TdApi.Chat chat() {
        TdApi.Chat chat = new TdApi.Chat();
        chat.id = CHAT_ID;
        return chat;
    }

    private final class RecordingSender implements SourceChatOpener.RequestSender {
        @Override
        public <R extends TdApi.Object> void send(
                TdApi.Function<R> request, GenericResultHandler<R> handler) {
            requests.add(request);
            handler.onResult(Result.of(telegram.apply(request)));
        }
    }
}
