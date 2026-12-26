package uz.chustpop.antiuserbot.externalsource.adapter.in.scheduler;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;

/** While core-app or its database is down nobody records heartbeats; the worker may be fine. */
class WorkerHeartbeatCheckSchedulerTest {

    private static final Instant START = Instant.parse("2026-12-26T10:00:00Z");

    private final MonitorWorkerHeartbeatUseCase heartbeats =
            mock(MonitorWorkerHeartbeatUseCase.class);
    private final Clock clock = mock(Clock.class);

    @Test
    void workerGetsTimeToReportAfterCoreAppStarts() {
        WorkerHeartbeatCheckScheduler scheduler = startAt(START);

        at(5, scheduler);
        verify(heartbeats, never()).checkStaleWorkers();

        at(180, scheduler);
        verify(heartbeats).checkStaleWorkers();
    }

    @Test
    void workerGetsTimeToReportAfterADatabaseOutage() {
        WorkerHeartbeatCheckScheduler scheduler = startAt(START);
        doThrow(new DataAccessResourceFailureException("down"))
                .when(heartbeats)
                .checkStaleWorkers();
        assertThatThrownBy(() -> at(180, scheduler))
                .isInstanceOf(DataAccessResourceFailureException.class);
        doNothing().when(heartbeats).checkStaleWorkers();

        at(240, scheduler);
        verify(heartbeats, times(1)).checkStaleWorkers();

        at(360, scheduler);
        verify(heartbeats, times(2)).checkStaleWorkers();
    }

    private WorkerHeartbeatCheckScheduler startAt(Instant instant) {
        when(clock.instant()).thenReturn(instant);
        return new WorkerHeartbeatCheckScheduler(heartbeats, clock);
    }

    private void at(int seconds, WorkerHeartbeatCheckScheduler scheduler) {
        when(clock.instant()).thenReturn(START.plusSeconds(seconds));
        scheduler.checkStaleWorkers();
    }
}
