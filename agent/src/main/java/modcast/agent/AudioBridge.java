package modcast.agent;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Map;

/** Replaces the sound card with OpenAL Soft's loopback device: we get exactly the sound of the game. */
public final class AudioBridge {
    private static final int FREQ = 48000, BLOCK = 960;
    private static volatile long device;
    private static volatile boolean context;
    private static volatile Renderer renderer;

    private interface Renderer { void render(long p, ByteBuffer b, int n) throws Throwable; }

    static volatile ClassLoader loader;
    /** Is anyone listening remotely? If not, the sound stays on the PC speakers. */
    static volatile boolean listening;
    /** Someone wants the sound itself (a browser), not just the list of what is played (Bedrock). */
    static volatile boolean stream;
    private static long lastChange;
    private static SourceDataLine speaker;

    /**
     * Minecraft keeps asking "is the sound card still there?" (1.19 and later) and reopens the sound if not. We answer
     * no once whenever the sound has to move from the PC to a device or back.
     */
    public static int state(int real, int query) {
        if (query != 0x313) return real;
        boolean wanted = Link.connected && listening, captured = device != 0;
        if (wanted == captured || System.currentTimeMillis() - lastChange < 5000) return real;
        lastChange = System.currentTimeMillis();
        return 0;
    }

    /** Before 1.19 the game opens the sound only once: we always capture it and replay it on the PC ourselves. */
    private static boolean legacy() {
        try {
            String[] v = ((String) Class.forName("org.lwjgl.Version", true, loader).getMethod("getVersion").invoke(null)).split("[. ]");
            return Integer.parseInt(v[0]) * 100 + Integer.parseInt(v[1]) < 303;
        } catch (Throwable t) { return false; }
    }

    private static void playLocally(byte[] pcm) {
        try {
            if (speaker == null) {
                AudioFormat f = new AudioFormat(FREQ, 16, 2, true, false);
                speaker = AudioSystem.getSourceDataLine(f);
                speaker.open(f, BLOCK * 4 * 4);
                speaker.start();
            }
            if (speaker.available() >= pcm.length) speaker.write(pcm, 0, pcm.length);
        } catch (Throwable t) { speaker = null; }
    }

    public static long open() {
        if (!Link.connected || !listening && !legacy()) return 0;
        try {
            Class<?> loopback = Class.forName("org.lwjgl.openal.SOFTLoopback", true, loader);
            long p = (Long) loopback.getMethod("alcLoopbackOpenDeviceSOFT", ByteBuffer.class).invoke(null, (Object) null);
            if (p == 0) return 0;
            final MethodHandle h = MethodHandles.publicLookup().unreflect(loopback.getMethod("alcRenderSamplesSOFT", long.class, ByteBuffer.class, int.class));
            renderer = new Renderer() { public void render(long d, ByteBuffer b, int n) throws Throwable { h.invoke(d, b, n); } };
            context = false;
            device = p;
            start(p);
            Link.log("game sound captured");
            return p;
        } catch (Throwable t) {
            Link.log("sound not captured, using the normal sound card: " + t);
            return 0;
        }
    }

    /**
     * Minecraft 1.12 and earlier: LWJGL 2 does not know about loopback, but its OpenAL Soft does. We call it through
     * JNA, which ships with the game.
     */
    public static Object openLegacy() {
        if (!Link.connected) return null;
        try {
            Class<?> function = Class.forName("com.sun.jna.Function", true, loader);
            Method find = function.getMethod("getFunction", String.class, String.class);
            final Method invoker = function.getMethod("invoke", Class.class, Object[].class);
            String dll = library();
            if (dll == null) return null;
            final Object renderSoft = find.invoke(null, dll, "alcRenderSamplesSOFT");
            long p = (Long) invoker.invoke(find.invoke(null, dll, "alcLoopbackOpenDeviceSOFT"), long.class, new Object[]{0L});
            if (p == 0) return null;
            Constructor<?> c = Class.forName("org.lwjgl.openal.ALCdevice", true, loader).getDeclaredConstructor(long.class);
            c.setAccessible(true);
            Object d = c.newInstance(p);
            Field f = Class.forName("org.lwjgl.openal.ALC10", true, loader).getDeclaredField("devices");
            f.setAccessible(true);
            @SuppressWarnings("unchecked") Map<Object, Object> known = (Map<Object, Object>) f.get(null);
            synchronized (known) { known.put(p, d); }
            renderer = new Renderer() { public void render(long q, ByteBuffer b, int n) throws Throwable { invoker.invoke(renderSoft, void.class, new Object[]{q, b, n}); } };
            context = false;
            legacyDevice = d;
            device = p;
            start(p);
            Link.log("game sound captured (old version)");
            return d;
        } catch (Throwable t) {
            Link.log("sound not captured, using the normal sound card: " + t);
            return null;
        }
    }

    private static Object legacyDevice;

    public static IntBuffer attributes(Object d, IntBuffer b) { return d == legacyDevice && d != null ? attributes(device, b) : b; }

    private static String library() {
        String folders = System.getProperty("org.lwjgl.librarypath", "") + File.pathSeparator + System.getProperty("java.library.path", "");
        for (String d : folders.split(File.pathSeparator)) for (String n : new String[]{"OpenAL64.dll", "libopenal64.so", "openal.dylib"}) {
            File f = new File(d, n);
            if (!d.isEmpty() && f.isFile()) return f.getAbsolutePath();
        }
        return null;
    }

    private static int[] requested(int[] existing) {
        int[] r = new int[existing.length + 7];
        int[] f = {0x1007, FREQ, 0x1990, 0x1501, 0x1991, 0x1402};
        System.arraycopy(f, 0, r, 0, 6);
        System.arraycopy(existing, 0, r, 6, existing.length);
        return r;
    }

    public static IntBuffer attributes(long p, IntBuffer b) {
        if (p != device || p == 0) return b;
        int[] existing = new int[0];
        if (b != null) { existing = new int[b.remaining()]; b.duplicate().get(existing); existing = withoutZero(existing); }
        int[] v = requested(existing);
        IntBuffer n = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
        n.put(v).flip();
        context = true;
        return n;
    }

    public static int[] attributes(long p, int[] b) {
        if (p != device || p == 0) return b;
        context = true;
        return requested(b == null ? new int[0] : withoutZero(b));
    }

    private static int[] withoutZero(int[] a) {
        int n = 0;
        while (n + 1 < a.length && a[n] != 0) n += 2;
        int[] r = new int[n];
        System.arraycopy(a, 0, r, 0, n);
        return r;
    }

    public static void close(long p) { if (p == device) { device = 0; context = false; } }

    private static void start(final long p) {
        Thread t = new Thread(new Runnable() { public void run() {
            ByteBuffer b = ByteBuffer.allocateDirect(BLOCK * 4).order(ByteOrder.nativeOrder());
            byte[] pcm = new byte[BLOCK * 4];
            long next = System.nanoTime();
            while (device == p) {
                try {
                    if (context) {
                        b.clear();
                        renderer.render(p, b, BLOCK);
                        b.get(pcm);
                        boolean silence = true;
                        for (byte o : pcm) if (o != 0) { silence = false; break; }
                        if (!silence) { if (!listening || !Link.connected) playLocally(pcm); else if (stream) Link.sound(pcm, pcm.length); }
                    }
                    next += BLOCK * 1000000000L / FREQ;
                    long d = next - System.nanoTime();
                    if (d > 0) Thread.sleep(d / 1000000, (int) (d % 1000000));
                    else if (d < -200000000L) next = System.nanoTime();
                } catch (Throwable x) { Link.log("sound stopped: " + x); return; }
            }
        } }, "ModCast-sound");
        t.setDaemon(true);
        t.start();
    }
}
