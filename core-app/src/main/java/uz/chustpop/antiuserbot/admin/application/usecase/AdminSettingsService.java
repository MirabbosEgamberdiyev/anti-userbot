package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase;
import uz.chustpop.antiuserbot.admin.application.port.out.SettingsRepository;
import uz.chustpop.antiuserbot.admin.application.port.out.SettingsRepository.StoredDetectionSettings;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;

@Service
public class AdminSettingsService
        implements ManageDetectionSettingsUseCase, DetectionSettingsProvider {

    private final SettingsRepository repository;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public AdminSettingsService(
            SettingsRepository repository, AntiUserbotProperties properties, Clock clock) {
        this.repository = repository;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public DetectionThresholds currentThresholds() {
        return getSettings().settings();
    }

    /** The A3 window is deployment configuration, not an admin-tunable threshold. */
    private DetectionThresholds withEffectiveA3(DetectionThresholds t) {
        return new DetectionThresholds(
                t.simhashMinSimilarity(),
                t.matchWindowHours(),
                t.a2MaxDelaySeconds(),
                t.a2MinCountIn24h(),
                t.b1JoinWindowMinutes(),
                t.b1MinWaveSize(),
                t.c2RecentJoinHours(),
                properties.detection().a3MaxDelaySeconds());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> configuredAdminTelegramIds() {
        Set<Long> merged = new LinkedHashSet<>(properties.telegram().adminUserIds());
        merged.addAll(properties.telegram().ownerUserIds());
        merged.addAll(repository.findConfiguredAdminIds());
        return List.copyOf(merged);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> configuredOwnerTelegramIds() {
        return properties.telegram().ownerUserIds();
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedDetectionSettings getSettings() {
        return repository
                .findDetectionSettings()
                .map(
                        s ->
                                new VersionedDetectionSettings(
                                        withEffectiveA3(s.settings()), s.version()))
                .orElseGet(
                        () ->
                                new VersionedDetectionSettings(
                                        withEffectiveA3(defaultFromProperties()), 0L));
    }

    @Override
    @Transactional
    public VersionedDetectionSettings updateSettings(
            DetectionThresholds updated, Optional<Long> expectedVersion) {
        StoredDetectionSettings saved =
                repository.updateDetectionSettings(updated, expectedVersion, clock.instant());
        return new VersionedDetectionSettings(withEffectiveA3(saved.settings()), saved.version());
    }

    private DetectionThresholds defaultFromProperties() {
        var d = properties.detection();
        return new DetectionThresholds(
                d.simhashMinSimilarity(),
                d.matchWindowHours(),
                d.a2MaxDelaySeconds(),
                d.a2MinCountIn24h(),
                d.b1JoinWindowMinutes(),
                d.b1MinWaveSize(),
                d.c2RecentJoinHours());
    }
}
