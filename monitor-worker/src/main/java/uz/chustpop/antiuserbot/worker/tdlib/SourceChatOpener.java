package uz.chustpop.antiuserbot.worker.tdlib;

import it.tdlight.client.GenericResultHandler;
import it.tdlight.jni.TdApi;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient.ActiveSourceDto;

/**
 * Opens the chats of the monitored sources so TDLib delivers their messages. Each source is opened
 * once; one that failed at any step is tried again on the next refresh.
 */
final class SourceChatOpener {

    private final RequestSender sender;
    private final BiConsumer<String, TdApi.Error> errorHandler;
    private final Set<Long> openedChatIds = ConcurrentHashMap.newKeySet();

    SourceChatOpener(RequestSender sender, BiConsumer<String, TdApi.Error> errorHandler) {
        this.sender = sender;
        this.errorHandler = errorHandler;
    }

    void openMissing(Collection<ActiveSourceDto> sources) {
        for (ActiveSourceDto source : sources) {
            if (!openedChatIds.add(source.telegramChatId())) {
                continue;
            }
            if (source.username() != null && !source.username().isBlank()) {
                searchAndOpen(source);
            } else {
                open(source);
            }
        }
    }

    /** A new TDLib session has no open chats. */
    void forgetAll() {
        openedChatIds.clear();
    }

    private void searchAndOpen(ActiveSourceDto source) {
        sender.send(
                new TdApi.SearchPublicChat(source.username()),
                result -> {
                    if (result.isError()) {
                        errorHandler.accept("SearchPublicChat", result.getError());
                    }
                    // The search only makes TDLib load the chat. The username may since have been
                    // dropped or taken by another chat; the source is always the stored id.
                    open(source);
                });
    }

    private void open(ActiveSourceDto source) {
        sender.send(
                new TdApi.OpenChat(source.telegramChatId()),
                result -> {
                    if (result.isError()) {
                        errorHandler.accept("OpenChat", result.getError());
                        openedChatIds.remove(source.telegramChatId());
                    }
                });
    }

    interface RequestSender {
        <R extends TdApi.Object> void send(
                TdApi.Function<R> request, GenericResultHandler<R> handler);
    }
}
