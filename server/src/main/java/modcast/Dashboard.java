package modcast;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the ModCast window on the PC shows and allows. */
public final class Dashboard {
    private static final int LINES = 60;
    private final JavaGame game;
    private final Access access;
    private final Options options;
    private final Preferences preferences;
    private final ArrayDeque<String> log = new ArrayDeque<>();
    private volatile String firewall = "unknown";

    public Dashboard(JavaGame game, Access access, Options options, Preferences preferences) {
        this.game = game; this.access = access; this.options = options; this.preferences = preferences;
        Log.readers.add(l -> { synchronized (log) { log.add(l); if (log.size() > LINES) log.poll(); } });
        Thread.ofPlatform().daemon().name("firewall").start(this::checkFirewall);
    }

    /** The address this PC uses on the network. No packet is sent: we only ask Windows for the route. */
    static String address() {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(InetAddress.getByAddress(new byte[]{(byte) 192, 0, 2, 1}), 9);
            return s.getLocalAddress().getHostAddress();
        } catch (IOException | RuntimeException e) { return "127.0.0.1"; }
    }

    public Object state() {
        Map<String, Object> m = new LinkedHashMap<>();
        Path d = game.folder();
        m.put("game", game.connected());
        m.put("noImage", game.noImage());
        m.put("music", preferences.music());
        m.put("folder", d == null ? "" : d.getFileName().toString());
        m.put("players", game.players());
        m.put("address", address());
        m.put("webPort", options.webPort());
        m.put("bedrockPort", options.bedrockPort());
        m.put("code", access.code());
        m.put("noCode", options.noCode());
        m.put("devices", access.devices());
        m.put("firewall", firewall);
        synchronized (log) { m.put("log", new ArrayList<>(log)); }
        return m;
    }

    public Object act(String action, String body) {
        switch (action) {
            case "code" -> access.newCode();
            case "forget" -> access.forgetAll();
            case "firewall" -> openFirewall();
            case "music" -> preferences.music(!preferences.music());
            case "quit" -> Timers.after(200, () -> System.exit(0));
            default -> { }
        }
        return state();
    }

    private static final String RULE = "ModCast";

    private void checkFirewall() {
        try {
            Process p = new ProcessBuilder("netsh", "advfirewall", "firewall", "show", "rule", "name=" + RULE).redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            firewall = p.waitFor() == 0 ? "open" : "closed";
        } catch (IOException | InterruptedException e) { firewall = "unknown"; }
    }

    /** Windows itself asks the owner of the PC to confirm. Only devices on the same network will be able to connect. */
    private void openFirewall() {
        String java = ProcessHandle.current().info().command().orElse("");
        if (java.isEmpty() || java.contains("'") || java.contains("\"")) return;
        String rule = "advfirewall firewall add rule name=" + RULE + " dir=in action=allow enable=yes profile=any remoteip=localsubnet program=\\\"" + java + "\\\"";
        try {
            new ProcessBuilder(List.of("powershell", "-NoProfile", "-Command", "Start-Process netsh -Verb RunAs -WindowStyle Hidden -Wait -ArgumentList '" + rule + "'")).start()
                .onExit().thenRun(this::checkFirewall);
        } catch (IOException e) { Log.error("firewall", e); }
    }
}
