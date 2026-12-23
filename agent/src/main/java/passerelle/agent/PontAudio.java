package passerelle.agent;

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

/** Remplace la carte son par le peripherique "boucle" d'OpenAL Soft : on recupere exactement le son du jeu. */
public final class PontAudio {
    private static final int FREQ = 48000, BLOC = 960;
    private static volatile long peripherique;
    private static volatile boolean contexte;
    private static volatile Rendu rendu;

    private interface Rendu { void rendre(long p, ByteBuffer b, int n) throws Throwable; }

    static volatile ClassLoader chargeur;
    /** Quelqu'un ecoute-t-il a distance ? Sinon le son reste sur les haut-parleurs du PC. */
    static volatile boolean ecoute;
    private static long dernierChangement;
    private static SourceDataLine hautParleur;

    /**
     * Minecraft demande sans arret "la carte son est-elle encore la ?" (1.19 et plus) et rouvre le son si non.
     * On repond non une fois quand il faut passer du PC au telephone ou l'inverse.
     */
    public static int etat(int vrai, int question) {
        if (question != 0x313) return vrai;
        boolean voulu = Lien.connecte && ecoute, ici = peripherique != 0;
        if (voulu == ici || System.currentTimeMillis() - dernierChangement < 5000) return vrai;
        dernierChangement = System.currentTimeMillis();
        return 0;
    }

    /** Avant la 1.19, le jeu n'ouvre le son qu'une fois : on capte toujours, et on rejoue nous-memes sur le PC. */
    private static boolean ancien() {
        try {
            String[] v = ((String) Class.forName("org.lwjgl.Version", true, chargeur).getMethod("getVersion").invoke(null)).split("[. ]");
            return Integer.parseInt(v[0]) * 100 + Integer.parseInt(v[1]) < 303;
        } catch (Throwable t) { return false; }
    }

    private static void rejouer(byte[] pcm) {
        try {
            if (hautParleur == null) {
                AudioFormat f = new AudioFormat(FREQ, 16, 2, true, false);
                hautParleur = AudioSystem.getSourceDataLine(f);
                hautParleur.open(f, BLOC * 4 * 4);
                hautParleur.start();
            }
            if (hautParleur.available() >= pcm.length) hautParleur.write(pcm, 0, pcm.length);
        } catch (Throwable t) { hautParleur = null; }
    }

    public static long ouvrir() {
        if (!Lien.connecte || !ecoute && !ancien()) return 0;
        try {
            Class<?> boucle = Class.forName("org.lwjgl.openal.SOFTLoopback", true, chargeur);
            long p = (Long) boucle.getMethod("alcLoopbackOpenDeviceSOFT", ByteBuffer.class).invoke(null, (Object) null);
            if (p == 0) return 0;
            final MethodHandle h = MethodHandles.publicLookup().unreflect(boucle.getMethod("alcRenderSamplesSOFT", long.class, ByteBuffer.class, int.class));
            rendu = new Rendu() { public void rendre(long d, ByteBuffer b, int n) throws Throwable { h.invoke(d, b, n); } };
            contexte = false;
            peripherique = p;
            demarrer(p);
            Lien.journal("son du jeu capte");
            return p;
        } catch (Throwable t) {
            Lien.journal("son non capte, carte son normale : " + t);
            return 0;
        }
    }

    /** Minecraft 1.12 et avant : LWJGL 2 ne connait pas la "boucle", mais son OpenAL Soft si. On l'appelle par JNA, livre avec le jeu. */
    public static Object ouvrirAncien() {
        if (!Lien.connecte) return null;
        try {
            Class<?> fonction = Class.forName("com.sun.jna.Function", true, chargeur);
            Method trouver = fonction.getMethod("getFunction", String.class, String.class);
            final Method appeler = fonction.getMethod("invoke", Class.class, Object[].class);
            String dll = bibliotheque();
            if (dll == null) return null;
            final Object rendreSoft = trouver.invoke(null, dll, "alcRenderSamplesSOFT");
            long p = (Long) appeler.invoke(trouver.invoke(null, dll, "alcLoopbackOpenDeviceSOFT"), long.class, new Object[]{0L});
            if (p == 0) return null;
            Constructor<?> c = Class.forName("org.lwjgl.openal.ALCdevice", true, chargeur).getDeclaredConstructor(long.class);
            c.setAccessible(true);
            Object d = c.newInstance(p);
            Field f = Class.forName("org.lwjgl.openal.ALC10", true, chargeur).getDeclaredField("devices");
            f.setAccessible(true);
            @SuppressWarnings("unchecked") Map<Object, Object> connus = (Map<Object, Object>) f.get(null);
            synchronized (connus) { connus.put(p, d); }
            rendu = new Rendu() { public void rendre(long q, ByteBuffer b, int n) throws Throwable { appeler.invoke(rendreSoft, void.class, new Object[]{q, b, n}); } };
            contexte = false;
            ancienPeripherique = d;
            peripherique = p;
            demarrer(p);
            Lien.journal("son du jeu capte (ancienne version)");
            return d;
        } catch (Throwable t) {
            Lien.journal("son non capte, carte son normale : " + t);
            return null;
        }
    }

    private static Object ancienPeripherique;

    public static IntBuffer attributs(Object d, IntBuffer b) { return d == ancienPeripherique && d != null ? attributs(peripherique, b) : b; }

    private static String bibliotheque() {
        String dossiers = System.getProperty("org.lwjgl.librarypath", "") + File.pathSeparator + System.getProperty("java.library.path", "");
        for (String d : dossiers.split(File.pathSeparator)) for (String n : new String[]{"OpenAL64.dll", "libopenal64.so", "openal.dylib"}) {
            File f = new File(d, n);
            if (!d.isEmpty() && f.isFile()) return f.getAbsolutePath();
        }
        return null;
    }

    private static int[] demandes(int[] deja) {
        int[] r = new int[deja.length + 7];
        int[] f = {0x1007, FREQ, 0x1990, 0x1501, 0x1991, 0x1402};
        System.arraycopy(f, 0, r, 0, 6);
        System.arraycopy(deja, 0, r, 6, deja.length);
        return r;
    }

    public static IntBuffer attributs(long p, IntBuffer b) {
        if (p != peripherique || p == 0) return b;
        int[] deja = new int[0];
        if (b != null) { deja = new int[b.remaining()]; b.duplicate().get(deja); deja = sansZero(deja); }
        int[] v = demandes(deja);
        IntBuffer n = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
        n.put(v).flip();
        contexte = true;
        return n;
    }

    public static int[] attributs(long p, int[] b) {
        if (p != peripherique || p == 0) return b;
        contexte = true;
        return demandes(b == null ? new int[0] : sansZero(b));
    }

    private static int[] sansZero(int[] a) {
        int n = 0;
        while (n + 1 < a.length && a[n] != 0) n += 2;
        int[] r = new int[n];
        System.arraycopy(a, 0, r, 0, n);
        return r;
    }

    public static void fermer(long p) { if (p == peripherique) { peripherique = 0; contexte = false; } }

    private static void demarrer(final long p) {
        Thread t = new Thread(new Runnable() { public void run() {
            ByteBuffer b = ByteBuffer.allocateDirect(BLOC * 4).order(ByteOrder.nativeOrder());
            byte[] pcm = new byte[BLOC * 4];
            long suivant = System.nanoTime();
            while (peripherique == p) {
                try {
                    if (contexte) {
                        b.clear();
                        rendu.rendre(p, b, BLOC);
                        b.get(pcm);
                        boolean silence = true;
                        for (byte o : pcm) if (o != 0) { silence = false; break; }
                        if (!silence) { if (ecoute && Lien.connecte) Lien.son(pcm, pcm.length); else rejouer(pcm); }
                    }
                    suivant += BLOC * 1000000000L / FREQ;
                    long d = suivant - System.nanoTime();
                    if (d > 0) Thread.sleep(d / 1000000, (int) (d % 1000000));
                    else if (d < -200000000L) suivant = System.nanoTime();
                } catch (Throwable x) { Lien.journal("son arrete : " + x); return; }
            }
        } }, "Passerelle-son");
        t.setDaemon(true);
        t.start();
    }
}
