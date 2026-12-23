package modcast;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public final class Log {
    private static final DateTimeFormatter F = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    public static final List<Consumer<String>> readers = new CopyOnWriteArrayList<>();

    public static void info(String m) {
        String l = LocalTime.now().format(F) + " " + m;
        System.out.println(l);
        readers.forEach(c -> c.accept(l));
    }

    public static void error(String m, Throwable t) {
        info("ERROR " + m + ": " + t);
        t.printStackTrace(System.out);
    }
}
