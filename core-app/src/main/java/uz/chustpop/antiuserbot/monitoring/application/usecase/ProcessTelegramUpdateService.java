package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyGroupMessageUseCase;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyGroupMessageUseCase.ClassificationOutcome;
import uz.chustpop.antiuserbot.classification.application.port.in.ClassifyGroupMessageUseCase.ClassifyGroupMessageCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.out.GroupMessageRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.GroupMessageRepository.UpsertGroupMessageCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MemberRepository.UpsertMemberCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoringEventPublisher;
import uz.chustpop.antiuserbot.monitoring.application.port.out.MonitoringMetrics;
import uz.chustpop.antiuserbot.monitoring.application.port.out.ProcessedUpdateRepository;
import uz.chustpop.antiuserbot.monitoring.domain.MemberProfile;
import uz.chustpop.antiuserbot.monitoring.domain.MembershipStatus;
import uz.chustpop.antiuserbot.monitoring.domain.event.MemberActivityRecordedEvent;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.PiiRedactor;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class ProcessTelegramUpdateService implements ProcessTelegramUpdateUseCase {

    private static final long GROUP_ANONYMOUS_BOT_ID = 1087968824L;
    private static final long CHANNEL_BOT_ID = 136817688L;

    private final ProcessedUpdateRepository processedUpdateRepository;
    private final MemberRepository memberRepository;
    private final GroupMessageRepository groupMessageRepository;
    private final ClassifyGroupMessageUseCase classifyGroupMessageUseCase;
    private final MonitoringEventPublisher eventPublisher;
    private final MonitoringMetrics metrics;
    private final MonitoredGroupProvider monitoredGroupProvider;
    private final Clock clock;

    public ProcessTelegramUpdateService(
            ProcessedUpdateRepository processedUpdateRepository,
            MemberRepository memberRepository,
            GroupMessageRepository groupMessageRepository,
            ClassifyGroupMessageUseCase classifyGroupMessageUseCase,
            MonitoringEventPublisher eventPublisher,
            MonitoringMetrics metrics,
            MonitoredGroupProvider monitoredGroupProvider,
            Clock clock) {
        this.processedUpdateRepository = processedUpdateRepository;
        this.memberRepository = memberRepository;
        this.groupMessageRepository = groupMessageRepository;
        this.classifyGroupMessageUseCase = classifyGroupMessageUseCase;
        this.eventPublisher = eventPublisher;
        this.metrics = metrics;
        this.monitoredGroupProvider = monitoredGroupProvider;
        this.clock = clock;
    }

    @Override
    @Transactional
    public boolean process(TelegramUpdateCommand command) {
        Instant now = clock.instant();
        if (!processedUpdateRepository.markIfNew(command.updateId(), command.kind().name(), now)) {
            metrics.recordUpdateReceived("DUPLICATE");
            return false;
        }
        metrics.recordUpdateReceived(command.kind().name());

        if (command.kind() == UpdateKind.IGNORED
                || !monitoredGroupProvider.isMonitored(command.chatId())) {
            return true;
        }

        MemberProfile member = upsertMemberIfHuman(command, now);
        if (command.kind() == UpdateKind.MESSAGE || command.kind() == UpdateKind.EDITED_MESSAGE) {
            handleGroupMessage(command, member, now);
        }

        if (member != null) {
            boolean isJoinEvent = isJoin(command);
            eventPublisher.publish(
                    new MemberActivityRecordedEvent(
                            member.id(),
                            member.telegramUserId(),
                            member.currentUsername(),
                            member.firstName(),
                            member.lastName(),
                            member.bio(),
                            member.hasProfilePhoto(),
                            member.joinedAt(),
                            member.membershipStatus().name(),
                            isJoinEvent,
                            command.eventTime() != null ? command.eventTime() : now));
        }
        return true;
    }

    /**
     * A join is a transition from "not in the group" to "in the group". Promotions, demotions and
     * restrictions of an existing member are not joins and must not reset "recently joined"
     * signals. When Telegram does not send the old status the update is treated as a join.
     */
    private static boolean isJoin(TelegramUpdateCommand command) {
        if (command.kind() != UpdateKind.CHAT_MEMBER || command.newChatMemberStatus() == null) {
            return false;
        }
        boolean activeNow =
                MembershipStatus.fromTelegramStatus(command.newChatMemberStatus())
                        .isActiveInGroup();
        if (!activeNow) {
            return false;
        }
        if (command.oldChatMemberStatus() == null) {
            return true;
        }
        return !MembershipStatus.fromTelegramStatus(command.oldChatMemberStatus())
                .isActiveInGroup();
    }

    private MemberProfile upsertMemberIfHuman(TelegramUpdateCommand command, Instant now) {
        TelegramActor actor = command.actor();
        if (actor == null
                || actor.isBot()
                || actor.telegramUserId() == GROUP_ANONYMOUS_BOT_ID
                || actor.telegramUserId() == CHANNEL_BOT_ID) {
            return null;
        }

        MembershipStatus status = resolveMembershipStatus(command);
        Instant joinedAt = isJoin(command) ? command.eventTime() : null;
        // Messages and reactions only prove the user is in the group; they must not downgrade a
        // known ADMIN/CREATOR/RESTRICTED status (which protects group admins from detection).
        boolean statusInferred =
                command.kind() == UpdateKind.MESSAGE
                        || command.kind() == UpdateKind.MESSAGE_REACTION;

        return memberRepository.upsertMember(
                new UpsertMemberCommand(
                        actor.telegramUserId(),
                        actor.username(),
                        actor.firstName(),
                        actor.lastName(),
                        command.actorBio(),
                        command.actorHasProfilePhoto(),
                        joinedAt,
                        status,
                        command.eventTime() != null ? command.eventTime() : now,
                        true,
                        statusInferred));
    }

    private static MembershipStatus resolveMembershipStatus(TelegramUpdateCommand command) {
        if (command.kind() == UpdateKind.CHAT_MEMBER) {
            return MembershipStatus.fromTelegramStatus(command.newChatMemberStatus());
        }
        if (command.kind() == UpdateKind.MESSAGE || command.kind() == UpdateKind.MESSAGE_REACTION) {
            return MembershipStatus.MEMBER;
        }
        // An edit of an old message says nothing about the current membership (the author may
        // have left or been banned since), and a join request is not membership yet.
        return MembershipStatus.UNKNOWN;
    }

    private void handleGroupMessage(
            TelegramUpdateCommand command, MemberProfile member, Instant now) {
        if (command.messageId() == null) {
            return;
        }
        Instant sentAt = command.eventTime() != null ? command.eventTime() : now;
        Instant editedAt = command.kind() == UpdateKind.EDITED_MESSAGE ? sentAt : null;
        String rawText = command.text() == null ? "" : command.text();
        String maskedPreview = PiiRedactor.maskPhones(rawText);

        UUID groupMessageId =
                groupMessageRepository.upsertGroupMessage(
                        new UpsertGroupMessageCommand(
                                UuidV7.generate(clock),
                                command.chatId(),
                                command.messageId(),
                                member != null ? member.id() : null,
                                member != null ? member.telegramUserId() : null,
                                command.senderChatId(),
                                "OTHER",
                                maskedPreview,
                                sentAt,
                                editedAt,
                                now));

        ClassificationOutcome outcome =
                classifyGroupMessageUseCase.classifyAndPersistFingerprint(
                        new ClassifyGroupMessageCommand(
                                groupMessageId,
                                member != null ? member.id() : null,
                                member != null ? member.telegramUserId() : null,
                                rawText,
                                sentAt));

        groupMessageRepository.updateClassification(
                groupMessageId, outcome.messageType(), outcome.maskedText(), now);
    }
}
