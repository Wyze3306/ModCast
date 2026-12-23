package passerelle;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class Minuteur {
    private static final ScheduledExecutorService S = Executors.newScheduledThreadPool(1, Thread.ofPlatform().daemon().name("minuteur").factory());

    public static void dans(long ms, Runnable r) { S.schedule(r, ms, TimeUnit.MILLISECONDS); }
}
