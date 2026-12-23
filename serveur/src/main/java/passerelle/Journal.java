package passerelle;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public final class Journal {
    private static final DateTimeFormatter F = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    public static final List<Consumer<String>> lecteurs = new CopyOnWriteArrayList<>();

    public static void info(String m) {
        String l = LocalTime.now().format(F) + " " + m;
        System.out.println(l);
        lecteurs.forEach(c -> c.accept(l));
    }

    public static void erreur(String m, Throwable t) {
        info("ERREUR " + m + " : " + t);
        t.printStackTrace(System.out);
    }
}
