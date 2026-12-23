package passerelle.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;

/** Lecture asynchrone de l'image (deux tampons en alternance) pour ne pas freiner le jeu. */
final class Capture {
    private static final int PACK = 0x88EB, PACK_LIE = 0x88ED, FBO_LECTURE = 0x8CA8, FBO_LIE = 0x8CAA, BGRA = 0x80E1, OCTET = 0x1401;
    private final MethodHandle entier, regler, lireVers, tamponLecture, creer, lier, reserver, ouvrir, fermer, lierFbo;
    private final int[] pbo = new int[2];
    private final boolean[] plein = new boolean[2];
    private int l, h, tour;
    /** 0 = tampon projete, 1 = tampon copie, 2 = lecture directe. La plus rapide depend du pilote : on mesure. */
    private int methode = 1;
    private int images, essai = -1;
    private final long[] cout = new long[3];
    private ByteBuffer relais;
    private final MethodHandle copier, lireDirect;

    Capture(ClassLoader cl) throws Throwable {
        entier = m(cl, "GL11", "glGetInteger", int.class);
        regler = m(cl, "GL11", "glPixelStorei", int.class, int.class);
        lireVers = m(cl, "GL11", "glReadPixels", int.class, int.class, int.class, int.class, int.class, int.class, long.class);
        tamponLecture = m(cl, "GL11", "glReadBuffer", int.class);
        creer = m(cl, "GL15", "glGenBuffers");
        lier = m(cl, "GL15", "glBindBuffer", int.class, int.class);
        reserver = m(cl, "GL15", "glBufferData", int.class, long.class, int.class);
        MethodHandle o;
        try { o = m(cl, "GL15", "glMapBuffer", int.class, int.class); }
        catch (NoSuchMethodException ancien) { o = MethodHandles.insertArguments(m(cl, "GL15", "glMapBuffer", int.class, int.class, ByteBuffer.class), 2, (Object) null); }
        ouvrir = o;
        fermer = m(cl, "GL15", "glUnmapBuffer", int.class);
        copier = m(cl, "GL15", "glGetBufferSubData", int.class, long.class, ByteBuffer.class);
        lireDirect = m(cl, "GL11", "glReadPixels", int.class, int.class, int.class, int.class, int.class, int.class, ByteBuffer.class);
        lierFbo = m(cl, "GL30", "glBindFramebuffer", int.class, int.class);
        pbo[0] = (Integer) creer.invoke();
        pbo[1] = (Integer) creer.invoke();
    }

    private static MethodHandle m(ClassLoader cl, String c, String n, Class<?>... p) throws Exception {
        return MethodHandles.publicLookup().unreflect(Class.forName("org.lwjgl.opengl." + c, true, cl).getMethod(n, p));
    }

    void lire(int nl, int nh, boolean pris, double cx, double cy) throws Throwable {
        int ancienPack = (Integer) entier.invoke(PACK_LIE), ancienFbo = (Integer) entier.invoke(FBO_LIE);
        int aligne = (Integer) entier.invoke(0x0D05), rangee = (Integer) entier.invoke(0x0D02);
        int sautL = (Integer) entier.invoke(0x0D03), sautP = (Integer) entier.invoke(0x0D04);
        lierFbo.invoke(FBO_LECTURE, 0);
        int ancienTampon = (Integer) entier.invoke(0x0C02);
        try {
            if (nl != l || nh != h) {
                l = nl; h = nh;
                relais = ByteBuffer.allocateDirect(l * h * 4);
                for (int i = 0; i < 2; i++) {
                    lier.invoke(PACK, pbo[i]);
                    reserver.invoke(PACK, (long) l * h * 4, 0x88E1);
                    plein[i] = false;
                }
            }
            regler.invoke(0x0D05, 4); regler.invoke(0x0D02, 0); regler.invoke(0x0D03, 0); regler.invoke(0x0D04, 0);
            tamponLecture.invoke(0x0405);
            long t0 = System.nanoTime();
            if (methode == 2) {
                lier.invoke(PACK, 0);
                relais.clear();
                lireDirect.invoke(0, 0, l, h, BGRA, OCTET, relais);
                Lien.image(relais, l, h, pris, cx, cy);
            } else {
                lier.invoke(PACK, pbo[tour]);
                lireVers.invoke(0, 0, l, h, BGRA, OCTET, 0L);
                plein[tour] = true;
                tour ^= 1;
                if (plein[tour]) {
                    lier.invoke(PACK, pbo[tour]);
                    if (methode == 1) {
                        relais.clear();
                        copier.invoke(PACK, 0L, relais);
                        Lien.image(relais, l, h, pris, cx, cy);
                    } else {
                        ByteBuffer b = (ByteBuffer) ouvrir.invoke(PACK, 0x88B8);
                        if (b != null) {
                            Lien.image(b, l, h, pris, cx, cy);
                            boolean ok = (Boolean) fermer.invoke(PACK);
                        }
                    }
                }
            }
            choisir(System.nanoTime() - t0);
        } finally {
            tamponLecture.invoke(ancienTampon);
            regler.invoke(0x0D05, aligne); regler.invoke(0x0D02, rangee); regler.invoke(0x0D03, sautL); regler.invoke(0x0D04, sautP);
            lier.invoke(PACK, ancienPack);
            lierFbo.invoke(FBO_LECTURE, ancienFbo);
        }
    }

    /** On compare au debut, puis deux fois plus tard : pendant le chargement du jeu les temps sont trompeurs. */
    private void choisir(long duree) {
        images++;
        if (essai < 0) {
            if (images != 40 && images != 1500 && images != 15000) return;
            java.util.Arrays.fill(cout, Long.MAX_VALUE);
            methode = 0; essai = 0;
            return;
        }
        // Les 3 premieres images de chaque methode chauffent ; ensuite on garde la meilleure de 6
        if (essai >= 3) cout[methode] = Math.min(cout[methode], duree);
        if (++essai < 9) return;
        essai = 0;
        if (++methode < 3) return;
        methode = 0; essai = -1;
        for (int i = 1; i < 3; i++) if (cout[i] < cout[methode]) methode = i;
        Lien.journal(String.format("lecture image, ms par methode : %.1f / %.1f / %.1f -> %d", cout[0] / 1e6, cout[1] / 1e6, cout[2] / 1e6, methode));
    }
}
