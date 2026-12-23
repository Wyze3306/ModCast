package modcast.bedrock;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import modcast.JavaGame;
import modcast.Log;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * The sounds of the player's own Minecraft and mods, turned into a Bedrock resource pack on this PC.
 * Nothing is downloaded and nothing leaves the local network. Bedrock keeps the pack, so each device receives it once.
 */
final class SoundPack {
    static final String VERSION = "1.0.0";
    private static final String LIST = "modcast.json";
    /** Raise when the content of the pack changes for the same sounds. */
    private static final int FORMAT = 1;
    private static final int KEPT = 2;

    /** One line of the list stored inside the pack. */
    record Sound(int n, int rate, int channels, long length, boolean streamed) { String name() { return "modcast." + n; } }
    private record Key(int rate, int channels, int length, boolean streamed, String shape) {}
    /** Where a sound comes from: a whole file, or a part of the temporary file that gathers what mods contain. hash = its content. */
    private record Found(String hash, Path file, long at, int length) {
        byte[] read() throws IOException { return length < 0 ? Files.readAllBytes(file) : slice(file, at, length); }
    }
    private record Spool(Path file, OutputStream out, long[] size) {}

    final UUID id;
    final Path file;
    final long size;
    final byte[] sha256;
    private final List<Sound> sounds;
    private final Map<Key, Sound> known = new ConcurrentHashMap<>();
    /** The drawing of every sound, once prepare() is done. */
    private volatile short[][] shapes;

    private SoundPack(Path f) throws IOException {
        file = f;
        size = Files.size(f);
        String n = f.getFileName().toString();
        id = UUID.fromString(n.substring(7, n.length() - 4));
        try (ZipFile z = new ZipFile(f.toFile()); InputStream i = z.getInputStream(z.getEntry(LIST))) {
            sounds = List.of(new Gson().fromJson(new String(i.readAllBytes(), StandardCharsets.UTF_8), Sound[].class));
        }
        MessageDigest d = sha();
        try (InputStream i = Files.newInputStream(f)) { byte[] b = new byte[1 << 16]; for (int k; (k = i.read(b)) > 0; ) d.update(b, 0, k); }
        sha256 = d.digest();
    }

    int count() { return sounds.size(); }

    byte[] part(int index, int partSize) throws IOException {
        long from = (long) index * partSize;
        return slice(file, from, (int) Math.max(0, Math.min(partSize, size - from)));
    }
    private static byte[] slice(Path f, long from, int length) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f.toFile(), "r")) {
            byte[] b = new byte[length];
            r.seek(from);
            r.readFully(b);
            return b;
        }
    }

    /** Which file is this? Length first, then the drawing of its loudness decides. Null when nothing looks like it. */
    Sound find(JavaGame.Sound s) {
        Key k = new Key(s.rate(), s.channels(), s.length(), s.streamed(), Arrays.toString(s.shape()));
        Sound known = this.known.get(k);
        if (known != null) return known.n < 0 ? null : known;
        List<Sound> c = new ArrayList<>(sounds.stream().filter(x -> x.rate == s.rate() && x.channels == s.channels() && x.streamed == s.streamed()
            && (s.streamed() || Math.abs(x.length - s.length()) <= 2048)).sorted(Comparator.comparingLong(x -> Math.abs(x.length - s.length()))).toList());
        Sound best = null;
        double least = 0.25;
        short[][] ready = s.streamed() ? null : shapes;
        if (ready != null && !c.isEmpty()) {
            Map<Sound, Double> d = new HashMap<>();
            for (Sound x : c) d.put(x, distance(stretch(ready[x.n], x.length, s.length()), s.shape()));
            c.sort(Comparator.comparingDouble(d::get));
            Sound first = c.get(0);
            if (first.length == s.length() && d.get(first) < 0.05) { this.known.put(k, first); return first; }
            // Before 1.13 the length is not exact: the most likely ones are compared for real
            c = c.subList(0, Math.min(4, c.size()));
        }
        try (ZipFile z = new ZipFile(file.toFile())) {
            for (Sound x : c) {
                // Since 1.13 the game keeps the exact length: other lengths are only worth reading when no exact one fits
                if (x.length != s.length() && best != null && best.length == s.length() && least < 0.05) break;
                double d = distance(Ogg.shape(read(z, x), s.length()), s.shape());
                if (d < least) { least = d; best = x; }
            }
        } catch (IOException | RuntimeException e) { Log.error("sound", e); }
        this.known.put(k, best == null ? new Sound(-1, 0, 0, 0, false) : best);
        return best;
    }

    private static byte[] read(ZipFile z, Sound x) throws IOException {
        try (InputStream i = z.getInputStream(z.getEntry(path(x.n)))) { return i.readAllBytes(); }
    }

    /** Draws every sound ahead of time, so that none is late the first time it is played. Kept beside the pack. */
    void prepare() throws IOException {
        Path f = file.resolveSibling(file.getFileName().toString().replace(".zip", ".shapes"));
        short[][] all = new short[sounds.size()][Ogg.SHAPE];
        int size = all.length * Ogg.SHAPE * 2;
        if (Files.exists(f) && Files.size(f) == size) {
            ShortBuffer b = ByteBuffer.wrap(Files.readAllBytes(f)).asShortBuffer();
            for (short[] a : all) b.get(a);
        } else {
            ByteBuffer b = ByteBuffer.allocate(size);
            try (ZipFile z = new ZipFile(file.toFile())) {
                for (Sound x : sounds) {
                    if (!x.streamed) try { all[x.n] = Ogg.shape(read(z, x), (int) x.length); } catch (RuntimeException damaged) { }
                    for (short v : all[x.n]) b.putShort(v);
                }
            }
            Files.write(f, b.array());
        }
        shapes = all;
    }

    /** The same drawing if the sound were followed by silence, or cut, up to another length. */
    static short[] stretch(short[] a, long from, long to) {
        if (from == to) return a;
        int n = a.length;
        short[] r = new short[n];
        for (int i = 0; i < n; i++) {
            double x = (double) i * to / from, y = (double) (i + 1) * to / from, sum = 0;
            for (int k = (int) x; k < n && k < y; k++) sum += a[k] * (Math.min(y, k + 1) - Math.max(x, k));
            r[i] = (short) (sum / (y - x));
        }
        return r;
    }

    /** 0 = same drawing, 1 = nothing in common. */
    static double distance(short[] a, short[] b) {
        long d = 0, n = 32;
        for (int i = 0; i < a.length; i++) { d += Math.abs(a[i] - b[i]); n += a[i] + b[i]; }
        return Math.max(0, d - 16) / (double) n;
    }

    private static String path(int n) { return "sounds/modcast/" + n + ".ogg"; }

    // ---- making the pack
    static SoundPack of(JavaGame game, Path data, boolean music) throws IOException {
        Path folder = game.folder();
        Map<String, Found> found = new TreeMap<>();
        Set<String> streamed = new HashSet<>();
        Path temp = data.resolve("sounds.tmp");
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp), 1 << 16)) {
            Spool spool = new Spool(temp, out, new long[1]);
            for (Path a : assets(folder, game.assets())) index(a, game.assetIndex(), found, streamed);
            for (Path p : list(folder.resolve("mods"), ".jar")) archive(p, found, streamed, spool);
            String options = Files.exists(folder.resolve("options.txt")) ? new String(Files.readAllBytes(folder.resolve("options.txt")), StandardCharsets.UTF_8) : "";
            for (Path p : list(folder.resolve("resourcepacks"), ".zip")) if (options.contains(p.getFileName().toString())) archive(p, found, streamed, spool);
        }
        if (!music) found.keySet().removeIf(k -> isStreamed(k, streamed));

        MessageDigest d = sha();
        d.update((byte) FORMAT);
        found.forEach((k, v) -> d.update((k + v.hash + isStreamed(k, streamed)).getBytes(StandardCharsets.UTF_8)));
        long[] h = {0, 0};
        byte[] b = d.digest();
        for (int i = 0; i < 16; i++) h[i / 8] = h[i / 8] << 8 | b[i] & 255;
        // The bits that make it a valid version 4 identifier
        UUID id = new UUID(h[0] & ~0xF000L | 0x4000L, h[1] & 0x3FFFFFFFFFFFFFFFL | 0x8000000000000000L);
        Path f = data.resolve("sounds-" + id + ".zip");
        if (!Files.exists(f)) write(f, id, found, streamed);
        else Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
        Files.deleteIfExists(temp);
        clean(data);
        return new SoundPack(f);
    }

    private static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** Each modpack has its own pack: only the last ones used stay on the disk. */
    private static void clean(Path data) throws IOException {
        List<Path> l = new ArrayList<>(list(data, ".zip"));
        l.removeIf(p -> !p.getFileName().toString().matches("sounds-[0-9a-f-]{36}\\.zip"));
        l.sort(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed());
        for (Path p : l.subList(Math.min(KEPT, l.size()), l.size())) try {
            Files.delete(p);
            Files.deleteIfExists(p.resolveSibling(p.getFileName().toString().replace(".zip", ".shapes")));
        } catch (IOException ignore) { }
    }

    private static List<Path> list(Path d, String end) {
        if (!Files.isDirectory(d)) return List.of();
        try (Stream<Path> s = Files.list(d)) { return s.filter(p -> p.toString().toLowerCase().endsWith(end)).sorted().toList(); }
        catch (IOException e) { return List.of(); }
    }

    /** The folder given on the command line, or for launchers that hide it, the nearest "assets" folder. */
    private static List<Path> assets(Path folder, Path given) {
        if (given != null && Files.isDirectory(given.resolve("indexes"))) return List.of(given);
        for (Path p = folder; p != null; p = p.getParent()) if (Files.isDirectory(p.resolve("assets/indexes"))) return List.of(p.resolve("assets"));
        String home = System.getenv("APPDATA");
        Path p = home == null ? null : Path.of(home, ".minecraft", "assets");
        return p != null && Files.isDirectory(p.resolve("indexes")) ? List.of(p) : List.of();
    }

    /** Minecraft's own sounds: files named after their content, listed in an index. Without its name, every index is read. */
    private static void index(Path assets, String name, Map<String, Found> found, Set<String> streamed) throws IOException {
        Path one = assets.resolve("indexes").resolve(name + ".json");
        for (Path f : !name.isEmpty() && Files.exists(one) ? List.of(one) : list(assets.resolve("indexes"), ".json")) {
            JsonObject o = json(Files.readAllBytes(f));
            if (o == null || !o.has("objects")) continue;
            for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("objects").entrySet()) {
                String k = e.getKey(), h = e.getValue().getAsJsonObject().get("hash").getAsString();
                if (!h.matches("[0-9a-f]{40}")) continue;
                Path p = assets.resolve("objects").resolve(h.substring(0, 2)).resolve(h);
                if (k.endsWith("sounds.json") && Files.exists(p)) streams(Files.readAllBytes(p), "minecraft", streamed);
                else if (k.endsWith(".ogg") && Files.exists(p)) found.put(k + (f.equals(one) ? "" : "@" + h), new Found(h, p, 0, -1));
            }
        }
    }

    private static void archive(Path p, Map<String, Found> found, Set<String> streamed, Spool spool) {
        try (InputStream i = Files.newInputStream(p)) { archive(i, found, streamed, spool, 0); } catch (IOException | RuntimeException e) { Log.info("sounds of " + p.getFileName() + " not read: " + e.getMessage()); }
    }
    /** Sounds of a mod or a resource pack, and of the mods packed inside it. */
    private static void archive(InputStream i, Map<String, Found> found, Set<String> streamed, Spool spool, int depth) throws IOException {
        ZipInputStream z = new ZipInputStream(i);
        for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
            String n = e.getName();
            if (depth == 0 && n.endsWith(".jar")) { archive(z, found, streamed, spool, 1); continue; }
            if (!n.startsWith("assets/")) continue;
            String k = n.substring(7);
            if (k.matches("[^/]+/sounds\\.json")) streams(z.readAllBytes(), k.substring(0, k.indexOf('/')), streamed);
            else if (k.endsWith(".ogg") && k.contains("/sounds/")) {
                byte[] b = z.readAllBytes();
                found.put(k, new Found(HexFormat.of().formatHex(sha().digest(b)).substring(0, 40), spool.file, spool.size[0], b.length));
                spool.out.write(b);
                spool.size[0] += b.length;
            }
        }
    }

    private static JsonObject json(byte[] b) {
        try { return new Gson().fromJson(new String(b, StandardCharsets.UTF_8), JsonObject.class); } catch (RuntimeException e) { return null; }
    }

    /** Sounds the game reads piece by piece (music, discs, long ambiences) are marked in sounds.json. */
    private static void streams(byte[] b, String space, Set<String> streamed) {
        JsonObject o = json(b);
        if (o == null) return;
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            if (!e.getValue().isJsonObject() || !(e.getValue().getAsJsonObject().get("sounds") instanceof JsonArray l)) continue;
            for (JsonElement x : l) if (x.isJsonObject() && x.getAsJsonObject().has("stream") && x.getAsJsonObject().get("stream").getAsBoolean()) {
                String n = x.getAsJsonObject().get("name").getAsString();
                int c = n.indexOf(':');
                streamed.add((c < 0 ? space : n.substring(0, c)) + "/sounds/" + n.substring(c + 1) + ".ogg");
            }
        }
    }
    private static boolean isStreamed(String key, Set<String> streamed) { return streamed.contains(key.replaceFirst("@.*", "")); }

    private static void write(Path f, UUID id, Map<String, Found> found, Set<String> streamed) throws IOException {
        long t = System.nanoTime();
        Path temp = f.resolveSibling(f.getFileName() + ".part");
        List<Sound> l = new ArrayList<>();
        Map<String, Object> definitions = new LinkedHashMap<>();
        Set<String> done = new HashSet<>();
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(temp), 1 << 16))) {
            add(z, "manifest.json", new Gson().toJson(Map.of("format_version", 2,
                "header", Map.of("name", "ModCast sounds", "description", "Sounds of your Minecraft Java and its mods", "uuid", id.toString(), "version", List.of(1, 0, 0), "min_engine_version", List.of(1, 21, 0)),
                "modules", List.of(Map.of("type", "resources", "uuid", new UUID(id.getMostSignificantBits() ^ 1L << 32, id.getLeastSignificantBits()).toString(), "version", List.of(1, 0, 0))))).getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, Found> e : found.entrySet()) {
                boolean s = isStreamed(e.getKey(), streamed);
                if (!done.add(e.getValue().hash + s)) continue;
                byte[] b = e.getValue().read();
                Ogg o = Ogg.read(b);
                if (o == null) continue;
                Sound x = new Sound(l.size(), o.rate(), o.channels(), o.length(), s);
                l.add(x);
                add(z, path(x.n), b);
                definitions.put(x.name(), Map.of("category", "player", "min_distance", 16.0, "max_distance", 64.0,
                    "sounds", List.of(Map.of("name", path(x.n).replace(".ogg", ""), "stream", s, "load_on_low_memory", true))));
            }
            add(z, "sounds/sound_definitions.json", new Gson().toJson(Map.of("format_version", "1.20.20", "sound_definitions", definitions)).getBytes(StandardCharsets.UTF_8));
            add(z, LIST, new Gson().toJson(l).getBytes(StandardCharsets.UTF_8));
        }
        Files.move(temp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Log.info(String.format(java.util.Locale.ROOT, "sounds for Bedrock ready: %d sounds, %d MB, %.1f s", l.size(), Files.size(f) >> 20, (System.nanoTime() - t) / 1e9));
    }

    /** Stored as is: sound files do not get any smaller. */
    private static void add(ZipOutputStream z, String name, byte[] b) throws IOException {
        ZipEntry e = new ZipEntry(name);
        CRC32 c = new CRC32();
        c.update(b);
        e.setMethod(ZipEntry.STORED);
        e.setSize(b.length); e.setCompressedSize(b.length); e.setCrc(c.getValue());
        z.putNextEntry(e);
        z.write(b);
        z.closeEntry();
    }
}
