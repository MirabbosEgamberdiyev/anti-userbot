package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;

public interface SettingsRepository {

    Optional<StoredDetectionSettings> findDetectionSettings();

    StoredDetectionSettings updateDetectionSettings(
            DetectionThresholds updated, Optional<Long> expectedVersion, Instant now);

    List<Long> findConfiguredAdminIds();

    record StoredDetectionSettings(DetectionThresholds settings, long version) {}
}
