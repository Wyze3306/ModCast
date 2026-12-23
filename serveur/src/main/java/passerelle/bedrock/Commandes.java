package passerelle.bedrock;

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.DropAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.InventoryContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import passerelle.JeuJava;
import passerelle.Minuteur;
import passerelle.Touches;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Traduit ce que fait le joueur Bedrock, quel que soit son appareil, en clavier et souris du jeu Java.
 * En jeu : tout est direct. Dans un menu Java : le regard (ou le joystick) bouge la souris, sauter = clic gauche, utiliser = clic droit.
 */
final class Commandes {
    private static final int GAUCHE = 0, MAJ = 1, GAUCHE_MENU = 1000, DROIT_MENU = 1001;
    private final JeuJava jeu;
    private final Joueur joueur;
    private final Touches touches;

    private float lacet, tangage;
    private boolean connu, enJeu, attaque, saut;
    private boolean avant, arriere, gauche, droite, course, accroupi;
    private float lacetJeu = 180, tangageJeu;
    private double cx, cy;
    private int barre;
    private long dernierUsage;
    private boolean usage;
    private int recalage;

    Commandes(JeuJava j, Joueur o) { jeu = j; joueur = o; touches = new Touches(j); }

    void entrer() {
        // Un trident se "tient" sans munition : le jeu Bedrock nous dit alors quand le bouton est relache
        var d = Registres.objets(joueur.protocole()).registre().getDefinition("minecraft:trident");
        List<ItemData> l = new ArrayList<>();
        for (int i = 0; i < 36; i++) l.add(i < 9 ? ItemData.builder().definition(d).count(1).tag(NbtMap.EMPTY).usingNetId(true).netId(i + 1).build() : ItemData.AIR);
        var c = new InventoryContentPacket();
        c.setContainerId(0);
        c.setContents(l);
        joueur.envoyer(c);
    }

    void entree(PlayerAuthInputPacket p) {
        Set<PlayerAuthInputData> f = p.getInputData();
        var im = jeu.image();
        boolean pris = im != null && im.curseurPris();
        if (pris != enJeu) changer(pris);

        float t = p.getRotation().getX(), l = p.getRotation().getY();
        if (recalage > 0) { recalage--; connu = false; }
        if (connu) {
            float dl = l - lacet, dt = t - tangage;
            if (dl > 180) dl -= 360;
            if (dl < -180) dl += 360;
            if (dl != 0 || dt != 0) tourner(dl, dt);
        }
        lacet = l; tangage = t; connu = true;

        var v = p.getRawMoveVector();
        if (enJeu) {
            avant = poser(avant, v.getY() > 0.35, touches.avant());
            arriere = poser(arriere, v.getY() < -0.35, touches.arriere());
            gauche = poser(gauche, v.getX() > 0.35, touches.gauche());
            droite = poser(droite, v.getX() < -0.35, touches.droite());
            course = poser(course, f.contains(PlayerAuthInputData.SPRINT_DOWN) || f.contains(PlayerAuthInputData.SPRINTING), touches.course());
        } else if (v.getX() != 0 || v.getY() != 0) bouger(-v.getX() * jeu.largeur() / 45.0, -v.getY() * jeu.largeur() / 45.0);

        boolean s = f.contains(PlayerAuthInputData.JUMP_CURRENT_RAW) || f.contains(PlayerAuthInputData.JUMP_DOWN);
        if (s != saut) {
            saut = s;
            if (enJeu) touches.agir(touches.saut(), s, 0); else jeu.bouton(GAUCHE, s, accroupi ? MAJ : 0);
        }
        boolean a = f.contains(PlayerAuthInputData.SNEAK_CURRENT_RAW) || f.contains(PlayerAuthInputData.SNEAK_DOWN) || f.contains(PlayerAuthInputData.SNEAKING);
        accroupi = poser(accroupi, a, touches.accroupi());

        for (var b : p.getPlayerActions()) switch (b.getAction()) {
            case START_BREAK, CONTINUE_BREAK, BLOCK_CONTINUE_DESTROY -> attaquer(true);
            case ABORT_BREAK, STOP_BREAK -> attaquer(false);
            default -> { }
        }
        if (f.contains(PlayerAuthInputData.MISSED_SWING) && !attaque) jeu.cliquer(GAUCHE);
        if (p.getItemUseTransaction() != null || f.contains(PlayerAuthInputData.START_USING_ITEM)) utiliser();
        if (p.getItemStackRequest() != null && p.getItemStackRequest().getActions().length > 0 && p.getItemStackRequest().getActions()[0] instanceof DropAction) lacher();
        if (usage && System.currentTimeMillis() - dernierUsage > 350 && !tenu) relacherUsage();
    }

    private boolean tenu;

    private boolean poser(boolean etat, boolean voulu, int touche) {
        if (etat != voulu) touches.agir(touche, voulu, 0);
        return voulu;
    }

    private void tourner(float dl, float dt) {
        if (enJeu) {
            // Regard en degres vers pixels de souris : 0.15 degre par pixel a la sensibilite de base
            double k = 1 / (0.15 * touches.gainSouris());
            jeu.regarder(dl * k / 2, dt * k / 2);
            // Bedrock parle 20 fois par seconde : la moitie du mouvement 25 ms plus tard rend le regard plus fluide
            Minuteur.dans(25, () -> jeu.regarder(dl * k / 2, dt * k / 2));
        } else bouger(dl * jeu.largeur() / 60.0, dt * jeu.largeur() / 60.0);
    }

    private void bouger(double dx, double dy) {
        cx = Math.max(0, Math.min(jeu.largeur() - 1, cx + dx));
        cy = Math.max(0, Math.min(jeu.hauteur() - 1, cy + dy));
        jeu.curseur(cx, cy);
    }

    /** Un menu Java vient de s'ouvrir ou de se fermer. */
    private void changer(boolean versJeu) {
        enJeu = versJeu;
        jeu.toutRelacher();
        avant = arriere = gauche = droite = course = accroupi = attaque = saut = usage = tenu = false;
        if (versJeu) joueur.regarder(tangageJeu, lacetJeu);
        else {
            // Regard remis a l'horizontale, sinon la souris resterait bloquee quand on fixait le sol
            tangageJeu = tangage; lacetJeu = lacet;
            cx = jeu.largeur() / 2.0; cy = jeu.hauteur() / 2.0;
            joueur.regarder(0, lacet);
        }
        recalage = 6;
    }

    private void attaquer(boolean b) {
        if (attaque == b) return;
        attaque = b;
        touches.agir(enJeu ? touches.attaquer() : GAUCHE_MENU, b, accroupi ? MAJ : 0);
    }

    private void utiliser() {
        dernierUsage = System.currentTimeMillis();
        if (usage) return;
        usage = true;
        touches.agir(enJeu ? touches.utiliser() : DROIT_MENU, true, accroupi ? MAJ : 0);
    }

    private void relacherUsage() { usage = false; tenu = false; touches.agir(enJeu ? touches.utiliser() : DROIT_MENU, false, 0); }

    void objet(InventoryTransactionPacket p) {
        if (p.getTransactionType() == InventoryTransactionType.ITEM_USE) { if (p.getActionType() != 2) { if (p.getActionType() == 1) tenu = true; utiliser(); } }
        else if (p.getTransactionType() == InventoryTransactionType.ITEM_RELEASE) relacherUsage();
        else if (p.getTransactionType() == InventoryTransactionType.NORMAL && !p.getActions().isEmpty()) lacher();
    }

    void jeter(ItemStackRequestPacket p) {
        for (var r : p.getRequests()) for (var a : r.getActions()) if (a instanceof DropAction) { lacher(); return; }
    }

    private void lacher() {
        if (enJeu) jeu.taper(touches.jeter()); else jeu.taper(Touches.ECHAP);
        entrer();
    }

    void inventaire() {
        if (accroupi) { jeu.toutRelacher(); accroupi = false; menu(); return; }
        jeu.taper(enJeu ? touches.inventaire() : Touches.ECHAP);
    }

    /** S'accroupir + inventaire : tout ce qu'une manette ou un ecran tactile n'a pas. */
    private void menu() {
        joueur.fiches.boutons("Passerelle", "", List.of("Touches des mods", "Toutes les touches", "Écrire du texte", "Pause (Échap)", "Entrée", "Changer de vue", "Infos (F3)"), n -> {
            switch (n) {
                case 0 -> touches("Mods");
                case 1 -> touches("");
                case 2 -> joueur.fiches.question("Écrire", "Le texte arrive là où tu écris dans le jeu Java.", "Texte", "", t -> { if (t != null) jeu.ecrire(t); });
                case 3 -> jeu.taper(Touches.ECHAP);
                case 4 -> jeu.taper(Touches.ENTREE);
                case 5 -> jeu.taper(touches.base().get("vue"));
                case 6 -> jeu.taper(292);
                default -> { }
            }
        });
    }

    private void touches(String groupe) {
        var l = touches.toutes().stream().filter(t -> groupe.isEmpty() || t.groupe().equals(groupe)).toList();
        joueur.fiches.boutons("Touches", l.isEmpty() ? "Aucune touche de mod pour l'instant." : "Choisis l'action à faire.", l.stream().map(Touches.Touche::nom).toList(),
            n -> { if (n >= 0 && n < l.size()) touches.taper(l.get(n)); });
    }

    void barre(int n) {
        if (n == barre || n < 0 || n > 8) return;
        int d = n - barre;
        if (d > 4) d -= 9;
        if (d < -4) d += 9;
        barre = n;
        if (enJeu) jeu.taper(touches.barre(n)); else jeu.molette(-d);
    }

    void texte(String t) {
        if (t == null || t.isEmpty()) return;
        if (!enJeu) { jeu.ecrire(t); return; }
        jeu.taper(touches.discussion());
        Minuteur.dans(200, () -> { jeu.ecrire(t); Minuteur.dans(100, () -> jeu.taper(Touches.ENTREE)); });
    }
}
