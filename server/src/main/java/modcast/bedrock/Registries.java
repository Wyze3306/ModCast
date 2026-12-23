package modcast.bedrock;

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

/** Data the Bedrock client requires before joining. Files from GeyserMC (MIT licence). */
final class Registries {
    record Items(List<ItemDefinition> list, DefinitionRegistry<ItemDefinition> registry) {}

    private static final Map<String, Items> ITEMS = new ConcurrentHashMap<>();
    static final NbtMap ENTITIES = network("entity_identifiers.dat");

    /** Blocks travel as a hash of their name: no table needed per version. */
    static final BlockDefinition AIR = block("minecraft:air", Map.of());
    static final BlockDefinition BACKGROUND = block("minecraft:black_concrete", Map.of());
    static final BlockDefinition CAGE = block("minecraft:obsidian", Map.of());
    static final BlockDefinition FRAME = block("minecraft:glow_frame", new TreeMap<>(Map.of(
        "facing_direction", 1, "item_frame_map_bit", (byte) 1, "item_frame_photo_bit", (byte) 0)));

    static final DefinitionRegistry<BlockDefinition> BLOCKS = new DefinitionRegistry<>() {
        @Override public BlockDefinition getDefinition(int id) { return new SimpleBlockDefinition("unknown", id, NbtMap.EMPTY); }
        @Override public boolean isRegistered(BlockDefinition d) { return true; }
    };

    static Items items(int protocol) {
        String v = protocol >= 2259 ? "26_70" : protocol >= 2225 ? "26_60" : protocol >= 2193 ? "26_50" : "26_40";
        return ITEMS.computeIfAbsent(v, Registries::load);
    }

    private static Items load(String v) {
        try (InputStream a = open("runtime_item_states." + v + ".json"); InputStream b = open("item_components." + v + ".nbt");
             NBTInputStream n = NbtUtils.createGZIPReader(b, true, true)) {
            NbtMap components = (NbtMap) n.readTag();
            List<ItemDefinition> l = new ArrayList<>();
            var r = SimpleDefinitionRegistry.<ItemDefinition>builder();
            for (JsonElement e : new Gson().fromJson(new InputStreamReader(a, StandardCharsets.UTF_8), JsonArray.class)) {
                JsonObject o = e.getAsJsonObject();
                String name = o.get("name").getAsString();
                NbtMap c = components.getCompound(name, NbtMap.EMPTY);
                ItemDefinition d = new SimpleItemDefinition(name, o.get("id").getAsInt(), ItemVersion.from(o.get("version").getAsInt()), o.get("componentBased").getAsBoolean(), c);
                l.add(d);
                r.add(d);
            }
            return new Items(l, r.build());
        } catch (Exception e) { throw new IllegalStateException("items " + v, e); }
    }

    private static InputStream open(String n) { return Registries.class.getResourceAsStream("/bedrock/" + n); }

    private static NbtMap network(String n) {
        try (NBTInputStream i = NbtUtils.createNetworkReader(open(n), true, true)) { return (NbtMap) i.readTag(); }
        catch (Exception e) { throw new IllegalStateException(n, e); }
    }

    private static BlockDefinition block(String name, Map<String, Object> states) {
        // 32-bit FNV-1a of the little-endian NBT {name, states}, states sorted: the same hash the client computes
        var o = new ByteArrayOutputStream();
        o.write(10); writeString(o, "");
        o.write(8); writeString(o, "name"); writeString(o, name);
        o.write(10); writeString(o, "states");
        new TreeMap<>(states).forEach((k, v) -> {
            if (v instanceof Integer i) { o.write(3); writeString(o, k); for (int d = 0; d < 32; d += 8) o.write(i >> d); }
            else { o.write(1); writeString(o, k); o.write((Byte) v); }
        });
        o.write(0); o.write(0);
        int h = 0x811c9dc5;
        for (byte b : o.toByteArray()) { h ^= b & 0xff; h *= 0x01000193; }
        return new SimpleBlockDefinition(name, h, NbtMap.EMPTY);
    }

    private static void writeString(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        o.write(b.length); o.write(b.length >> 8); o.writeBytes(b);
    }
}
