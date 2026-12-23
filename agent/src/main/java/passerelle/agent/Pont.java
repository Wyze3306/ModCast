package passerelle.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/** Ce que toutes les generations de Minecraft ont en commun : une fenetre, une image, un clavier et une souris. */
abstract class Pont {
    static final boolean[] touches = new boolean[400], boutons = new boolean[16];
    /** pris = le jeu tient la souris (on joue) ; pilote = quelqu'un commande a distance. */
    static volatile boolean pris, pilote;
    static double cx, cy;

    private int largeur, hauteur;
    private boolean verifier = true;
    private Capture capture;
    private long prochaine, finPrecedente = System.nanoTime(), bilan, travail;
    private int comptees;

    abstract ClassLoader chargeur();
    abstract void touche(int t, int action, int mods) throws Throwable;
    abstract void caractere(int c) throws Throwable;
    abstract void bouton(int b, int action, int mods) throws Throwable;
    /** cx et cy sont deja a jour. */
    abstract void souris(double dx, double dy) throws Throwable;
    abstract void molette(double x, double y) throws Throwable;
    /** Fenetre en arriere-plan : sans cela, le jeu se mettrait en pause tout seul. */
    abstract void garderActif() throws Throwable;
    abstract void taille(int[] lh) throws Throwable;
    abstract void tailler(int l, int h) throws Throwable;
    void horsEcran() throws Throwable { }

    /** Dans le fil du jeu, au moment ou il attend ses propres evenements. */
    final void evenements() {
        if (!Lien.connecte && !pilote) return;
        try {
            int[] c;
            while ((c = Lien.commandes.poll()) != null) traiter(c);
        } catch (Throwable t) { Lien.journal("commande refusee : " + t); }
    }

    private void traiter(int[] c) throws Throwable {
        switch (c[0]) {
            case 1: appuyer(c[1], c[2], c[3]); break;
            case 2: caractere(c[1]); break;
            case 3:
                if (c[1] < 0 || c[1] >= boutons.length) break;
                boutons[c[1]] = c[2] != 0;
                bouton(c[1], c[2], c[3]);
                break;
            case 4: deplacer(cx + c[1] / 100.0, cy + c[2] / 100.0); break;
            case 5: deplacer(c[1] / 100.0, c[2] / 100.0); break;
            case 6: molette(c[1] / 100.0, c[2] / 100.0); break;
            case 7:
                Reglages.largeur = c[1]; Reglages.hauteur = c[2]; Reglages.ips = c[3];
                pilote = true;
                verifier = true;
                break;
            case 8: toutRelacher(); pilote = false; break;
            case 9: toutRelacher(); break;
            case 10: PontAudio.ecoute = c[1] != 0; break;
            default: break;
        }
    }

    private void deplacer(double x, double y) throws Throwable {
        double ax = cx, ay = cy;
        cx = x; cy = y;
        if (!pris) {
            cx = Math.max(0, Math.min(cx, Math.max(1, largeur) - 1));
            cy = Math.max(0, Math.min(cy, Math.max(1, hauteur) - 1));
        }
        souris(cx - ax, cy - ay);
    }

    private void appuyer(int t, int action, int mods) throws Throwable {
        if (t < 0 || t >= touches.length) return;
        touches[t] = action != 0;
        touche(t, action, mods);
    }

    private void toutRelacher() throws Throwable {
        for (int i = 0; i < touches.length; i++) if (touches[i]) appuyer(i, 0, 0);
        for (int i = 0; i < boutons.length; i++) if (boutons[i]) { boutons[i] = false; bouton(i, 0, 0); }
    }

    /** Juste avant que le jeu montre son image : elle est complete, menus et mods compris. */
    final void image() {
        if (!Lien.connecte || !pilote) return;
        try {
            garderActif();
            int[] t = new int[2];
            taille(t);
            if (capture == null) {
                capture = new Capture(chargeur());
                if (Reglages.cache) horsEcran();
            }
            if (verifier && Reglages.largeur > 0 && (t[0] != Reglages.largeur || t[1] != Reglages.hauteur)) tailler(Reglages.largeur, Reglages.hauteur);
            verifier = false;
            largeur = t[0]; hauteur = t[1];
            if (t[0] > 0 && t[1] > 0) capture.lire(t[0], t[1], pris, cx, cy);
            cadencer();
        } catch (Throwable x) { Lien.journal("image non captee : " + x); pilote = false; }
    }

    private void cadencer() throws InterruptedException {
        travail += System.nanoTime() - finPrecedente;
        if (++comptees == 600) {
            if (bilan != 0) Lien.journal(String.format("jeu : %.0f images/s, %.1f ms de travail par image", 600e9 / (System.nanoTime() - bilan), travail / 600e6));
            comptees = 0; travail = 0; bilan = System.nanoTime();
        }
        long pas = 1000000000L / Math.max(1, Reglages.ips), ici = System.nanoTime();
        if (prochaine < ici - pas) prochaine = ici;
        long d = prochaine - ici;
        if (d > 0) Thread.sleep(d / 1000000, (int) (d % 1000000));
        prochaine += pas;
        finPrecedente = System.nanoTime();
    }

    final MethodHandle appel(String classe, String nom, Class<?>... p) throws Exception {
        return MethodHandles.publicLookup().unreflect(Class.forName(classe, true, chargeur()).getMethod(nom, p));
    }
}
