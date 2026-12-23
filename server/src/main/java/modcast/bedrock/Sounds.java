package modcast.bedrock;

import modcast.JavaGame;
import modcast.Log;
import modcast.Options;
import modcast.Preferences;

/** Keeps the sound pack ready for the game that is open, and remakes it when the game or the mods change. */
public final class Sounds {
    private final JavaGame game;
    private final Options options;
    private final Preferences preferences;
    private volatile SoundPack pack;
    private volatile boolean busy, ready;
    private boolean again, music;

    public Sounds(JavaGame game, Options options, Preferences preferences) {
        this.game = game; this.options = options; this.preferences = preferences;
        game.onFolder(this::refresh);
        music = preferences.music();
        preferences.onChange(() -> { if (preferences.music() != music) { music = preferences.music(); refresh(); } });
    }

    SoundPack pack() { return pack; }
    /** A pack is being made: worth waiting for a moment. */
    boolean busy() { return busy && !ready; }

    private synchronized void refresh() {
        if (game.folder() == null) return;
        if (busy) { again = true; return; }
        busy = true;
        ready = false;
        // Reading thousands of files must not slow the game down
        Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("sounds").start(() -> {
            try {
                SoundPack p = SoundPack.of(game, options.data(), preferences.music());
                pack = p.count() == 0 ? null : p;
                ready = true;
                p.prepare();
            } catch (Throwable t) { Log.error("sounds for Bedrock", t); }
            synchronized (this) {
                busy = false;
                if (again) { again = false; refresh(); }
            }
        });
    }
}
