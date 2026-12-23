package uz.chustpop.antiuserbot.admin.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import uz.chustpop.antiuserbot.admin.application.port.out.SettingsRepository;
import uz.chustpop.antiuserbot.admin.application.port.out.SettingsRepository.StoredDetectionSettings;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;

class AdminSettingsServiceTest {

    private final SettingsRepository repository = mock(SettingsRepository.class);
    private final AntiUserbotProperties properties =
            mock(AntiUserbotProperties.class, RETURNS_DEEP_STUBS);
    private final AdminSettingsService service =
            new AdminSettingsService(repository, properties, Clock.systemUTC());

    /** Stored JSON has no A3 window (it is deployment config): every read shows the real one. */
    @Test
    void settingsApiAndDetectionSeeTheEffectiveA3WindowNotTheStoredZero() {
        when(properties.detection().a3MaxDelaySeconds()).thenReturn(10L);
        DetectionThresholds stored = new DetectionThresholds(0.85, 24, 30, 3, 5, 5, 72, 0);
        when(repository.findDetectionSettings())
                .thenReturn(Optional.of(new StoredDetectionSettings(stored, 4)));
        when(repository.updateDetectionSettings(any(), any(), any()))
                .thenReturn(new StoredDetectionSettings(stored, 5));

        assertThat(service.getSettings().settings().a3MaxDelaySeconds()).isEqualTo(10);
        assertThat(service.getSettings().version()).isEqualTo(4);
        assertThat(service.currentThresholds().a3MaxDelaySeconds()).isEqualTo(10);
        assertThat(service.currentThresholds().simhashMinSimilarity()).isEqualTo(0.85);
        assertThat(service.updateSettings(stored, Optional.of(4L)).settings().a3MaxDelaySeconds())
                .isEqualTo(10);
    }
}
