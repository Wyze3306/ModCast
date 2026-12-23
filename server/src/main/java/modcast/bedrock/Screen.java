package modcast.bedrock;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientboundMapItemDataPacket;

/**
 * A carpet of maps on the floor, filmed from above: each map shows 128 x 128 real pixels of the Java game. On the floor
 * and in glow frames Bedrock renders exact colours; on a wall it darkens them by 23%.
 */
final class Screen {
    static final int MAP = 128, Y = 100;
    private static final long FIRST = 0x5041535345000000L;
    final int columns, rows, width, height, x0;
    private final int index;
    /** What the player already sees, so that only changes are sent. */
    private final int[] shown;
    boolean all = true;

    /** width and height in pixels; maps that stick out are cropped by the camera. */
    Screen(int index, int width, int height) {
        this.index = index; this.width = width; this.height = height;
        columns = (width + MAP - 1) / MAP; rows = (height + MAP - 1) / MAP;
        x0 = index * 32;
        shown = new int[width * height];
    }

    int mapCount() { return columns * rows; }
    private long mapId(int i) { return FIRST + index * 1000L + i; }
    boolean owns(long mapId) { long i = mapId - mapId(0); return i >= 0 && i < mapCount(); }
    Vector3i frame(int i) { return Vector3i.from(x0 + i % columns, Y, i / columns); }

    /** The distance is computed so that the image fills the height; margin > 1 moves back, for squarish screens. */
    Vector3f camera(float fov, float margin) {
        double h = height / 2.0 / MAP / Math.tan(Math.toRadians(fov / 2)) * margin;
        return Vector3f.from(x0 + width / 2f / MAP, Y + 0.0625 + h, height / 2f / MAP);
    }

    static Vector2f look() { return Vector2f.from(90, 180); }

    BlockEntityDataPacket content(int i) {
        Vector3i p = frame(i);
        var b = new BlockEntityDataPacket();
        b.setBlockPosition(p);
        b.setData(NbtMap.builder().putInt("x", p.getX()).putInt("y", p.getY()).putInt("z", p.getZ())
            .putByte("isMovable", (byte) 1).putString("id", "GlowItemFrame")
            .putCompound("Item", NbtMap.builder().putByte("Count", (byte) 1).putShort("Damage", (short) 0).putString("Name", "minecraft:filled_map")
                .putCompound("tag", NbtMap.builder().putLong("map_uuid", mapId(i)).build()).build())
            .putFloat("ItemDropChance", 1f).putFloat("ItemRotation", 0f).build());
        return b;
    }

    /** The rectangle that changed on this map, or null if nothing did. */
    ClientboundMapItemDataPacket difference(int i, int[] image) {
        int px = i % columns * MAP, py = i / columns * MAP;
        int cw = Math.min(MAP, width - px), ch = Math.min(MAP, height - py);
        int gx = cw, dx = -1, hy = 0, by = -1;
        if (all) { gx = 0; dx = cw - 1; by = ch - 1; }
        else for (int y = 0; y < ch; y++) {
            int o = (py + y) * width + px;
            int a = java.util.Arrays.mismatch(image, o, o + cw, shown, o, o + cw);
            if (a < 0) continue;
            int b = cw - 1;
            while (image[o + b] == shown[o + b]) b--;
            gx = Math.min(gx, a); dx = Math.max(dx, b);
            if (by < 0) hy = y;
            by = y;
        }
        if (by < 0) return null;
        int w = dx - gx + 1, h = by - hy + 1;
        // Edge map only partly used: the rest is painted black, otherwise the back of the frame shows
        int cl = all ? MAP : w, chh = all ? MAP : h;
        int[] c = new int[cl * chh];
        if (all) java.util.Arrays.fill(c, 0xFF000000);
        for (int y = 0; y < h; y++) {
            int o = (py + hy + y) * width + px + gx;
            for (int x = 0; x < w; x++) {
                int p = image[o + x];
                c[y * cl + x] = 0xFF000000 | (p & 0xFF) << 16 | p & 0xFF00 | p >> 16 & 0xFF;
            }
            System.arraycopy(image, o, shown, o, w);
        }
        var m = new ClientboundMapItemDataPacket();
        m.setUniqueMapId(mapId(i));
        m.setDimensionId(0);
        m.setOrigin(Vector3i.ZERO);
        m.setScale((byte) 0);
        // Without the list of created maps the game ignores the image (since 1.19.50)
        m.setTrackedEntityIds(new LongArrayList(new long[]{mapId(i)}));
        m.setWidth(cl); m.setHeight(chh); m.setXOffset(gx); m.setYOffset(hy);
        m.setColors(c);
        return m;
    }
}
