package passerelle.agent;

import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** Minecraft 26.3 et plus (SDL 3) : nos commandes entrent dans la vraie file d'evenements de SDL. */
public final class PontSdl extends Pont {
    private static final PontSdl MOI = new PontSdl();
    static volatile ClassLoader chargeur;
    private static final String S = "org.lwjgl.sdl.SDL";
    private static final int TOUCHE = 0x300, TEXTE = 0x303, MOUVEMENT = 0x400, BOUTON = 0x401, MOLETTE = 0x403, FOCUS = 0x20E;
    private static final long FENETRE_ACTIVE = 0x200 | 0x400;
    private static final int[] BOUTONS = {1, 3, 2, 4, 5};

    private static volatile long fenetre;
    private static int numero;
    private static ByteBuffer evenement;
    private static long adresse;
    private static MethodHandle pousser, codeTouche, clavier, taille, tailler, position;
    /** SDL garde l'adresse du texte sans le copier : il doit vivre jusqu'a ce que le jeu l'ait lu. */
    private static final ByteBuffer[] TEXTES = new ByteBuffer[256];
    private static int rangTexte;

    public static void avantEchange(long f) {
        if (f != fenetre) { fenetre = f; numero = 0; }
        MOI.image();
    }
    public static void avantLecture() { if (fenetre != 0) MOI.evenements(); }
    public static void souriPrise(boolean oui) { pris = oui; }
    /** Vrai = on empeche le jeu de deplacer la vraie souris du PC pendant qu'on joue a distance. */
    public static boolean curseurPlace(float x, float y) { cx = x; cy = y; return pilote; }
    public static long drapeaux(long vrai) { return pilote ? vrai | FENETRE_ACTIVE : vrai; }
    public static int etatSouris(int vrai, FloatBuffer x, FloatBuffer y) { return poser(vrai, x, y, 0, 0); }
    public static int etatSourisEcran(int vrai, FloatBuffer x, FloatBuffer y) {
        if (!pilote) return vrai;
        try {
            if (position == null) position = MOI.appel(S + "Video", "SDL_GetWindowPosition", long.class, IntBuffer.class, IntBuffer.class);
            IntBuffer px = entier(), py = entier();
            position.invoke(fenetre, px, py);
            return poser(vrai, x, y, px.get(0), py.get(0));
        } catch (Throwable t) { return vrai; }
    }
    private static int poser(int vrai, FloatBuffer x, FloatBuffer y, int dx, int dy) {
        if (!pilote) return vrai;
        if (x != null) x.put(x.position(), (float) cx + dx);
        if (y != null) y.put(y.position(), (float) cy + dy);
        for (int i = 0; i < BOUTONS.length; i++) if (boutons[i]) vrai |= 1 << BOUTONS[i] - 1;
        return vrai;
    }
    /** On ne sait lire que les images OpenGL : si Vulkan dit non, Minecraft prend OpenGL tout seul. */
    public static boolean sansVulkan() { Lien.journal("Vulkan refuse, Minecraft va prendre OpenGL"); return true; }
    public static int synchro(int i) { return Reglages.cache ? 0 : i; }

    private static IntBuffer entier() { return ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).asIntBuffer(); }

    private static void preparer(int type) throws Throwable {
        if (pousser == null) {
            evenement = ByteBuffer.allocateDirect(128).order(ByteOrder.nativeOrder());
            adresse = (Long) MOI.appel("org.lwjgl.system.MemoryUtil", "memAddress", ByteBuffer.class).invoke(evenement);
            pousser = MOI.appel(S + "Events", "nSDL_PushEvent", long.class);
        }
        if (numero == 0) numero = (Integer) MOI.appel(S + "Video", "SDL_GetWindowID", long.class).invoke(fenetre);
        for (int i = 0; i < 128; i += 8) evenement.putLong(i, 0);
        evenement.putInt(0, type).putLong(8, System.nanoTime()).putInt(16, numero);
    }
    private static void envoyer() throws Throwable { boolean ok = (Boolean) pousser.invoke(adresse); }

    @Override ClassLoader chargeur() { return chargeur; }
    @Override void touche(int t, int action, int mods) throws Throwable {
        int s = Codes.SDL[t];
        if (s == 0) return;
        if (codeTouche == null) {
            codeTouche = appel(S + "Keyboard", "SDL_GetKeyFromScancode", int.class, short.class, boolean.class);
            clavier = appel(S + "Keyboard", "SDL_GetKeyboardState");
        }
        // Le jeu lit aussi l'etat du clavier directement dans la memoire de SDL
        ByteBuffer k = (ByteBuffer) clavier.invoke();
        if (k != null && s < k.capacity()) k.put(s, (byte) (action != 0 ? 1 : 0));
        short m = (short) ((mods & 1) != 0 ? 1 : 0);
        if ((mods & 2) != 0) m |= 0x40;
        if ((mods & 4) != 0) m |= 0x100;
        int code = (Integer) codeTouche.invoke(s, (short) 0, true);
        preparer(TOUCHE + (action == 0 ? 1 : 0));
        evenement.putInt(24, s).putInt(28, code).putShort(32, m).put(36, (byte) (action != 0 ? 1 : 0)).put(37, (byte) (action == 2 ? 1 : 0));
        envoyer();
    }
    @Override void caractere(int c) throws Throwable {
        byte[] o = new String(Character.toChars(c)).getBytes("UTF-8");
        ByteBuffer t = ByteBuffer.allocateDirect(o.length + 1).order(ByteOrder.nativeOrder());
        t.put(o).put((byte) 0).flip();
        TEXTES[rangTexte++ & 255] = t;
        long a = (Long) appel("org.lwjgl.system.MemoryUtil", "memAddress", ByteBuffer.class).invoke(t);
        preparer(TEXTE);
        evenement.putLong(24, a);
        envoyer();
    }
    @Override void bouton(int b, int action, int mods) throws Throwable {
        if (b >= BOUTONS.length) return;
        preparer(BOUTON + (action == 0 ? 1 : 0));
        evenement.put(24, (byte) BOUTONS[b]).put(25, (byte) (action != 0 ? 1 : 0)).put(26, (byte) 1).putFloat(28, (float) cx).putFloat(32, (float) cy);
        envoyer();
    }
    @Override void souris(double dx, double dy) throws Throwable {
        preparer(MOUVEMENT);
        evenement.putFloat(28, (float) cx).putFloat(32, (float) cy).putFloat(36, (float) dx).putFloat(40, (float) dy);
        envoyer();
    }
    @Override void molette(double x, double y) throws Throwable {
        preparer(MOLETTE);
        evenement.putFloat(24, (float) x).putFloat(28, (float) y).putFloat(36, (float) cx).putFloat(40, (float) cy).putInt(44, (int) x).putInt(48, (int) y);
        envoyer();
    }
    @Override void garderActif() throws Throwable { preparer(FOCUS); envoyer(); }
    @Override void taille(int[] t) throws Throwable {
        if (taille == null) taille = appel(S + "Video", "SDL_GetWindowSizeInPixels", long.class, IntBuffer.class, IntBuffer.class);
        IntBuffer l = entier(), h = entier();
        taille.invoke(fenetre, l, h);
        t[0] = l.get(0); t[1] = h.get(0);
    }
    @Override void tailler(int l, int h) throws Throwable {
        if (tailler == null) tailler = appel(S + "Video", "SDL_SetWindowSize", long.class, int.class, int.class);
        tailler.invoke(fenetre, l, h);
    }
    @Override void horsEcran() throws Throwable { appel(S + "Video", "SDL_SetWindowPosition", long.class, int.class, int.class).invoke(fenetre, -8000, 0); }
}
