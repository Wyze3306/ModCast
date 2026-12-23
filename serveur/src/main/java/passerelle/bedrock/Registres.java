package passerelle.bedrock;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.cloudburstmc.nbt.NBTInputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleBlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemVersion;
import org.cloudburstmc.protocol.common.DefinitionRegistry;
import org.cloudburstmc.protocol.common.SimpleDefinitionRegistry;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** Donnees que le client Bedrock exige avant d'entrer. Fichiers issus de GeyserMC (licence MIT). */
final class Registres {
    record Objets(List<ItemDefinition> liste, DefinitionRegistry<ItemDefinition> registre) {}

    private static final Map<String, Objets> OBJETS = new ConcurrentHashMap<>();
    static final NbtMap ENTITES = reseau("entity_identifiers.dat");

    /** Les blocs voyagent par empreinte de leur nom : pas besoin d'une table par version. */
    static final BlockDefinition AIR = bloc("minecraft:air", Map.of());
    static final BlockDefinition FOND = bloc("minecraft:black_concrete", Map.of());
    static final BlockDefinition CAGE = bloc("minecraft:obsidian", Map.of());
    static final BlockDefinition CADRE = bloc("minecraft:glow_frame", new TreeMap<>(Map.of(
        "facing_direction", 1, "item_frame_map_bit", (byte) 1, "item_frame_photo_bit", (byte) 0)));

    static final DefinitionRegistry<BlockDefinition> BLOCS = new DefinitionRegistry<>() {
        @Override public BlockDefinition getDefinition(int id) { return new SimpleBlockDefinition("inconnu", id, NbtMap.EMPTY); }
        @Override public boolean isRegistered(BlockDefinition d) { return true; }
    };

    static Objets objets(int protocole) {
        String v = protocole >= 2259 ? "26_70" : protocole >= 2225 ? "26_60" : protocole >= 2193 ? "26_50" : "26_40";
        return OBJETS.computeIfAbsent(v, Registres::charger);
    }

    private static Objets charger(String v) {
        try (InputStream a = ouvrir("runtime_item_states." + v + ".json"); InputStream b = ouvrir("item_components." + v + ".nbt");
             NBTInputStream n = NbtUtils.createGZIPReader(b, true, true)) {
            NbtMap composants = (NbtMap) n.readTag();
            List<ItemDefinition> l = new ArrayList<>();
            var r = SimpleDefinitionRegistry.<ItemDefinition>builder();
            for (JsonElement e : new Gson().fromJson(new InputStreamReader(a, StandardCharsets.UTF_8), JsonArray.class)) {
                JsonObject o = e.getAsJsonObject();
                String nom = o.get("name").getAsString();
                NbtMap c = composants.getCompound(nom, NbtMap.EMPTY);
                ItemDefinition d = new SimpleItemDefinition(nom, o.get("id").getAsInt(), ItemVersion.from(o.get("version").getAsInt()), o.get("componentBased").getAsBoolean(), c);
                l.add(d);
                r.add(d);
            }
            return new Objets(l, r.build());
        } catch (Exception e) { throw new IllegalStateException("objets " + v, e); }
    }

    private static InputStream ouvrir(String n) { return Registres.class.getResourceAsStream("/bedrock/" + n); }

    private static NbtMap reseau(String n) {
        try (NBTInputStream i = NbtUtils.createNetworkReader(ouvrir(n), true, true)) { return (NbtMap) i.readTag(); }
        catch (Exception e) { throw new IllegalStateException(n, e); }
    }

    private static BlockDefinition bloc(String nom, Map<String, Object> etats) {
        // FNV-1a 32 bits du NBT petit-boutiste {name, states}, etats tries : l'empreinte que calcule le client
        var o = new ByteArrayOutputStream();
        o.write(10); court(o, "");
        o.write(8); court(o, "name"); court(o, nom);
        o.write(10); court(o, "states");
        new TreeMap<>(etats).forEach((k, v) -> {
            if (v instanceof Integer i) { o.write(3); court(o, k); for (int d = 0; d < 32; d += 8) o.write(i >> d); }
            else { o.write(1); court(o, k); o.write((Byte) v); }
        });
        o.write(0); o.write(0);
        int h = 0x811c9dc5;
        for (byte b : o.toByteArray()) { h ^= b & 0xff; h *= 0x01000193; }
        return new SimpleBlockDefinition(nom, h, NbtMap.EMPTY);
    }

    private static void court(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        o.write(b.length); o.write(b.length >> 8); o.writeBytes(b);
    }
}
