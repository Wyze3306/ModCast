package passerelle.bedrock;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientboundMapItemDataPacket;

/**
 * Un tapis de cartes pose au sol et filme d'en haut : chaque carte affiche 128 x 128 vrais pixels du jeu Java.
 * Au sol et en cadres lumineux, Bedrock rend les couleurs exactes ; sur un mur il les assombrit de 23 %.
 */
final class Ecran {
    static final int CARTE = 128, Y = 100;
    private static final long PREMIERE = 0x5041535345000000L;
    final int colonnes, lignes, largeur, hauteur, x0;
    private final int rang;
    /** Ce que le joueur a deja sous les yeux, pour n'envoyer que ce qui change. */
    private final int[] avant;
    boolean tout = true;

    /** largeur et hauteur en pixels ; les cartes qui depassent sont coupees par le cadrage. */
    Ecran(int rang, int largeur, int hauteur) {
        this.rang = rang; this.largeur = largeur; this.hauteur = hauteur;
        colonnes = (largeur + CARTE - 1) / CARTE; lignes = (hauteur + CARTE - 1) / CARTE;
        x0 = rang * 32;
        avant = new int[largeur * hauteur];
    }

    int cartes() { return colonnes * lignes; }
    private long carte(int i) { return PREMIERE + rang * 1000L + i; }
    boolean possede(long carte) { long i = carte - carte(0); return i >= 0 && i < cartes(); }
    Vector3i cadre(int i) { return Vector3i.from(x0 + i % colonnes, Y, i / colonnes); }

    /** Le recul est calcule pour que l'image remplisse la hauteur ; marge > 1 recule, pour les ecrans carres. */
    Vector3f camera(float fov, float marge) {
        double h = hauteur / 2.0 / CARTE / Math.tan(Math.toRadians(fov / 2)) * marge;
        return Vector3f.from(x0 + largeur / 2f / CARTE, Y + 0.0625 + h, hauteur / 2f / CARTE);
    }

    static Vector2f regard() { return Vector2f.from(90, 180); }

    BlockEntityDataPacket contenu(int i) {
        Vector3i p = cadre(i);
        var b = new BlockEntityDataPacket();
        b.setBlockPosition(p);
        b.setData(NbtMap.builder().putInt("x", p.getX()).putInt("y", p.getY()).putInt("z", p.getZ())
            .putByte("isMovable", (byte) 1).putString("id", "GlowItemFrame")
            .putCompound("Item", NbtMap.builder().putByte("Count", (byte) 1).putShort("Damage", (short) 0).putString("Name", "minecraft:filled_map")
                .putCompound("tag", NbtMap.builder().putLong("map_uuid", carte(i)).build()).build())
            .putFloat("ItemDropChance", 1f).putFloat("ItemRotation", 0f).build());
        return b;
    }

    /** Le rectangle qui a change sur cette carte, ou null si rien n'a bouge. */
    ClientboundMapItemDataPacket difference(int i, int[] image) {
        int px = i % colonnes * CARTE, py = i / colonnes * CARTE;
        int cw = Math.min(CARTE, largeur - px), ch = Math.min(CARTE, hauteur - py);
        int gx = cw, dx = -1, hy = 0, by = -1;
        if (tout) { gx = 0; dx = cw - 1; by = ch - 1; }
        else for (int y = 0; y < ch; y++) {
            int o = (py + y) * largeur + px;
            int a = java.util.Arrays.mismatch(image, o, o + cw, avant, o, o + cw);
            if (a < 0) continue;
            int b = cw - 1;
            while (image[o + b] == avant[o + b]) b--;
            gx = Math.min(gx, a); dx = Math.max(dx, b);
            if (by < 0) hy = y;
            by = y;
        }
        if (by < 0) return null;
        int w = dx - gx + 1, h = by - hy + 1;
        // Carte de bord a moitie utilisee : le reste est peint en noir, sinon on voit le fond du cadre
        int cl = tout ? CARTE : w, chh = tout ? CARTE : h;
        int[] c = new int[cl * chh];
        if (tout) java.util.Arrays.fill(c, 0xFF000000);
        for (int y = 0; y < h; y++) {
            int o = (py + hy + y) * largeur + px + gx;
            for (int x = 0; x < w; x++) {
                int p = image[o + x];
                c[y * cl + x] = 0xFF000000 | (p & 0xFF) << 16 | p & 0xFF00 | p >> 16 & 0xFF;
            }
            System.arraycopy(image, o, avant, o, w);
        }
        var m = new ClientboundMapItemDataPacket();
        m.setUniqueMapId(carte(i));
        m.setDimensionId(0);
        m.setOrigin(Vector3i.ZERO);
        m.setScale((byte) 0);
        // Sans la liste des cartes creees, le jeu ignore l'image (depuis la 1.19.50)
        m.setTrackedEntityIds(new LongArrayList(new long[]{carte(i)}));
        m.setWidth(cl); m.setHeight(chh); m.setXOffset(gx); m.setYOffset(hy);
        m.setColors(c);
        return m;
    }
}
