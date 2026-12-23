package uz.chustpop.antiuserbot.admin.application.port.in;

import java.util.Optional;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;

public interface ManageDetectionSettingsUseCase {

    VersionedDetectionSettings getSettings();

    VersionedDetectionSettings updateSettings(
            DetectionThresholds updated, Optional<Long> expectedVersion);

    record VersionedDetectionSettings(DetectionThresholds settings, long version) {}
}
