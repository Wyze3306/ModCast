package modcast.agent;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Link to the ModCast server: images through shared memory, everything else through a local socket. */
public final class Link {
    public static final int SLOTS = 3, SLOT_SIZE = 1920 * 1080 * 4;
    public static final ConcurrentLinkedQueue<int[]> controls = new ConcurrentLinkedQueue<int[]>();
    public static volatile boolean connected;
    private static volatile DataOutputStream out;
    private static MappedByteBuffer memory;
    private static int nextSlot;
    private static long number;

    static void start() {
        Thread t = new Thread(new Runnable() { public void run() { loop(); } }, "ModCast-link");
        t.setDaemon(true);
        t.start();
    }

    private static void loop() {
        while (true) {
            try {
                // Hard-coded address: NeoForge prefers IPv6, and the loopback would become ::1
                Socket s = new Socket(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), Settings.port);
                s.setTcpNoDelay(true);
                DataInputStream e = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                String file = e.readUTF();
                RandomAccessFile f = new RandomAccessFile(new File(file), "rw");
                memory = f.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, (long) SLOTS * SLOT_SIZE);
                f.close();
                out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 1 << 16));
                byte[] d = (new File(System.getProperty("user.dir")).getAbsolutePath() + "\n" + argument("assetsDir") + "\n" + argument("assetIndex")).getBytes("UTF-8");
                synchronized (Link.class) { out.writeByte(4); out.writeInt(d.length); out.write(d); out.flush(); }
                connected = true;
                while (true) {
                    int type = e.readUnsignedByte(), n = e.readUnsignedByte();
                    int[] c = new int[n + 1];
                    c[0] = type;
                    for (int i = 1; i <= n; i++) c[i] = e.readInt();
                    controls.add(c);
                }
            } catch (IOException ex) {
                connected = false;
                out = null;
                controls.add(new int[]{8});
                try { Thread.sleep(1000); } catch (InterruptedException i) { return; }
            }
        }
    }

    /** One value of the game's command line. Only the ones asked for leave the game: the others hold account secrets. */
    private static String argument(String name) {
        String c = System.getProperty("sun.java.command", "") + " --";
        int i = c.indexOf(" --" + name + " ");
        return i < 0 ? "" : c.substring(i + name.length() + 4, c.indexOf(" --", i + 4)).trim();
    }

    /** image: BGRA, first row at the bottom (OpenGL order). */
    static void image(ByteBuffer image, int l, int h, boolean mouseGrabbed, double cx, double cy) {
        MappedByteBuffer m = memory;
        if (m == null || (long) l * h * 4 > SLOT_SIZE) return;
        int c = nextSlot;
        nextSlot = (c + 1) % SLOTS;
        int row = l * 4, base = c * SLOT_SIZE;
        ByteBuffer dst = m.duplicate(), src = image.duplicate();
        for (int y = 0; y < h; y++) {
            src.limit((h - y) * row).position((h - 1 - y) * row);
            dst.limit(base + (y + 1) * row).position(base + y * row);
            dst.put(src);
        }
        DataOutputStream s = out;
        if (s == null) return;
        try {
            synchronized (Link.class) {
                s.writeByte(1); s.writeInt(17 + 8 + 8);
                s.writeInt(c); s.writeInt(l); s.writeInt(h); s.writeLong(number++);
                s.writeBoolean(mouseGrabbed); s.writeInt((int) Math.round(cx)); s.writeInt((int) Math.round(cy)); s.writeInt(0);
                s.flush();
            }
        } catch (IOException ignore) { out = null; }
    }

    /** A sound starts. See SoundEvents. */
    static void sound(int id, boolean loop, boolean streamed, int rate, int channels, int length, short[] shape, float gain, float pitch, float[] at) {
        ByteBuffer b = ByteBuffer.allocate(20 + shape.length * 2 + 20);
        b.put((byte) 1).putInt(id).put((byte) (loop ? 1 : 0)).put((byte) (streamed ? 1 : 0)).put((byte) channels).putInt(rate).putInt(length);
        for (short s : shape) b.putShort(s);
        b.putFloat(gain).putFloat(pitch).putFloat(at[0]).putFloat(at[1]).putFloat(at[2]);
        event(b);
    }
    /** Volume and pitch of a sound that is already playing. */
    static void sound(int id, float gain, float pitch) { ByteBuffer b = ByteBuffer.allocate(13); b.put((byte) 2).putInt(id).putFloat(gain).putFloat(pitch); event(b); }
    /** 3 = stop, 4 = pause, 5 = resume. */
    static void sound(int what, int id) { ByteBuffer b = ByteBuffer.allocate(5); b.put((byte) what).putInt(id); event(b); }

    private static void event(ByteBuffer b) {
        DataOutputStream s = out;
        if (s == null) return;
        try {
            synchronized (Link.class) { s.writeByte(5); s.writeInt(b.position()); s.write(b.array(), 0, b.position()); s.flush(); }
        } catch (IOException ignore) { out = null; }
    }

    static void sound(byte[] pcm, int n) {
        DataOutputStream s = out;
        if (s == null) return;
        try {
            synchronized (Link.class) { s.writeByte(3); s.writeInt(n); s.write(pcm, 0, n); s.flush(); }
        } catch (IOException ignore) { out = null; }
    }

    public static void log(String m) {
        System.out.println("[ModCast] " + m);
        DataOutputStream s = out;
        if (s == null) return;
        try {
            byte[] b = m.getBytes("UTF-8");
            synchronized (Link.class) { s.writeByte(2); s.writeInt(b.length); s.write(b); s.flush(); }
        } catch (IOException ignore) { out = null; }
    }
}
