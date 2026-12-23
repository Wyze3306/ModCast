package passerelle.bedrock;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.camera.CameraEase;
import org.cloudburstmc.protocol.bedrock.data.camera.CameraFovInstruction;
import org.cloudburstmc.protocol.bedrock.data.camera.CameraSetInstruction;
import org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import passerelle.JeuJava;
import passerelle.Journal;
import passerelle.Options;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Envoie l'image du jeu Java au joueur Bedrock. Deux ecrans cote a cote : un net, et un de moitie moins fin
 * pour quand toute l'image bouge. La camera saute de l'un a l'autre selon ce que l'appareil arrive a suivre.
 */
final class Peintre {
    private static final float FOV = 60;
    private static final int EN_VOL_MAX = 2;
    /** Au-dela, on considere que l'ordre s'est perdu : mieux vaut continuer que rester fige. */
    private static final long PATIENCE = 2_000_000_000L, CALME = 250_000_000L;

    private record Envoi(long depart, int pixels, Ecran montrer) {}

    private final Joueur joueur;
    private final JeuJava jeu;
    private final Options options;
    private final Ecran net, fluide;
    private final ArrayDeque<Envoi> enVol = new ArrayDeque<>();
    private Ecran montre;
    /** Pixels par seconde que l'appareil du joueur avale, mesures en continu. */
    private double debit = 4e6;
    private float marge = 1;
    private volatile boolean ouvert = true;

    Peintre(Joueur j, JeuJava jeu, Options o) {
        joueur = j; this.jeu = jeu; options = o;
        net = new Ecran(0, o.colonnes() * Ecran.CARTE, o.lignes() * Ecran.CARTE);
        fluide = new Ecran(1, net.largeur / 2, net.hauteur / 2);
        montre = net;
    }

    void poser() {
        for (Ecran e : new Ecran[]{net, fluide}) {
            for (int x = -4; x < e.colonnes + 4; x++) for (int z = -3; z < e.lignes + 3; z++) joueur.bloc(Vector3i.from(e.x0 + x, Ecran.Y - 1, z), Registres.FOND);
            for (int i = 0; i < e.cartes(); i++) { joueur.bloc(e.cadre(i), Registres.CADRE); joueur.envoyer(e.contenu(i)); }
        }
        var c = new CameraInstructionPacket();
        c.setFovInstruction(new CameraFovInstruction(FOV, 0, CameraEase.LINEAR, false));
        joueur.envoyer(c);
        filmer(net);
        jeu.format(net.largeur, net.hauteur, options.ipsBedrock());
        Thread.ofPlatform().daemon().name("ecran").start(this::boucle);
    }

    void fermer() { ouvert = false; }

    /** Ecran de tablette presque carre : on recule la camera pour ne pas couper les bords. */
    void marge(float m) { marge = Math.max(1, Math.min(2, m)); filmer(montre); }

    private void filmer(Ecran e) {
        var c = new CameraInstructionPacket();
        var s = new CameraSetInstruction();
        s.setPreset(Joueur.CAMERAS.get(1));
        s.setPos(e.camera(FOV, marge));
        s.setRot(Ecran.regard());
        c.setSetInstruction(s);
        joueur.envoyer(c);
        montre = e;
    }

    void redemande(long carte) { synchronized (enVol) { if (net.possede(carte)) net.tout = true; else if (fluide.possede(carte)) fluide.tout = true; } }

    /** Le joueur confirme avoir recu un envoi. */
    void recu() {
        synchronized (enVol) {
            Envoi e = enVol.poll();
            if (e == null) return;
            if (e.pixels > 50_000) debit = debit * 0.8 + 0.2 * Math.min(60e6, e.pixels * 1e9 / Math.max(1, System.nanoTime() - e.depart));
            if (e.montrer != null) filmer(e.montrer);
            enVol.notifyAll();
        }
    }

    private void boucle() {
        int[] image = new int[net.largeur * net.hauteur], precedente = new int[image.length], petite = new int[fluide.largeur * fluide.hauteur];
        long vu = -1, calme = 0, bilan = System.nanoTime(), pixels = 0;
        int images = 0, fluides = 0;
        Ecran vise = net;
        try {
            while (ouvert) {
                synchronized (enVol) {
                    if (enVol.size() >= EN_VOL_MAX) {
                        enVol.wait(200);
                        if (enVol.size() >= EN_VOL_MAX && System.nanoTime() - enVol.peek().depart > PATIENCE) enVol.clear();
                        continue;
                    }
                }
                var i = jeu.attendre(vu, 200);
                long ici = System.nanoTime();
                if (i != null) {
                    vu = i.numero();
                    if (i.largeur() != net.largeur || i.hauteur() != net.hauteur) continue;
                    jeu.copier(i, image);
                    if (!i.curseurPris()) Curseur.dessiner(image, i.largeur(), i.hauteur(), i.cx(), i.cy());
                    boolean agite = bouge(image, precedente) > debit / options.ipsMin();
                    if (agite) calme = ici;
                    System.arraycopy(image, 0, precedente, 0, image.length);
                    if (agite) vise = fluide;
                } else if (vu < 0) continue;
                if (vise == fluide && ici - calme > CALME) vise = net;
                if (i == null && vise == montre) continue;

                int[] source = vise == net ? image : reduire(image, petite);
                int n = 0, p = 0;
                synchronized (enVol) {
                    for (int k = 0; k < vise.cartes(); k++) {
                        var m = vise.difference(k, source);
                        if (m != null) { joueur.envoyer(m); n++; p += m.getColors().length; }
                    }
                    vise.tout = false;
                    if (n > 0 || vise != montre) {
                        enVol.add(new Envoi(System.nanoTime(), p, vise != montre ? vise : null));
                        var l = new NetworkStackLatencyPacket();
                        l.setTimestamp(vu); l.setFromServer(true);
                        joueur.envoyer(l);
                        images++; pixels += p;
                        if (vise == fluide) fluides++;
                    }
                }
                if (ici - bilan > 5_000_000_000L) {
                    double s = (ici - bilan) / 1e9;
                    if (images > 0) Journal.info(String.format("ecran Bedrock : %.1f images/s dont %.1f en fluide, %.1f Mpixels/s, debit estime %.1f", images / s, fluides / s, pixels / s / 1e6, debit / 1e6));
                    images = fluides = 0; pixels = 0; bilan = ici;
                }
            }
        } catch (InterruptedException ignore) {
        } catch (Throwable t) { Journal.erreur("ecran", t); }
    }

    /** Nombre de pixels a renvoyer pour passer de b a a, compte par carte comme le fera l'envoi. */
    private int bouge(int[] a, int[] b) {
        int l = net.largeur, somme = 0;
        for (int ty = 0; ty < net.lignes; ty++) for (int tx = 0; tx < net.colonnes; tx++) {
            int hy = -1, by = 0;
            for (int y = 0; y < Ecran.CARTE; y++) {
                int o = (ty * Ecran.CARTE + y) * l + tx * Ecran.CARTE;
                if (Arrays.mismatch(a, o, o + Ecran.CARTE, b, o, o + Ecran.CARTE) >= 0) { if (hy < 0) hy = y; by = y; }
            }
            if (hy >= 0) somme += (by - hy + 1) * Ecran.CARTE;
        }
        return somme;
    }

    /** Moyenne de 2 x 2 pixels, et 6 bits par couleur : invisible en mouvement, et presque deux fois plus leger. */
    private int[] reduire(int[] a, int[] v) {
        int l = net.largeur;
        for (int y = 0; y < fluide.hauteur; y++) for (int x = 0, o = y * 2 * l, d = y * fluide.largeur; x < fluide.largeur; x++, o += 2) {
            int m1 = (a[o] >> 1 & 0x7F7F7F) + (a[o + 1] >> 1 & 0x7F7F7F), m2 = (a[o + l] >> 1 & 0x7F7F7F) + (a[o + l + 1] >> 1 & 0x7F7F7F);
            int m = (m1 >> 1 & 0x7F7F7F) + (m2 >> 1 & 0x7F7F7F) & 0xFCFCFC;
            v[d + x] = 0xFF000000 | m | m >> 6 & 0x030303;
        }
        return v;
    }
}
