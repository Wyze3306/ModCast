package modcast;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** The modded Minecraft Java as seen from here: an image, a sound, and commands. */
public final class JavaGame {
    private static final int SLOTS = 3, SLOT_SIZE = 1920 * 1080 * 4;

    public record Image(int slot, int width, int height, long number, boolean mouseGrabbed, int cx, int cy) {}

    /** A sound of the game: what it looks like (see SoundEvents in the agent), and where it comes from around the player. */
    public record Sound(int id, boolean loop, boolean streamed, int rate, int channels, int length, short[] shape, float gain, float pitch, float right, float up, float forward) {}
    public interface SoundListener { void started(Sound s); void changed(int id, float gain, float pitch); void ended(int id); void paused(int id, boolean paused); }

    private final MappedByteBuffer memory;
    private final Path file;
    private final Object imageLock = new Object();
    private volatile Image latest;
    private volatile DataOutputStream out;
    private volatile int width = 1280, height = 720, fps = 60;
    private volatile Path folder, assets;
    private volatile String assetIndex = "";
    private volatile long connectedAt;
    private final List<Runnable> folderListeners = new CopyOnWriteArrayList<>();
    public final List<SoundListener> soundListeners = new CopyOnWriteArrayList<>();
    public final List<Consumer<byte[]>> listeners = new CopyOnWriteArrayList<>();
    public final List<Consumer<Boolean>> connectionListeners = new CopyOnWriteArrayList<>();

    public JavaGame(int port, Path file) throws IOException {
        this.file = file;
        try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "rw")) {
            f.setLength((long) SLOTS * SLOT_SIZE);
            memory = f.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, (long) SLOTS * SLOT_SIZE);
        }
        memory.order(ByteOrder.LITTLE_ENDIAN);
        // Loopback only: nobody but this PC may pretend to be the game
        ServerSocket ss = new ServerSocket(port, 1, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
        Thread.ofPlatform().daemon().name("java-game").start(() -> {
            while (true) {
                try (Socket s = ss.accept()) {
                    s.setTcpNoDelay(true);
                    serve(s);
                } catch (IOException e) {
                    Log.info("Java game disconnected");
                }
                out = null;
                latest = null;
                connectionListeners.forEach(c -> c.accept(false));
            }
        });
    }

    private void serve(Socket s) throws IOException {
        DataOutputStream o = new DataOutputStream(s.getOutputStream());
        o.writeUTF(file.toAbsolutePath().toString());
        connectedAt = System.currentTimeMillis();
        out = o;
        if (players > 0) format(width, height, fps);
        listen();
        Log.info("Java game connected");
        connectionListeners.forEach(c -> c.accept(true));
        DataInputStream e = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
        while (true) {
            int type = e.readUnsignedByte();
            byte[] p = e.readNBytes(e.readInt());
            switch (type) {
                case 1 -> {
                    var b = java.nio.ByteBuffer.wrap(p);
                    int c = b.getInt(), l = b.getInt(), h = b.getInt();
                    long n = b.getLong();
                    boolean grabbed = b.get() != 0;
                    synchronized (imageLock) {
                        latest = new Image(c, l, h, n, grabbed, b.getInt(), b.getInt());
                        imageLock.notifyAll();
                    }
                }
                case 2 -> Log.info("game: " + new String(p, StandardCharsets.UTF_8));
                case 3 -> listeners.forEach(a -> a.accept(p));
                case 4 -> {
                    String[] a = new String(p, StandardCharsets.UTF_8).split("\n", -1);
                    folder = Path.of(a[0]);
                    assets = a.length < 2 || a[1].isEmpty() ? null : folder.resolve(a[1]);
                    assetIndex = a.length < 3 ? "" : a[2];
                    folderListeners.forEach(Runnable::run);
                }
                case 5 -> sound(java.nio.ByteBuffer.wrap(p));
                default -> { }
            }
        }
    }

    private void sound(java.nio.ByteBuffer b) {
        int what = b.get(), id = b.getInt();
        switch (what) {
            case 1 -> {
                boolean loop = b.get() != 0, streamed = b.get() != 0;
                int channels = b.get(), rate = b.getInt(), length = b.getInt();
                short[] shape = new short[16];
                for (int i = 0; i < shape.length; i++) shape[i] = b.getShort();
                Sound s = new Sound(id, loop, streamed, rate, channels, length, shape, b.getFloat(), b.getFloat(), b.getFloat(), b.getFloat(), b.getFloat());
                soundListeners.forEach(l -> l.started(s));
            }
            case 2 -> { float g = b.getFloat(), t = b.getFloat(); soundListeners.forEach(l -> l.changed(id, g, t)); }
            case 3 -> soundListeners.forEach(l -> l.ended(id));
            case 4, 5 -> soundListeners.forEach(l -> l.paused(id, what == 4));
            default -> { }
        }
    }

    public boolean connected() { return out != null; }
    /** Where the launcher keeps Minecraft's own files, or null if it does not say. */
    public Path assets() { return assets; }
    public String assetIndex() { return assetIndex; }
    public void onFolder(Runnable r) { folderListeners.add(r); }
    public Path folder() { return folder; }
    public Image image() { return latest; }
    public int width() { return width; }
    public int height() { return height; }

    /** Waits for a frame other than number, for at most timeout ms. A restarted game counts from zero again, hence "other than". */
    public Image awaitImage(long number, long timeout) throws InterruptedException {
        long end = System.currentTimeMillis() + timeout;
        synchronized (imageLock) {
            while (latest == null || latest.number == number) {
                long d = end - System.currentTimeMillis();
                if (d <= 0) return null;
                imageLock.wait(d);
            }
            return latest;
        }
    }

    /** Copies the image as 0xAARRGGBB. */
    public void copy(Image i, int[] target) {
        IntBuffer b = memory.slice(i.slot * SLOT_SIZE, i.width * i.height * 4).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        b.get(target, 0, i.width * i.height);
    }

    private synchronized void send(int type, int... v) {
        DataOutputStream o = out;
        if (o == null) return;
        try {
            var t = new ByteArrayOutputStream();
            var d = new DataOutputStream(t);
            d.writeByte(type); d.writeByte(v.length);
            for (int x : v) d.writeInt(x);
            o.write(t.toByteArray());
            o.flush();
        } catch (IOException e) { out = null; }
    }

    /** 1 = the sound itself, for browsers; 2 = the list of what is played, for Bedrock. With neither, the sound stays on the PC. */
    public void listen() { send(10, (listeners.isEmpty() ? 0 : 1) | (soundListeners.isEmpty() ? 0 : 2)); }

    private int players;
    private long enteredAt;
    /** While nobody plays remotely, the Java game stays a normal window on the PC. */
    public synchronized int players() { return players; }
    public synchronized void enter() { if (players++ == 0) enteredAt = System.currentTimeMillis(); }
    /** Someone has been looking for a while and the game still sent nothing: it was started too early to be captured. */
    public synchronized boolean noImage() {
        return connected() && players > 0 && latest == null && System.currentTimeMillis() - Math.max(enteredAt, connectedAt) > 15000;
    }
    public synchronized void leave() { if (--players <= 0) { players = 0; send(8); } }

    public void format(int l, int h, int i) { width = l; height = h; fps = i; send(7, l, h, i); }
    public void key(int code, boolean down, int mods) { send(1, code, down ? 1 : 0, mods); }
    public void character(int c) { send(2, c); }
    public void button(int b, boolean down, int mods) { send(3, b, down ? 1 : 0, mods); }
    public void look(double dx, double dy) { send(4, (int) Math.round(dx * 100), (int) Math.round(dy * 100)); }
    public void cursor(double x, double y) { send(5, (int) Math.round(x * 100), (int) Math.round(y * 100)); }
    public void wheel(double dy) { send(6, 0, (int) Math.round(dy * 100)); }
    public void releaseAll() { send(9); }

    public void tap(int code) {
        if (code >= 1000) { click(code - 1000); return; }
        key(code, true, 0);
        Timers.after(60, () -> key(code, false, 0));
    }

    public void click(int b) {
        button(b, true, 0);
        Timers.after(60, () -> button(b, false, 0));
    }

    public void type(String s) { s.codePoints().forEach(this::character); }
}
