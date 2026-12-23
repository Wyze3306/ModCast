package modcast;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The few choices made on the dashboard, kept from one time to the next. */
public final class Preferences {
    private static final class Saved { boolean music; }

    private final Path path;
    private final Saved s;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    public Preferences(Path folder) throws IOException {
        path = folder.resolve("preferences.json");
        Saved l = Files.exists(path) ? new Gson().fromJson(Files.readString(path), Saved.class) : null;
        s = l == null ? new Saved() : l;
    }

    /** Music in Bedrock: several hundred megabytes that each device downloads once. */
    public synchronized boolean music() { return s.music; }
    public void music(boolean on) { synchronized (this) { s.music = on; } save(); }

    public void onChange(Runnable r) { listeners.add(r); }

    private void save() {
        try { Files.writeString(path, new Gson().toJson(s)); } catch (IOException e) { Log.error("preferences.json", e); }
        listeners.forEach(Runnable::run);
    }
}
