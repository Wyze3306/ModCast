package modcast.bedrock;

import modcast.JavaGame;
import modcast.Log;
import modcast.Timers;
import org.cloudburstmc.protocol.bedrock.data.sound.PauseSoundData;
import org.cloudburstmc.protocol.bedrock.data.sound.ResumeSoundData;
import org.cloudburstmc.protocol.bedrock.data.sound.SetPitchSoundData;
import org.cloudburstmc.protocol.bedrock.data.sound.SetVolumeSoundData;
import org.cloudburstmc.protocol.bedrock.data.sound.StopSoundData;
import org.cloudburstmc.protocol.bedrock.packet.ClientboundUpdateSoundDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlaySoundPacket;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Plays the sounds of the Java game in Bedrock, with the files of the sound pack. */
final class Speaker implements JavaGame.SoundListener {
    /** Far enough for the direction to be precise, close enough for Bedrock not to make it quieter: that is already counted. */
    private static final float DISTANCE = 4;
    /** Recognising a new sound can take a few milliseconds: never on the thread that receives the images. One thread, so the order is kept. */
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("speaker").factory());

    private static final class Playing { SoundPack.Sound file; JavaGame.Sound sound; float gain, pitch; boolean paused; int turn; }

    private final Player player;
    private final Map<Integer, Playing> playing = new ConcurrentHashMap<>();
    private volatile SoundPack pack;

    Speaker(Player p) { player = p; }
    void use(SoundPack p) { pack = p; }

    private void work(Runnable r) { WORK.execute(() -> { try { r.run(); } catch (RuntimeException e) { Log.error("sound", e); } }); }

    @Override public void started(JavaGame.Sound s) {
        work(() -> {
            SoundPack.Sound f = pack.find(s);
            if (f == null) return;
            Playing p = new Playing();
            p.file = f; p.sound = s; p.gain = s.gain(); p.pitch = s.pitch();
            playing.put(s.id(), p);
            play(p);
        });
    }

    private void play(Playing p) {
        JavaGame.Sound s = p.sound;
        var k = new PlaySoundPacket();
        k.setSound(p.file.name());
        double d = Math.sqrt(s.right() * s.right() + s.up() * s.up() + s.forward() * s.forward());
        float n = s.channels() == 2 || d < 0.5 ? 0 : (float) (DISTANCE / d);
        k.setPosition(player.around(s.right() * n, s.up() * n, s.forward() * n));
        k.setVolume(p.gain); k.setPitch(p.pitch);
        k.setServerSoundHandle((long) s.id());
        k.setLoopCount(-1);
        k.setBypassListenerRangeCheck(true);
        player.send(k);
        // The game repeats some sounds without a gap (minecarts, portals); streamed ones end when it says so
        long ms = (long) (1000.0 * p.file.length() / p.file.rate() / Math.max(0.1, p.pitch)) + (s.loop() ? 0 : 200);
        int turn = ++p.turn;
        Timers.after(ms, () -> work(() -> {
            if (playing.get(s.id()) != p || p.turn != turn || p.paused) return;
            // Once only, whatever this version of Bedrock makes of the number of repeats
            stop(s.id());
            if (s.loop()) play(p); else playing.remove(s.id());
        }));
    }

    @Override public void changed(int id, float gain, float pitch) {
        work(() -> {
            Playing p = playing.get(id);
            if (p == null) return;
            if (Math.abs(gain - p.gain) > 0.001) { var u = update(id); var v = new SetVolumeSoundData(gain); u.setVolume(v); u.setEvent(v); player.send(u); }
            if (Math.abs(pitch - p.pitch) > 0.001) { var u = update(id); var v = new SetPitchSoundData(pitch); u.setPitch(v); u.setEvent(v); player.send(u); }
            p.gain = gain; p.pitch = pitch;
        });
    }

    @Override public void ended(int id) {
        work(() -> {
            if (playing.remove(id) != null) stop(id);
        });
    }

    private void stop(int id) {
        var u = update(id); var v = new StopSoundData();
        u.setStop(v); u.setEvent(v);
        player.send(u);
    }

    @Override public void paused(int id, boolean paused) {
        work(() -> {
            Playing p = playing.get(id);
            if (p == null) return;
            p.paused = paused;
            // A repeated sound simply starts over
            if (p.sound.loop()) { if (paused) stop(id); else play(p); return; }
            var u = update(id);
            if (paused) { var v = new PauseSoundData(); u.setPause(v); u.setEvent(v); } else { var v = new ResumeSoundData(); u.setResume(v); u.setEvent(v); }
            player.send(u);
        });
    }

    private static ClientboundUpdateSoundDataPacket update(int id) { var u = new ClientboundUpdateSoundDataPacket(); u.setServerSoundHandle(id); return u; }
}
