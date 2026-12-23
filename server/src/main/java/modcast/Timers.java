package modcast;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class Timers {
    private static final ScheduledExecutorService S = Executors.newScheduledThreadPool(1, Thread.ofPlatform().daemon().name("timers").factory());

    public static void after(long ms, Runnable r) { S.schedule(r, ms, TimeUnit.MILLISECONDS); }
}
