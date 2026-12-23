package uz.chustpop.antiuserbot.classification.application.port.out;

import uz.chustpop.antiuserbot.classification.domain.MessageType;

public interface ClassificationMetrics {

    void recordClassified(MessageType type);
}
