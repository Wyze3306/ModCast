package modcast.agent;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Follows what the game plays through OpenAL and tells the server, so that Bedrock can play the same files.
 * A sound has no name at this level: it is described by its length and by a rough drawing of its loudness.
 */
public final class SoundEvents {
    private static final int RELATIVE = 0x202, PITCH = 0x1003, POSITION = 0x1004, LOOPING = 0x1007, BUFFER = 0x1009, GAIN = 0x100A, ORIENTATION = 0x100F,
        NEAR = 0x1020, ROLLOFF = 0x1021, FAR = 0x1023, MODEL = 0xD000;
    static final int SHAPE = 16;

    private static final class Sample { int rate, channels, length; final short[] shape = new short[SHAPE]; }
    private static final class Source {
        int buffer, model = -1, id;
        float gain = 1, pitch = 1, near = 1, far = Float.MAX_VALUE, rolloff = 1, sentGain, sentPitch;
        float[] at = new float[3];
        boolean relative, loop, streamed, paused;
        Sample first, playing;
        long end;
    }

    /** Set while a Bedrock player listens. */
    static volatile boolean wanted;
    private static final Map<Integer, Sample> samples = new HashMap<Integer, Sample>();
    private static final Map<Integer, Source> sources = new HashMap<Integer, Source>();
    private static final float[] ear = new float[3], look = {0, 0, -1, 0, 1, 0};
    private static float volume = 1;
    private static int model = 0xD002, lastId;
    private static long refreshed;

    private static Source source(int s) {
        Source o = sources.get(s);
        if (o == null) sources.put(s, o = new Source());
        return o;
    }

    // ---- buffers
    public static synchronized void bufferData(int buffer, int format, ByteBuffer data, int rate) {
        if (data != null) bufferData(buffer, format, data.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer(), rate);
    }
    public static synchronized void bufferData(int buffer, int format, ShortBuffer data, int rate) {
        int channels = format == 0x1101 ? 1 : format == 0x1103 ? 2 : 0;
        if (channels == 0 || data == null) { samples.remove(buffer); return; }
        Sample s = new Sample();
        s.rate = rate; s.channels = channels; s.length = data.remaining() / channels;
        int from = data.position();
        for (int i = 0; i < SHAPE; i++) {
            int a = from + (int) ((long) s.length * i / SHAPE) * channels, b = from + (int) ((long) s.length * (i + 1) / SHAPE) * channels;
            long sum = 0;
            for (int k = a; k < b; k++) sum += Math.abs((int) data.get(k));
            s.shape[i] = (short) (b > a ? Math.min(32767, sum / (b - a)) : 0);
        }
        samples.put(buffer, s);
    }

    // ---- sources
    public static synchronized void sourcei(int s, int what, int v) {
        Source o = source(s);
        switch (what) {
            case BUFFER: end(o); o.buffer = v; o.streamed = false; o.first = null; break;
            case LOOPING: o.loop = v != 0; break;
            case RELATIVE: o.relative = v != 0; break;
            case MODEL: o.model = v; break;
            case NEAR: case ROLLOFF: case FAR: sourcef(s, what, v); break;
            default: break;
        }
    }
    public static synchronized void sourcef(int s, int what, float v) {
        Source o = source(s);
        switch (what) {
            case GAIN: o.gain = v; break;
            case PITCH: o.pitch = v; break;
            case NEAR: o.near = v; break;
            case ROLLOFF: o.rolloff = v; break;
            case FAR: o.far = v; break;
            default: return;
        }
        update(o);
    }
    public static synchronized void source3f(int s, int what, float x, float y, float z) {
        if (what != POSITION) return;
        Source o = source(s);
        o.at[0] = x; o.at[1] = y; o.at[2] = z;
        update(o);
    }
    public static void sourcefv(int s, int what, float[] v) {
        if (v == null) return;
        if (v.length >= 3) source3f(s, what, v[0], v[1], v[2]); else if (v.length > 0) sourcef(s, what, v[0]);
    }
    public static void sourcefv(int s, int what, FloatBuffer v) { sourcefv(s, what, read(v)); }
    /** Music comes in pieces: the first one is enough to recognise it. */
    public static synchronized void queue(int s, int buffer) {
        Source o = source(s);
        o.streamed = true;
        if (o.first == null) o.first = samples.get(buffer);
    }
    public static void queue(int s, int[] b) { if (b != null && b.length > 0) queue(s, b[0]); }
    public static void queue(int s, IntBuffer b) { if (b != null && b.hasRemaining()) queue(s, b.get(b.position())); }
    public static synchronized void delete(int s) { Source o = sources.remove(s); if (o != null) end(o); }
    public static void delete(int[] s) { if (s != null) for (int x : s) delete(x); }
    public static void delete(IntBuffer s) { if (s != null) for (int i = s.position(); i < s.limit(); i++) delete(s.get(i)); }

    // ---- listener
    public static synchronized void listenerf(int what, float v) { if (what == GAIN) { volume = v; refresh(); } }
    public static synchronized void listener3f(int what, float x, float y, float z) {
        if (what != POSITION) return;
        ear[0] = x; ear[1] = y; ear[2] = z;
        refresh();
    }
    public static synchronized void listenerfv(int what, float[] v) {
        if (v == null) return;
        if (what == POSITION && v.length >= 3) listener3f(what, v[0], v[1], v[2]);
        else if (what == ORIENTATION && v.length >= 6) System.arraycopy(v, 0, look, 0, 6);
        else if (what == GAIN && v.length > 0) listenerf(what, v[0]);
    }
    public static void listenerfv(int what, FloatBuffer v) { listenerfv(what, read(v)); }
    public static synchronized void distanceModel(int m) { model = m; }

    // ---- playing
    public static synchronized void play(int s) {
        Source o = source(s);
        if (o.playing != null && o.paused) { o.paused = false; Link.sound(5, o.id); return; }
        // A stream that ran dry is started again by the game: for the ear it is still the same music
        if (o.playing != null && o.streamed) return;
        end(o);
        Sample d = o.streamed ? o.first : samples.get(o.buffer);
        if (d == null || !wanted) return;
        o.playing = d; o.id = ++lastId; o.paused = false;
        o.end = o.streamed || o.loop ? Long.MAX_VALUE : System.currentTimeMillis() + (long) (1000.0 * d.length / d.rate / Math.max(0.1, o.pitch));
        float[] p = new float[3];
        o.sentGain = heard(o, p); o.sentPitch = o.pitch;
        Link.sound(o.id, o.loop, o.streamed, d.rate, d.channels, d.length, d.shape, o.sentGain, o.sentPitch, p);
    }
    public static void play(int[] s) { if (s != null) for (int x : s) play(x); }
    public static void play(IntBuffer s) { if (s != null) for (int i = s.position(); i < s.limit(); i++) play(s.get(i)); }
    public static synchronized void stop(int s) { Source o = source(s); end(o); o.first = null; }
    public static void stop(int[] s) { if (s != null) for (int x : s) stop(x); }
    public static void stop(IntBuffer s) { if (s != null) for (int i = s.position(); i < s.limit(); i++) stop(s.get(i)); }
    public static synchronized void pause(int s) {
        Source o = source(s);
        if (o.playing == null || o.paused) return;
        o.paused = true;
        if (o.end != Long.MAX_VALUE) o.end = Long.MAX_VALUE;
        Link.sound(4, o.id);
    }
    public static void pause(int[] s) { if (s != null) for (int x : s) pause(x); }
    public static void pause(IntBuffer s) { if (s != null) for (int i = s.position(); i < s.limit(); i++) pause(s.get(i)); }

    /** A sound about to finish by itself needs no message. */
    private static void end(Source o) {
        if (o.playing != null && o.end - System.currentTimeMillis() > 100) Link.sound(3, o.id);
        o.playing = null; o.paused = false;
    }

    /** The player moves or a slider changes: long sounds follow, ten times per second at most. */
    private static void refresh() {
        long now = System.currentTimeMillis();
        if (now - refreshed < 100) return;
        refreshed = now;
        for (Source o : sources.values()) update(o);
    }
    private static void update(Source o) {
        if (o.playing == null || o.end - System.currentTimeMillis() < 200) return;
        float g = heard(o, null);
        if (Math.abs(g - o.sentGain) < 0.02f && Math.abs(o.pitch - o.sentPitch) < 0.01f) return;
        o.sentGain = g; o.sentPitch = o.pitch;
        Link.sound(o.id, g, o.pitch);
    }

    /** What reaches the ear: the volume once distance is counted, and where from (right, up, forward). */
    private static float heard(Source o, float[] p) {
        float x = o.at[0], y = o.at[1], z = o.at[2];
        if (!o.relative) { x -= ear[0]; y -= ear[1]; z -= ear[2]; }
        double d = Math.sqrt(x * x + y * y + z * z);
        if (p != null) {
            if (o.relative) { p[0] = x; p[1] = y; p[2] = -z; }
            else {
                float rx = look[1] * look[5] - look[2] * look[4], ry = look[2] * look[3] - look[0] * look[5], rz = look[0] * look[4] - look[1] * look[3];
                p[0] = x * rx + y * ry + z * rz;
                p[1] = x * look[3] + y * look[4] + z * look[5];
                p[2] = x * look[0] + y * look[1] + z * look[2];
            }
        }
        double g = 1;
        int m = o.model >= 0 ? o.model : model;
        if (o.playing != null && o.playing.channels == 2 || o.rolloff == 0) m = 0;
        if (m == 0xD003 || m == 0xD004) g = o.far > o.near ? 1 - o.rolloff * (Math.max(d, o.near) - o.near) / (o.far - o.near) : 1;
        else if (m == 0xD001 || m == 0xD002) g = o.near > 0 ? o.near / (o.near + o.rolloff * (Math.min(Math.max(d, o.near), o.far) - o.near)) : 1;
        else if (m == 0xD005 || m == 0xD006) g = o.near > 0 ? Math.pow(Math.min(Math.max(d, o.near), o.far) / o.near, -o.rolloff) : 1;
        return (float) Math.max(0, Math.min(1, g * o.gain * volume));
    }

    private static float[] read(FloatBuffer v) {
        if (v == null) return null;
        float[] a = new float[v.remaining()];
        v.duplicate().get(a);
        return a;
    }
}
