package passerelle;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ce que montre et permet la fenetre de Passerelle sur le PC. */
public final class Tableau {
    private static final int LIGNES = 60;
    private final JeuJava jeu;
    private final Acces acces;
    private final Options options;
    private final ArrayDeque<String> journal = new ArrayDeque<>();
    private volatile String parefeu = "inconnu";

    public Tableau(JeuJava jeu, Acces acces, Options options) {
        this.jeu = jeu; this.acces = acces; this.options = options;
        Journal.lecteurs.add(l -> { synchronized (journal) { journal.add(l); if (journal.size() > LIGNES) journal.poll(); } });
        Thread.ofPlatform().daemon().name("parefeu").start(this::verifierParefeu);
    }

    /** L'adresse par laquelle ce PC parle au reseau. Aucun paquet n'est envoye : on demande seulement la route a Windows. */
    static String adresse() {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(InetAddress.getByAddress(new byte[]{(byte) 192, 0, 2, 1}), 9);
            return s.getLocalAddress().getHostAddress();
        } catch (IOException | RuntimeException e) { return "127.0.0.1"; }
    }

    public Object etat() {
        Map<String, Object> m = new LinkedHashMap<>();
        Path d = jeu.dossier();
        m.put("jeu", jeu.connecte());
        m.put("dossier", d == null ? "" : d.getFileName().toString());
        m.put("joueurs", jeu.joueurs());
        m.put("adresse", adresse());
        m.put("portWeb", options.portWeb());
        m.put("portBedrock", options.portBedrock());
        m.put("code", acces.code());
        m.put("sansCode", options.sansCode());
        m.put("appareils", acces.appareils());
        m.put("parefeu", parefeu);
        synchronized (journal) { m.put("journal", new ArrayList<>(journal)); }
        return m;
    }

    public Object agir(String action, String corps) {
        switch (action) {
            case "code" -> acces.nouveauCode();
            case "oublier" -> acces.toutOublier();
            case "parefeu" -> ouvrirParefeu();
            case "quitter" -> Minuteur.dans(200, () -> System.exit(0));
            default -> { }
        }
        return etat();
    }

    private static final String REGLE = "Passerelle";

    private void verifierParefeu() {
        try {
            Process p = new ProcessBuilder("netsh", "advfirewall", "firewall", "show", "rule", "name=" + REGLE).redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            parefeu = p.waitFor() == 0 ? "ouvert" : "ferme";
        } catch (IOException | InterruptedException e) { parefeu = "inconnu"; }
    }

    /** Windows demande lui-meme l'accord du proprietaire du PC. Seuls les appareils du meme reseau pourront entrer. */
    private void ouvrirParefeu() {
        String java = ProcessHandle.current().info().command().orElse("");
        if (java.isEmpty() || java.contains("'") || java.contains("\"")) return;
        String regle = "advfirewall firewall add rule name=" + REGLE + " dir=in action=allow enable=yes profile=any remoteip=localsubnet program=\\\"" + java + "\\\"";
        try {
            new ProcessBuilder(List.of("powershell", "-NoProfile", "-Command", "Start-Process netsh -Verb RunAs -WindowStyle Hidden -Wait -ArgumentList '" + regle + "'")).start()
                .onExit().thenRun(this::verifierParefeu);
        } catch (IOException e) { Journal.erreur("pare-feu", e); }
    }
}
