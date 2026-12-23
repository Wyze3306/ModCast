package passerelle.agent;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayDeque;

/** Minecraft 1.12 et avant (LWJGL 2) : le jeu vient chercher ses evenements un par un, on y melange les notres. */
public final class PontAncien extends Pont {
    private static final PontAncien MOI = new PontAncien();
    static volatile ClassLoader chargeur;
    private static final String L = "org.lwjgl.";

    private static final class Frappe { int code; char lettre; boolean enfoncee, repetee; }
    private static final class Geste { int bouton = -1, x, y, dx, dy, molette; boolean enfonce; }
    private static final ArrayDeque<Frappe> frappes = new ArrayDeque<Frappe>();
    private static final ArrayDeque<Geste> gestes = new ArrayDeque<Geste>();
    private static final boolean[] codes = new boolean[256];
    /** L'etat tel que le jeu le connait d'apres les evenements qu'il a deja lus : un clic tres court ne doit pas lui echapper. */
    private static final boolean[] codesLus = new boolean[256], boutonsLus = new boolean[16];
    /** L'evenement en cours, ou null si c'est un vrai evenement du PC. */
    private static Frappe frappe;
    private static Geste geste;
    private static double resteX, resteY;
    private static int resteMolette, hauteurFenetre = 1, vouluL, vouluH, essais;
    private static MethodHandle largeur, hauteur;

    public static void avantEchange() { MOI.image(); }

    // ---- clavier
    public static boolean clavierSuivant(boolean vrai) {
        MOI.evenements();
        frappe = null;
        if (vrai) return true;
        frappe = frappes.poll();
        if (frappe != null) codesLus[frappe.code] = frappe.enfoncee;
        return frappe != null;
    }
    public static int codeFrappe(int vrai) { return frappe == null ? vrai : frappe.code; }
    public static char lettreFrappe(char vrai) { return frappe == null ? vrai : frappe.lettre; }
    public static boolean etatFrappe(boolean vrai) { return frappe == null ? vrai : frappe.enfoncee; }
    public static boolean repetition(boolean vrai) { return frappe == null ? vrai : frappe.repetee; }
    public static boolean toucheEnfoncee(boolean vrai, int c) { return vrai || c >= 0 && c < 256 && (enRetard(frappe != null, frappes.size()) ? codesLus : codes)[c]; }
    private static boolean enRetard(boolean enCours, int attente) { return (enCours || attente > 0) && attente < 100; }

    // ---- souris
    public static boolean sourisSuivante(boolean vrai) {
        MOI.evenements();
        geste = null;
        if (vrai) return true;
        geste = gestes.poll();
        if (geste != null && geste.bouton >= 0) boutonsLus[geste.bouton] = geste.enfonce;
        return geste != null;
    }
    public static int boutonGeste(int vrai) { return geste == null ? vrai : geste.bouton; }
    public static boolean etatGeste(boolean vrai) { return geste == null ? vrai : geste.enfonce; }
    public static int xGeste(int vrai) { return geste == null ? vrai : geste.x; }
    public static int yGeste(int vrai) { return geste == null ? vrai : geste.y; }
    public static int dxGeste(int vrai) { return geste == null ? vrai : geste.dx; }
    public static int dyGeste(int vrai) { return geste == null ? vrai : geste.dy; }
    public static int moletteGeste(int vrai) { return geste == null ? vrai : geste.molette; }
    public static int x(int vrai) { return pilote ? (int) cx : vrai; }
    public static int y(int vrai) { return pilote ? hauteurFenetre - 1 - (int) cy : vrai; }
    /** Le jeu lit "de combien la souris a bouge depuis la derniere fois" : on rend notre part, une seule fois. */
    public static int dx(int vrai) { MOI.evenements(); int n = (int) resteX; resteX -= n; return vrai + n; }
    public static int dy(int vrai) { int n = (int) resteY; resteY -= n; return vrai - n; }
    public static int dmolette(int vrai) { int n = resteMolette; resteMolette = 0; return vrai + n; }
    public static boolean boutonEnfonce(boolean vrai, int b) { return vrai || b >= 0 && b < boutons.length && (enRetard(geste != null, gestes.size()) ? boutonsLus : boutons)[b]; }
    public static void sourisPrise(boolean oui) {
        if (oui != pris) { resteX = 0; resteY = 0; resteMolette = 0; }
        pris = oui;
    }
    public static void curseurPlace(int x, int y) { cx = x; cy = hauteurFenetre - 1 - y; }
    public static boolean actif(boolean vrai) { return vrai || pilote; }

    @Override ClassLoader chargeur() { return chargeur; }
    @Override void touche(int t, int action, int mods) {
        int c = Codes.ANCIEN[t];
        if (c == 0) return;
        codes[c] = action != 0;
        Frappe f = new Frappe();
        f.code = c; f.enfoncee = action != 0; f.repetee = action == 2;
        ajouter(frappes, f);
    }
    /** Si personne ne lit (jeu fige, mod special), on n'entasse pas sans fin. */
    private static <T> void ajouter(ArrayDeque<T> file, T e) { if (file.size() > 500) file.poll(); file.add(e); }
    @Override void caractere(int c) {
        for (char x : Character.toChars(c)) {
            Frappe f = new Frappe();
            f.lettre = x; f.enfoncee = true;
            ajouter(frappes, f);
        }
    }
    private static Geste nouveau() { Geste g = new Geste(); g.x = (int) cx; g.y = hauteurFenetre - 1 - (int) cy; return g; }
    @Override void bouton(int b, int action, int mods) { Geste g = nouveau(); g.bouton = b; g.enfonce = action != 0; ajouter(gestes, g); }
    @Override void souris(double dx, double dy) {
        if (pris) { resteX += dx; resteY += dy; return; }
        Geste g = nouveau();
        g.dx = (int) dx; g.dy = (int) -dy;
        ajouter(gestes, g);
    }
    @Override void molette(double x, double y) {
        Geste g = nouveau();
        g.molette = (int) Math.round(y * 120);
        resteMolette += g.molette;
        ajouter(gestes, g);
    }
    @Override void garderActif() throws Throwable { if (essais > 0) ajuster(); }
    @Override void taille(int[] t) throws Throwable {
        if (largeur == null) {
            largeur = appel(L + "opengl.Display", "getWidth");
            hauteur = appel(L + "opengl.Display", "getHeight");
            try { pris = (Boolean) appel(L + "input.Mouse", "isGrabbed").invoke(); } catch (Throwable ignore) { }
        }
        t[0] = (Integer) largeur.invoke(); t[1] = (Integer) hauteur.invoke();
        hauteurFenetre = Math.max(1, t[1]);
    }
    @Override void tailler(int l, int h) { vouluL = l; vouluH = h; essais = 5; }

    /** LWJGL 2 n'a pas de "change la taille" : on passe par Windows, en corrigeant selon les bords obtenus. */
    private static void ajuster() throws Throwable {
        essais--;
        int[] t = new int[2];
        MOI.taille(t);
        if (t[0] == vouluL && t[1] == vouluH) { essais = 0; return; }
        Class<?> display = Class.forName(L + "opengl.Display", true, chargeur);
        if ((Boolean) display.getMethod("isFullscreen").invoke(null)) { essais = 0; return; }
        Field impl = display.getDeclaredField("display_impl");
        impl.setAccessible(true);
        Object w = impl.get(null);
        if (!w.getClass().getSimpleName().equals("WindowsDisplay")) { essais = 0; return; }
        Field poignee = w.getClass().getDeclaredField("hwnd");
        poignee.setAccessible(true);
        long hwnd = poignee.getLong(w);
        IntBuffer r = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asIntBuffer();
        Method lire = w.getClass().getDeclaredMethod("getWindowRect", long.class, IntBuffer.class);
        lire.setAccessible(true);
        lire.invoke(w, hwnd, r);
        Method poser = w.getClass().getDeclaredMethod("setWindowPos", long.class, long.class, int.class, int.class, int.class, int.class, long.class);
        poser.setAccessible(true);
        // Sans changer la place, l'ordre des fenetres ni le focus
        poser.invoke(null, hwnd, 0L, 0, 0, r.get(2) - r.get(0) + vouluL - t[0], r.get(3) - r.get(1) + vouluH - t[1], (long) (0x2 | 0x4 | 0x10));
    }
}
