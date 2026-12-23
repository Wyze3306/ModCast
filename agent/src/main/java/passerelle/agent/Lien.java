package passerelle.agent;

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

/** Liaison avec le logiciel : images par memoire partagee, le reste par une prise locale. */
public final class Lien {
    public static final int CASES = 3, TAILLE_CASE = 1920 * 1080 * 4;
    public static final ConcurrentLinkedQueue<int[]> commandes = new ConcurrentLinkedQueue<int[]>();
    public static volatile boolean connecte;
    private static volatile DataOutputStream sortie;
    private static MappedByteBuffer memoire;
    private static int caseSuivante;
    private static long numero;

    static void demarrer() {
        Thread t = new Thread(new Runnable() { public void run() { boucle(); } }, "Passerelle-lien");
        t.setDaemon(true);
        t.start();
    }

    private static void boucle() {
        while (true) {
            try {
                // Adresse ecrite en dur : NeoForge fait preferer IPv6, et la boucle locale devient ::1
                Socket s = new Socket(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), Reglages.port);
                s.setTcpNoDelay(true);
                DataInputStream e = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                String fichier = e.readUTF();
                RandomAccessFile f = new RandomAccessFile(new File(fichier), "rw");
                memoire = f.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, (long) CASES * TAILLE_CASE);
                f.close();
                sortie = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 1 << 16));
                byte[] d = new File(System.getProperty("user.dir")).getAbsolutePath().getBytes("UTF-8");
                synchronized (Lien.class) { sortie.writeByte(4); sortie.writeInt(d.length); sortie.write(d); sortie.flush(); }
                connecte = true;
                while (true) {
                    int type = e.readUnsignedByte(), n = e.readUnsignedByte();
                    int[] c = new int[n + 1];
                    c[0] = type;
                    for (int i = 1; i <= n; i++) c[i] = e.readInt();
                    commandes.add(c);
                }
            } catch (IOException ex) {
                connecte = false;
                sortie = null;
                commandes.add(new int[]{8});
                try { Thread.sleep(1000); } catch (InterruptedException i) { return; }
            }
        }
    }

    /** image : BGRA, premiere ligne en bas (ordre OpenGL). */
    static void image(ByteBuffer image, int l, int h, boolean curseurPris, double cx, double cy) {
        MappedByteBuffer m = memoire;
        if (m == null || (long) l * h * 4 > TAILLE_CASE) return;
        int c = caseSuivante;
        caseSuivante = (c + 1) % CASES;
        int ligne = l * 4, base = c * TAILLE_CASE;
        ByteBuffer dst = m.duplicate(), src = image.duplicate();
        for (int y = 0; y < h; y++) {
            src.limit((h - y) * ligne).position((h - 1 - y) * ligne);
            dst.limit(base + (y + 1) * ligne).position(base + y * ligne);
            dst.put(src);
        }
        DataOutputStream s = sortie;
        if (s == null) return;
        try {
            synchronized (Lien.class) {
                s.writeByte(1); s.writeInt(17 + 8 + 8);
                s.writeInt(c); s.writeInt(l); s.writeInt(h); s.writeLong(numero++);
                s.writeBoolean(curseurPris); s.writeInt((int) Math.round(cx)); s.writeInt((int) Math.round(cy)); s.writeInt(0);
                s.flush();
            }
        } catch (IOException ignore) { sortie = null; }
    }

    static void son(byte[] pcm, int n) {
        DataOutputStream s = sortie;
        if (s == null) return;
        try {
            synchronized (Lien.class) { s.writeByte(3); s.writeInt(n); s.write(pcm, 0, n); s.flush(); }
        } catch (IOException ignore) { sortie = null; }
    }

    public static void journal(String m) {
        System.out.println("[Passerelle] " + m);
        DataOutputStream s = sortie;
        if (s == null) return;
        try {
            byte[] b = m.getBytes("UTF-8");
            synchronized (Lien.class) { s.writeByte(2); s.writeInt(b.length); s.write(b); s.flush(); }
        } catch (IOException ignore) { sortie = null; }
    }
}
