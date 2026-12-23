package modcast;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads the keys the player chose from options.txt: WASD, ZQSD and mod keys are all respected. */
public final class Keys {
    public static final int ESCAPE = 256, ENTER = 257;
    /** Mouse buttons are stored after the keyboard. */
    private static final int MOUSE = 1000;
    private static final Map<String, Integer> CODES = new HashMap<>();
    /** Codes used before 1.13 (LWJGL 2), in hardware order, to the current codes. */
    private static final Map<Integer, Integer> LEGACY = new HashMap<>();
    static {
        for (char c = 'a'; c <= 'z'; c++) CODES.put("" + c, c - 32);
        for (char c = '0'; c <= '9'; c++) CODES.put("" + c, (int) c);
        for (int i = 1; i <= 25; i++) CODES.put("f" + i, 289 + i);
        for (int i = 0; i <= 9; i++) CODES.put("keypad." + i, 320 + i);
        String[] n = {"space", "32", "apostrophe", "39", "comma", "44", "minus", "45", "period", "46", "slash", "47", "semicolon", "59", "equal", "61",
            "left.bracket", "91", "backslash", "92", "right.bracket", "93", "grave.accent", "96", "world.1", "161", "world.2", "162", "escape", "256", "enter", "257",
            "tab", "258", "backspace", "259", "insert", "260", "delete", "261", "right", "262", "left", "263", "down", "264", "up", "265", "page.up", "266",
            "page.down", "267", "home", "268", "end", "269", "caps.lock", "280", "left.shift", "340", "left.control", "341", "left.alt", "342", "left.win", "343",
            "right.shift", "344", "right.control", "345", "right.alt", "346", "right.win", "347", "menu", "348", "keypad.decimal", "330", "keypad.divide", "331",
            "keypad.multiply", "332", "keypad.subtract", "333", "keypad.add", "334", "keypad.enter", "335", "keypad.equal", "336"};
        for (int i = 0; i < n.length; i += 2) CODES.put(n[i], Integer.parseInt(n[i + 1]));
        int[] a = {256, 49, 50, 51, 52, 53, 54, 55, 56, 57, 48, 45, 61, 259, 258, 81, 87, 69, 82, 84, 89, 85, 73, 79, 80, 91, 93, 257, 341, 65, 83, 68, 70, 71, 72, 74, 75, 76,
            59, 39, 96, 340, 92, 90, 88, 67, 86, 66, 78, 77, 44, 46, 47, 344, 332, 342, 32, 280, 290, 291, 292, 293, 294, 295, 296, 297, 298, 299, 282, 281,
            327, 328, 329, 333, 324, 325, 326, 334, 321, 322, 323, 320, 330};
        for (int i = 0; i < a.length; i++) LEGACY.put(i + 1, a[i]);
        int[] b = {87, 300, 88, 301, 156, 335, 157, 345, 181, 331, 184, 346, 199, 268, 200, 265, 201, 266, 203, 263, 205, 262, 207, 269, 208, 264, 209, 267, 210, 260, 211, 261, 219, 343, 220, 347, 221, 348};
        for (int i = 0; i < b.length; i += 2) LEGACY.put(b[i], b[i + 1]);
    }

    public record Key(String id, String name, String group, int code, int mods) {}

    private final JavaGame game;
    private Map<String, String> options = Map.of();
    private long readAt;
    private Path namesFrom;
    private Map<String, String> names = Map.of();

    public Keys(JavaGame j) { game = j; }

    private synchronized Map<String, String> options() {
        Path d = game.folder();
        if (d == null) return options;
        try {
            Path f = d.resolve("options.txt");
            long m = Files.getLastModifiedTime(f).toMillis();
            if (m != readAt) {
                Map<String, String> o = new LinkedHashMap<>();
                for (String l : new String(Files.readAllBytes(f), StandardCharsets.UTF_8).split("\\R")) { int i = l.indexOf(':'); if (i > 0) o.put(l.substring(0, i), l.substring(i + 1)); }
                options = o;
                readAt = m;
            }
        } catch (IOException ignore) { }
        return options;
    }

    private int key(String name, int fallback) {
        String v = options().get("key_" + name);
        return v == null ? fallback : code(v, fallback);
    }

    /** "key.keyboard.w", "key.mouse.left", "key.keyboard.w:CONTROL" with NeoForge, and a plain number before 1.13. */
    public static int code(String v, int fallback) {
        String s = v.split(":")[0];
        if (s.startsWith("key.keyboard.")) return CODES.getOrDefault(s.substring(13), fallback);
        if (s.startsWith("key.mouse.")) {
            String b = s.substring(10);
            return MOUSE + switch (b) { case "left" -> 0; case "right" -> 1; case "middle" -> 2; default -> b.matches("\\d") ? Integer.parseInt(b) - 1 : 0; };
        }
        if (s.matches("-?\\d+")) { int n = Integer.parseInt(s); return n < 0 ? MOUSE + 100 + n : LEGACY.getOrDefault(n, fallback); }
        return fallback;
    }

    private static int mods(String v) {
        return v.endsWith(":CONTROL") ? 2 : v.endsWith(":SHIFT") ? 1 : v.endsWith(":ALT") ? 4 : 0;
    }

    /** Presses or releases a key, whether it is on the keyboard or on the mouse. */
    public void press(int code, boolean down, int mods) {
        if (code >= MOUSE) game.button(code - MOUSE, down, mods); else game.key(code, down, mods);
    }

    public void tap(Key t) {
        int[] modifier = {t.mods == 1 ? 340 : t.mods == 2 ? 341 : t.mods == 4 ? 342 : 0};
        if (modifier[0] != 0) game.key(modifier[0], true, t.mods);
        press(t.code, true, t.mods);
        Timers.after(80, () -> { press(t.code, false, t.mods); if (modifier[0] != 0) game.key(modifier[0], false, 0); });
    }

    /** Every assigned key, mod keys first, with their real names read from the mods. */
    public List<Key> all() {
        List<Key> r = new ArrayList<>();
        Map<String, String> n = names();
        options().forEach((k, v) -> {
            int c = code(v, -1);
            if (!k.startsWith("key_") || c <= 0) return;
            String id = k.substring(4), base = id.replaceAll(":.*", "");
            String name = n.getOrDefault(id, VANILLA.get(id));
            boolean vanilla = VANILLA.containsKey(id) || id.startsWith("key.hotbar.") || id.startsWith("key.debug");
            r.add(new Key(id, name != null ? name : readable(base), vanilla ? "Minecraft" : "Mods", c, mods(v)));
        });
        r.sort(Comparator.comparing(Key::group).reversed().thenComparing(Key::name, String.CASE_INSENSITIVE_ORDER));
        return r;
    }

    private static String readable(String id) {
        String s = id.replaceFirst("^key\\.", "").replace('.', ' ').replace('_', ' ').replaceAll("([a-z])([A-Z])", "$1 $2");
        return s.isEmpty() ? id : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private synchronized Map<String, String> names() {
        Path d = game.folder();
        if (d == null || d.equals(namesFrom)) return names;
        Map<String, String> n = new HashMap<>();
        try (Stream<Path> l = Files.list(d.resolve("mods"))) {
            for (Path p : l.filter(x -> x.toString().endsWith(".jar")).toList()) try (InputStream i = Files.newInputStream(p)) { language(i, n, 0); } catch (IOException ignore) { }
        } catch (IOException ignore) { }
        namesFrom = d;
        return names = n;
    }

    /** Key names from the en_us file of a mod, and of the mods packed inside it. */
    private static void language(InputStream i, Map<String, String> names, int depth) throws IOException {
        ZipInputStream z = new ZipInputStream(i);
        for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
            String n = e.getName().toLowerCase(Locale.ROOT);
            if (depth == 0 && n.endsWith(".jar")) { language(z, names, 1); continue; }
            if (!n.startsWith("assets/") || !n.contains("/lang/en_us.")) continue;
            String t = new String(z.readAllBytes(), StandardCharsets.UTF_8);
            if (n.endsWith(".json")) try {
                for (Map.Entry<String, JsonElement> x : new Gson().fromJson(t, JsonObject.class).entrySet())
                    if (x.getValue().isJsonPrimitive() && x.getKey().contains("key")) names.put(x.getKey(), x.getValue().getAsString());
            } catch (RuntimeException ignore) { }
            else for (String l : t.split("\\R")) { int q = l.indexOf('='); if (q > 0 && l.contains("key")) names.put(l.substring(0, q).trim(), l.substring(q + 1).trim()); }
        }
    }

    public double mouseGain() {
        try {
            double f = Double.parseDouble(options().getOrDefault("mouseSensitivity", "0.5")) * 0.6 + 0.2;
            return f * f * f * 8;
        } catch (NumberFormatException e) { return 1; }
    }

    public int forward() { return key("key.forward", 87); }
    public int back() { return key("key.back", 83); }
    public int left() { return key("key.left", 65); }
    public int right() { return key("key.right", 68); }
    public int jump() { return key("key.jump", 32); }
    public int sneak() { return key("key.sneak", 340); }
    public int sprint() { return key("key.sprint", 341); }
    public int inventory() { return key("key.inventory", 69); }
    public int drop() { return key("key.drop", 81); }
    public int chat() { return key("key.chat", 84); }
    public int attack() { return key("key.attack", MOUSE); }
    public int use() { return key("key.use", MOUSE + 1); }
    public int hotbar(int i) { return key("key.hotbar." + (i + 1), 49 + i); }

    /** What a gamepad or a touch screen needs. */
    public Map<String, Integer> base() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("forward", forward()); m.put("back", back()); m.put("left", left()); m.put("right", right());
        m.put("jump", jump()); m.put("sneak", sneak()); m.put("sprint", sprint()); m.put("inventory", inventory());
        m.put("drop", drop()); m.put("chat", chat()); m.put("attack", attack()); m.put("use", use());
        m.put("view", key("key.togglePerspective", 294)); m.put("swap", key("key.swapOffhand", key("key.swapHands", 70)));
        for (int i = 0; i < 9; i++) m.put("hotbar" + (i + 1), hotbar(i));
        return m;
    }

    private static final Map<String, String> VANILLA = new HashMap<>();
    static {
        String[] v = {"key.forward", "Walk Forwards", "key.back", "Walk Backwards", "key.left", "Strafe Left", "key.right", "Strafe Right", "key.jump", "Jump", "key.sneak", "Sneak",
            "key.sprint", "Sprint", "key.inventory", "Inventory", "key.swapOffhand", "Swap Hands", "key.swapHands", "Swap Hands", "key.drop", "Drop Item", "key.use", "Use Item", "key.attack", "Attack",
            "key.pickItem", "Pick Block", "key.chat", "Chat", "key.playerlist", "Player List", "key.command", "Open Command", "key.socialInteractions", "Social Interactions",
            "key.screenshot", "Screenshot", "key.togglePerspective", "Change View", "key.smoothCamera", "Smooth Camera", "key.fullscreen", "Full Screen", "key.spectatorOutlines", "Highlight Players (Spectators)",
            "key.advancements", "Advancements", "key.saveToolbarActivator", "Save Hotbar", "key.loadToolbarActivator", "Load Hotbar", "key.quickActions", "Quick Actions"};
        for (int i = 0; i < v.length; i += 2) VANILLA.put(v[i], v[i + 1]);
        for (int i = 1; i <= 9; i++) VANILLA.put("key.hotbar." + i, "Slot " + i);
    }
}
