package uz.chustpop.antiuserbot.monitoring.application.usecase;

import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.monitoring.application.port.in.UpdateDeduplicationPort;
import uz.chustpop.antiuserbot.monitoring.application.port.out.ProcessedUpdateRepository;

@Service
public class UpdateDeduplicationService implements UpdateDeduplicationPort {

    private final ProcessedUpdateRepository processedUpdateRepository;

    public UpdateDeduplicationService(ProcessedUpdateRepository processedUpdateRepository) {
        this.processedUpdateRepository = processedUpdateRepository;
    }

    @Override
    @Transactional
    public boolean markUpdateIfNew(long updateId, String updateType, Instant receivedAt) {
        return processedUpdateRepository.markIfNew(updateId, updateType, receivedAt);
    }
}
