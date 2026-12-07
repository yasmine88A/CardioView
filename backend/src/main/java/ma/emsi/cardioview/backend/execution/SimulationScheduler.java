package ma.emsi.cardioview.backend.execution;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Component
class SimulationScheduler {
    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(2);

    SimulationScheduler() {
        executor.setRemoveOnCancelPolicy(true);
    }

    long nanoTime() {
        return System.nanoTime();
    }

    LocalDateTime utcNow() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    Future<?> schedule(Runnable task, long delayNanos) {
        return executor.schedule(task, delayNanos, TimeUnit.NANOSECONDS);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
