package passerelle;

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

/** Qui a le droit de prendre les commandes : un code affiche sur le PC, demande une seule fois par appareil. */
public final class Acces {
    private static final int ESSAIS = 5;
    private static final long PUNITION = 60_000;
    private static final SecureRandom HASARD = new SecureRandom();

    private static final class Fichier { Set<String> bedrock = new LinkedHashSet<>(), navigateurs = new LinkedHashSet<>(); }
    private record Rates(int nombre, long jusqua) {}

    private final Path chemin;
    private final boolean ouvert;
    private final Fichier f;
    private final Map<String, Rates> rates = new HashMap<>();
    private String code;
    /** Reserve au tableau de bord ouvert sur ce PC. */
    public final String secretPc = hasard(16);

    public Acces(Path dossier, boolean ouvert) throws IOException {
        chemin = dossier.resolve("acces.json");
        this.ouvert = ouvert;
        Fichier l = Files.exists(chemin) ? new Gson().fromJson(Files.readString(chemin), Fichier.class) : null;
        f = l == null ? new Fichier() : l;
        nouveauCode();
    }

    private static String hasard(int octets) { byte[] b = new byte[octets]; HASARD.nextBytes(b); return HexFormat.of().formatHex(b); }
    public synchronized String code() { return code; }
    public synchronized void nouveauCode() { code = String.format("%06d", HASARD.nextInt(1_000_000)); }

    /** qui = adresse ou compte : chacun n'a droit qu'a quelques essais, sinon le code se devinerait. */
    public synchronized boolean essayer(String qui, String propose) {
        Rates r = rates.getOrDefault(qui, new Rates(0, 0));
        if (System.currentTimeMillis() < r.jusqua) return false;
        if (egal(code, propose == null ? "" : propose.replaceAll("\\D", ""))) { rates.remove(qui); return true; }
        int n = r.nombre + 1;
        rates.put(qui, n >= ESSAIS ? new Rates(0, System.currentTimeMillis() + PUNITION) : new Rates(n, 0));
        if (n >= ESSAIS) { nouveauCode(); Journal.info("trop d'essais rates : nouveau code d'acces"); }
        return false;
    }

    private static boolean egal(String a, String b) { return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)); }

    private static String empreinte(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public synchronized boolean bedrockConnu(String xuid) { return ouvert || f.bedrock.contains(xuid); }
    public synchronized void retenirBedrock(String xuid) { f.bedrock.add(xuid); ecrire(); }
    public synchronized boolean navigateurConnu(String jeton) { return ouvert || jeton != null && f.navigateurs.contains(empreinte(jeton)); }
    public synchronized String retenirNavigateur() { String j = hasard(24); f.navigateurs.add(empreinte(j)); ecrire(); return j; }
    public synchronized void toutOublier() { f.bedrock.clear(); f.navigateurs.clear(); ecrire(); nouveauCode(); }
    public synchronized int appareils() { return f.bedrock.size() + f.navigateurs.size(); }

    private void ecrire() {
        try { Files.writeString(chemin, new Gson().toJson(f)); } catch (IOException e) { Journal.erreur("acces.json", e); }
    }
}
