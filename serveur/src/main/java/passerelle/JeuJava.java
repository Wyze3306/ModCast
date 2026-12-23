package passerelle;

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

/** Le Minecraft Java modde, vu d'ici : une image, un son, et des commandes. */
public final class JeuJava {
    private static final int CASES = 3, TAILLE_CASE = 1920 * 1080 * 4;

    public record Image(int caseMemoire, int largeur, int hauteur, long numero, boolean curseurPris, int cx, int cy) {}

    private final MappedByteBuffer memoire;
    private final Path fichier;
    private final Object verrouImage = new Object();
    private volatile Image derniere;
    private volatile DataOutputStream sortie;
    private volatile int largeur = 1280, hauteur = 720, ips = 60;
    private volatile Path dossier;
    public final List<Consumer<byte[]>> auditeurs = new CopyOnWriteArrayList<>();
    public final List<Consumer<Boolean>> connexions = new CopyOnWriteArrayList<>();

    public JeuJava(int port, Path fichier) throws IOException {
        this.fichier = fichier;
        try (RandomAccessFile f = new RandomAccessFile(fichier.toFile(), "rw")) {
            f.setLength((long) CASES * TAILLE_CASE);
            memoire = f.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, (long) CASES * TAILLE_CASE);
        }
        memoire.order(ByteOrder.LITTLE_ENDIAN);
        // Boucle locale seulement : personne d'autre que ce PC ne doit pouvoir se faire passer pour le jeu
        ServerSocket ss = new ServerSocket(port, 1, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
        Thread.ofPlatform().daemon().name("jeu-java").start(() -> {
            while (true) {
                try (Socket s = ss.accept()) {
                    s.setTcpNoDelay(true);
                    servir(s);
                } catch (IOException e) {
                    Journal.info("jeu Java deconnecte");
                }
                sortie = null;
                derniere = null;
                connexions.forEach(c -> c.accept(false));
            }
        });
    }

    private void servir(Socket s) throws IOException {
        DataOutputStream o = new DataOutputStream(s.getOutputStream());
        o.writeUTF(fichier.toAbsolutePath().toString());
        sortie = o;
        if (joueurs > 0) format(largeur, hauteur, ips);
        ecouter();
        Journal.info("jeu Java connecte");
        connexions.forEach(c -> c.accept(true));
        DataInputStream e = new DataInputStream(new BufferedInputStream(s.getInputStream(), 1 << 16));
        while (true) {
            int type = e.readUnsignedByte();
            byte[] p = e.readNBytes(e.readInt());
            switch (type) {
                case 1 -> {
                    var b = java.nio.ByteBuffer.wrap(p);
                    int c = b.getInt(), l = b.getInt(), h = b.getInt();
                    long n = b.getLong();
                    boolean pris = b.get() != 0;
                    synchronized (verrouImage) {
                        derniere = new Image(c, l, h, n, pris, b.getInt(), b.getInt());
                        verrouImage.notifyAll();
                    }
                }
                case 2 -> Journal.info("jeu : " + new String(p, StandardCharsets.UTF_8));
                case 3 -> auditeurs.forEach(a -> a.accept(p));
                case 4 -> dossier = Path.of(new String(p, StandardCharsets.UTF_8));
                default -> { }
            }
        }
    }

    public boolean connecte() { return sortie != null; }
    public Path dossier() { return dossier; }
    public Image image() { return derniere; }
    public int largeur() { return largeur; }
    public int hauteur() { return hauteur; }

    /** Attend une autre image que numero, au plus delai ms. Un jeu relance repart de zero : on compare donc avec "different". */
    public Image attendre(long numero, long delai) throws InterruptedException {
        long fin = System.currentTimeMillis() + delai;
        synchronized (verrouImage) {
            while (derniere == null || derniere.numero == numero) {
                long d = fin - System.currentTimeMillis();
                if (d <= 0) return null;
                verrouImage.wait(d);
            }
            return derniere;
        }
    }

    /** Copie l'image en 0xAARRGGBB. */
    public void copier(Image i, int[] vers) {
        IntBuffer b = memoire.slice(i.caseMemoire * TAILLE_CASE, i.largeur * i.hauteur * 4).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        b.get(vers, 0, i.largeur * i.hauteur);
    }

    private synchronized void envoyer(int type, int... v) {
        DataOutputStream o = sortie;
        if (o == null) return;
        try {
            var t = new ByteArrayOutputStream();
            var d = new DataOutputStream(t);
            d.writeByte(type); d.writeByte(v.length);
            for (int x : v) d.writeInt(x);
            o.write(t.toByteArray());
            o.flush();
        } catch (IOException e) { sortie = null; }
    }

    /** Son envoye a distance seulement si quelqu'un l'ecoute ; sinon il reste sur le PC. */
    public void ecouter() { envoyer(10, auditeurs.isEmpty() ? 0 : 1); }

    private int joueurs;
    /** Tant que personne ne joue a distance, le jeu Java reste une fenetre normale sur le PC. */
    public synchronized int joueurs() { return joueurs; }
    public synchronized void arrive() { joueurs++; }
    public synchronized void part() { if (--joueurs <= 0) { joueurs = 0; envoyer(8); } }

    public void format(int l, int h, int i) { largeur = l; hauteur = h; ips = i; envoyer(7, l, h, i); }
    public void touche(int code, boolean enfoncee, int mods) { envoyer(1, code, enfoncee ? 1 : 0, mods); }
    public void caractere(int c) { envoyer(2, c); }
    public void bouton(int b, boolean enfonce, int mods) { envoyer(3, b, enfonce ? 1 : 0, mods); }
    public void regarder(double dx, double dy) { envoyer(4, (int) Math.round(dx * 100), (int) Math.round(dy * 100)); }
    public void curseur(double x, double y) { envoyer(5, (int) Math.round(x * 100), (int) Math.round(y * 100)); }
    public void molette(double dy) { envoyer(6, 0, (int) Math.round(dy * 100)); }
    public void toutRelacher() { envoyer(9); }

    public void taper(int code) {
        if (code >= 1000) { cliquer(code - 1000); return; }
        touche(code, true, 0);
        Minuteur.dans(60, () -> touche(code, false, 0));
    }

    public void cliquer(int b) {
        bouton(b, true, 0);
        Minuteur.dans(60, () -> bouton(b, false, 0));
    }

    public void ecrire(String s) { s.codePoints().forEach(this::caractere); }
}
