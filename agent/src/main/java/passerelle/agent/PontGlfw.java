package passerelle.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.nio.DoubleBuffer;
import java.util.concurrent.ConcurrentHashMap;

/** Minecraft 1.13 a 26.2 (GLFW). Les methodes publiques sont appelees par le code greffe. */
public final class PontGlfw extends Pont {
    private static final PontGlfw MOI = new PontGlfw();
    static volatile ClassLoader chargeur;
    /** Accroche a un jeu deja ouvert : il faut retrouver sa fenetre et ses rappels. */
    static volatile boolean tardif;
    private static final String GLFW = "org.lwjgl.glfw.GLFW";
    private static final int FOCUS = 0x20001, MODE_CURSEUR = 0x33001, CURSEUR_PRIS = 0x34003;

    private static final ConcurrentHashMap<String, Object> rappels = new ConcurrentHashMap<String, Object>();
    private static final ConcurrentHashMap<Class<?>, MethodHandle> appels = new ConcurrentHashMap<Class<?>, MethodHandle>();
    private static volatile long fenetre;
    private static MethodHandle codeTouche, tailleImage, tailleFenetre;

    public static void fenetreCreee(long f) { if (f != 0) fenetre = f; }
    public static int synchro(int i) { return Reglages.cache ? 0 : i; }
    public static void rappel(String type, long f, Object cb) {
        if (cb == null) { if (f == fenetre) rappels.remove(type); return; }
        fenetre = f;
        rappels.put(type, cb);
    }
    public static void modeEntree(long f, int mode, int valeur) { if (mode == MODE_CURSEUR) pris = valeur == CURSEUR_PRIS; }
    public static void curseurPlace(double x, double y) { cx = x; cy = y; }
    public static int etatTouche(int vrai, int t) { return t >= 0 && t < touches.length && touches[t] ? 1 : vrai; }
    public static int etatBouton(int vrai, int b) { return b >= 0 && b < boutons.length && boutons[b] ? 1 : vrai; }
    public static int attribut(int vrai, int a) { return a == FOCUS && pilote ? 1 : vrai; }
    public static void positionCurseur(double[] x, double[] y) {
        if (!pilote) return;
        if (x != null) x[0] = cx;
        if (y != null) y[0] = cy;
    }
    public static void positionCurseur(DoubleBuffer x, DoubleBuffer y) {
        if (!pilote) return;
        if (x != null) x.put(x.position(), cx);
        if (y != null) y.put(y.position(), cy);
    }
    public static void apresEvenements() { MOI.evenements(); }
    public static void avantEchange(long f) {
        if (tardif) { tardif = false; retrouver(f); }
        if (f == fenetre) MOI.image();
    }

    /** GLFW rend l'ancien rappel quand on en pose un autre : on le prend, puis on le remet. */
    private static void retrouver(long f) {
        fenetre = f;
        int n = 0;
        for (String t : new String[]{"Key", "Char", "CharMods", "MouseButton", "CursorPos", "Scroll", "WindowFocus"}) try {
            Method m = Class.forName(GLFW, true, chargeur).getMethod("glfwSet" + t + "Callback", long.class, Class.forName(GLFW + t + "CallbackI", true, chargeur));
            Object cb = m.invoke(null, f, null);
            if (cb == null) continue;
            m.invoke(null, f, cb);
            n++;
        } catch (Throwable x) { Lien.journal("rappel " + t + " introuvable : " + x); }
        try { pris = (Integer) MOI.appel(GLFW, "glfwGetInputMode", long.class, int.class).invoke(f, MODE_CURSEUR) == CURSEUR_PRIS; } catch (Throwable ignore) { }
        Lien.journal("accroche au jeu deja ouvert, " + n + " commandes retrouvees");
    }

    @Override ClassLoader chargeur() { return chargeur; }
    @Override void touche(int t, int action, int mods) throws Throwable {
        if (codeTouche == null) codeTouche = appel(GLFW, "glfwGetKeyScancode", int.class);
        rappeler("Key", t, (Integer) codeTouche.invoke(t), action, mods);
    }
    @Override void caractere(int c) throws Throwable { rappeler("Char", c); rappeler("CharMods", c, 0); }
    @Override void bouton(int b, int action, int mods) throws Throwable { rappeler("MouseButton", b, action, mods); }
    @Override void souris(double dx, double dy) throws Throwable { rappeler("CursorPos", cx, cy); }
    @Override void molette(double x, double y) throws Throwable { rappeler("Scroll", x, y); }
    @Override void garderActif() throws Throwable { rappeler("WindowFocus", true); }
    @Override void taille(int[] t) throws Throwable {
        if (tailleImage == null) tailleImage = appel(GLFW, "glfwGetFramebufferSize", long.class, int[].class, int[].class);
        int[] l = new int[1], h = new int[1];
        tailleImage.invoke(fenetre, l, h);
        t[0] = l[0]; t[1] = h[0];
    }
    @Override void tailler(int l, int h) throws Throwable {
        if (tailleFenetre == null) tailleFenetre = appel(GLFW, "glfwSetWindowSize", long.class, int.class, int.class);
        tailleFenetre.invoke(fenetre, l, h);
    }
    @Override void horsEcran() throws Throwable {
        // Hors de l'ecran plutot que masquee : le pilote graphique continue de dessiner
        appel(GLFW, "glfwSetWindowPos", long.class, int.class, int.class).invoke(fenetre, -8000, 0);
        appel(GLFW, "glfwSwapInterval", int.class).invoke(0);
    }

    /** Appelle le rappel que le jeu (ou un mod) a donne a GLFW. */
    private static void rappeler(String type, Object... args) throws Throwable {
        Object cb = rappels.get(type);
        if (cb == null) return;
        MethodHandle h = appels.get(cb.getClass());
        if (h == null) {
            for (Method m : Class.forName(GLFW + type + "CallbackI", true, chargeur).getMethods()) if (m.getName().equals("invoke")) h = MethodHandles.publicLookup().unreflect(m);
            appels.put(cb.getClass(), h);
        }
        Object[] tout = new Object[args.length + 2];
        tout[0] = cb; tout[1] = fenetre;
        System.arraycopy(args, 0, tout, 2, args.length);
        h.invokeWithArguments(tout);
    }
}
