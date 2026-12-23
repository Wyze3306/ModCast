package passerelle;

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

/** Lit les touches choisies par le joueur dans options.txt : ZQSD, WASD et les touches des mods sont respectees. */
public final class Touches {
    public static final int ECHAP = 256, ENTREE = 257;
    /** Les boutons de souris sont ranges apres le clavier. */
    private static final int SOURIS = 1000;
    private static final Map<String, Integer> CODES = new HashMap<>();
    /** Codes d'avant la 1.13 (LWJGL 2), dans l'ordre du materiel, vers les codes actuels. */
    private static final Map<Integer, Integer> ANCIENS = new HashMap<>();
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
        for (int i = 0; i < a.length; i++) ANCIENS.put(i + 1, a[i]);
        int[] b = {87, 300, 88, 301, 156, 335, 157, 345, 181, 331, 184, 346, 199, 268, 200, 265, 201, 266, 203, 263, 205, 262, 207, 269, 208, 264, 209, 267, 210, 260, 211, 261, 219, 343, 220, 347, 221, 348};
        for (int i = 0; i < b.length; i += 2) ANCIENS.put(b[i], b[i + 1]);
    }

    public record Touche(String id, String nom, String groupe, int code, int mods) {}

    private final JeuJava jeu;
    private Map<String, String> options = Map.of();
    private long lu;
    private Path nomsDe;
    private Map<String, String> noms = Map.of();

    public Touches(JeuJava j) { jeu = j; }

    private synchronized Map<String, String> options() {
        Path d = jeu.dossier();
        if (d == null) return options;
        try {
            Path f = d.resolve("options.txt");
            long m = Files.getLastModifiedTime(f).toMillis();
            if (m != lu) {
                Map<String, String> o = new LinkedHashMap<>();
                for (String l : new String(Files.readAllBytes(f), StandardCharsets.UTF_8).split("\\R")) { int i = l.indexOf(':'); if (i > 0) o.put(l.substring(0, i), l.substring(i + 1)); }
                options = o;
                lu = m;
            }
        } catch (IOException ignore) { }
        return options;
    }

    private int touche(String nom, int defaut) {
        String v = options().get("key_" + nom);
        return v == null ? defaut : code(v, defaut);
    }

    /** "key.keyboard.w", "key.mouse.left", avec NeoForge "key.keyboard.w:CONTROL", et avant la 1.13 un simple nombre. */
    public static int code(String v, int defaut) {
        String s = v.split(":")[0];
        if (s.startsWith("key.keyboard.")) return CODES.getOrDefault(s.substring(13), defaut);
        if (s.startsWith("key.mouse.")) {
            String b = s.substring(10);
            return SOURIS + switch (b) { case "left" -> 0; case "right" -> 1; case "middle" -> 2; default -> b.matches("\\d") ? Integer.parseInt(b) - 1 : 0; };
        }
        if (s.matches("-?\\d+")) { int n = Integer.parseInt(s); return n < 0 ? SOURIS + 100 + n : ANCIENS.getOrDefault(n, defaut); }
        return defaut;
    }

    private static int mods(String v) {
        return v.endsWith(":CONTROL") ? 2 : v.endsWith(":SHIFT") ? 1 : v.endsWith(":ALT") ? 4 : 0;
    }

    /** Enfonce ou relache une touche, qu'elle soit sur le clavier ou la souris. */
    public void agir(int code, boolean enfoncee, int mods) {
        if (code >= SOURIS) jeu.bouton(code - SOURIS, enfoncee, mods); else jeu.touche(code, enfoncee, mods);
    }

    public void taper(Touche t) {
        int[] tenir = {t.mods == 1 ? 340 : t.mods == 2 ? 341 : t.mods == 4 ? 342 : 0};
        if (tenir[0] != 0) jeu.touche(tenir[0], true, t.mods);
        agir(t.code, true, t.mods);
        Minuteur.dans(80, () -> { agir(t.code, false, t.mods); if (tenir[0] != 0) jeu.touche(tenir[0], false, 0); });
    }

    /** Toutes les touches attribuees, celles des mods d'abord, avec leur vrai nom lu dans les mods. */
    public List<Touche> toutes() {
        List<Touche> r = new ArrayList<>();
        Map<String, String> n = noms();
        options().forEach((k, v) -> {
            int c = code(v, -1);
            if (!k.startsWith("key_") || c <= 0) return;
            String id = k.substring(4), base = id.replaceAll(":.*", "");
            String nom = n.getOrDefault(id, VANILLA.get(id));
            boolean vanille = VANILLA.containsKey(id) || id.startsWith("key.hotbar.") || id.startsWith("key.debug");
            r.add(new Touche(id, nom != null ? nom : lisible(base), vanille ? "Minecraft" : "Mods", c, mods(v)));
        });
        r.sort(Comparator.comparing(Touche::groupe).reversed().thenComparing(Touche::nom, String.CASE_INSENSITIVE_ORDER));
        return r;
    }

    private static String lisible(String id) {
        String s = id.replaceFirst("^key\\.", "").replace('.', ' ').replace('_', ' ').replaceAll("([a-z])([A-Z])", "$1 $2");
        return s.isEmpty() ? id : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private synchronized Map<String, String> noms() {
        Path d = jeu.dossier();
        if (d == null || d.equals(nomsDe)) return noms;
        Map<String, String> fr = new HashMap<>(), en = new HashMap<>();
        try (Stream<Path> l = Files.list(d.resolve("mods"))) {
            for (Path p : l.filter(x -> x.toString().endsWith(".jar")).toList()) try (InputStream i = Files.newInputStream(p)) { langues(i, fr, en, 0); } catch (IOException ignore) { }
        } catch (IOException ignore) { }
        en.putAll(fr);
        nomsDe = d;
        return noms = en;
    }

    private static void langues(InputStream i, Map<String, String> fr, Map<String, String> en, int fond) throws IOException {
        ZipInputStream z = new ZipInputStream(i);
        for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
            String n = e.getName().toLowerCase(Locale.ROOT);
            if (fond == 0 && n.endsWith(".jar")) { langues(z, fr, en, 1); continue; }
            if (!n.startsWith("assets/") || !n.contains("/lang/")) continue;
            Map<String, String> vers = n.contains("fr_fr.") ? fr : n.contains("en_us.") ? en : null;
            if (vers == null) continue;
            String t = new String(z.readAllBytes(), StandardCharsets.UTF_8);
            if (n.endsWith(".json")) try {
                for (Map.Entry<String, JsonElement> x : new Gson().fromJson(t, JsonObject.class).entrySet())
                    if (x.getValue().isJsonPrimitive() && x.getKey().contains("key")) vers.put(x.getKey(), x.getValue().getAsString());
            } catch (RuntimeException ignore) { }
            else for (String l : t.split("\\R")) { int q = l.indexOf('='); if (q > 0 && l.contains("key")) vers.put(l.substring(0, q).trim(), l.substring(q + 1).trim()); }
        }
    }

    public double gainSouris() {
        try {
            double f = Double.parseDouble(options().getOrDefault("mouseSensitivity", "0.5")) * 0.6 + 0.2;
            return f * f * f * 8;
        } catch (NumberFormatException e) { return 1; }
    }

    public int avant() { return touche("key.forward", 87); }
    public int arriere() { return touche("key.back", 83); }
    public int gauche() { return touche("key.left", 65); }
    public int droite() { return touche("key.right", 68); }
    public int saut() { return touche("key.jump", 32); }
    public int accroupi() { return touche("key.sneak", 340); }
    public int course() { return touche("key.sprint", 341); }
    public int inventaire() { return touche("key.inventory", 69); }
    public int jeter() { return touche("key.drop", 81); }
    public int discussion() { return touche("key.chat", 84); }
    public int attaquer() { return touche("key.attack", SOURIS); }
    public int utiliser() { return touche("key.use", SOURIS + 1); }
    public int barre(int i) { return touche("key.hotbar." + (i + 1), 49 + i); }

    /** Ce dont une manette ou un ecran tactile a besoin. */
    public Map<String, Integer> base() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("avant", avant()); m.put("arriere", arriere()); m.put("gauche", gauche()); m.put("droite", droite());
        m.put("saut", saut()); m.put("accroupi", accroupi()); m.put("course", course()); m.put("inventaire", inventaire());
        m.put("jeter", jeter()); m.put("discussion", discussion()); m.put("attaquer", attaquer()); m.put("utiliser", utiliser());
        m.put("vue", touche("key.togglePerspective", 294)); m.put("echange", touche("key.swapOffhand", touche("key.swapHands", 70)));
        for (int i = 0; i < 9; i++) m.put("barre" + (i + 1), barre(i));
        return m;
    }

    private static final Map<String, String> VANILLA = new HashMap<>();
    static {
        String[] v = {"key.forward", "Avancer", "key.back", "Reculer", "key.left", "Aller à gauche", "key.right", "Aller à droite", "key.jump", "Sauter", "key.sneak", "S'accroupir",
            "key.sprint", "Courir", "key.inventory", "Inventaire", "key.swapOffhand", "Échanger les mains", "key.swapHands", "Échanger les mains", "key.drop", "Jeter", "key.use", "Utiliser", "key.attack", "Taper",
            "key.pickItem", "Choisir le bloc", "key.chat", "Discussion", "key.playerlist", "Liste des joueurs", "key.command", "Commande", "key.socialInteractions", "Interactions sociales",
            "key.screenshot", "Capture d'écran", "key.togglePerspective", "Changer de vue", "key.smoothCamera", "Caméra fluide", "key.fullscreen", "Plein écran", "key.spectatorOutlines", "Contours (spectateur)",
            "key.advancements", "Progrès", "key.saveToolbarActivator", "Enregistrer la barre", "key.loadToolbarActivator", "Charger la barre", "key.quickActions", "Actions rapides"};
        for (int i = 0; i < v.length; i += 2) VANILLA.put(v[i], v[i + 1]);
        for (int i = 1; i <= 9; i++) VANILLA.put("key.hotbar." + i, "Case " + i);
    }
}
