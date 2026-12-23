package modcast;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Who is allowed to take control: a code shown on the PC, asked only once per device. */
public final class Access {
    private static final int ATTEMPTS = 5;
    private static final long PENALTY = 60_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final class Saved { Set<String> bedrock = new LinkedHashSet<>(), browsers = new LinkedHashSet<>(); }
    private record Failures(int count, long until) {}

    private final Path path;
    private final boolean open;
    private final Saved f;
    private final Map<String, Failures> failures = new HashMap<>();
    private String code;
    /** Only for the dashboard opened on this PC. */
    public final String pcSecret = random(16);

    public Access(Path folder, boolean open) throws IOException {
        path = folder.resolve("access.json");
        this.open = open;
        Saved l = Files.exists(path) ? new Gson().fromJson(Files.readString(path), Saved.class) : null;
        f = l == null ? new Saved() : l;
        newCode();
    }

    private static String random(int bytes) { byte[] b = new byte[bytes]; RANDOM.nextBytes(b); return HexFormat.of().formatHex(b); }
    public synchronized String code() { return code; }
    public synchronized void newCode() { code = String.format(java.util.Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000)); }

    /** who = address or account: everyone only gets a few attempts, otherwise the code could be guessed. */
    public synchronized boolean attempt(String who, String given) {
        Failures r = failures.getOrDefault(who, new Failures(0, 0));
        if (System.currentTimeMillis() < r.until) return false;
        if (same(code, given == null ? "" : given.replaceAll("\\D", ""))) { failures.remove(who); return true; }
        int n = r.count + 1;
        failures.put(who, n >= ATTEMPTS ? new Failures(0, System.currentTimeMillis() + PENALTY) : new Failures(n, 0));
        if (n >= ATTEMPTS) { newCode(); Log.info("too many failed attempts: new access code"); }
        return false;
    }

    private static boolean same(String a, String b) { return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)); }

    private static String hash(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public synchronized boolean bedrockKnown(String xuid) { return open || f.bedrock.contains(xuid); }
    public synchronized void rememberBedrock(String xuid) { f.bedrock.add(xuid); save(); }
    public synchronized boolean browserKnown(String token) { return open || token != null && f.browsers.contains(hash(token)); }
    public synchronized String rememberBrowser() { String j = random(24); f.browsers.add(hash(j)); save(); return j; }
    public synchronized void forgetAll() { f.bedrock.clear(); f.browsers.clear(); save(); newCode(); }
    public synchronized int devices() { return f.bedrock.size() + f.browsers.size(); }

    private void save() {
        try { Files.writeString(path, new Gson().toJson(f)); } catch (IOException e) { Log.error("access.json", e); }
    }
}
