package modcast;

import modcast.bedrock.BedrockServer;
import modcast.bedrock.Sounds;
import modcast.web.WebServer;

import java.io.IOException;
import java.net.BindException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Main {
    /** Lets a second start show the window of the first one. */
    private static final String LINK = "dashboard.txt";

    public static void main(String[] a) throws Exception {
        Options o = Options.read(a);
        Files.createDirectories(o.data());
        JavaGame game;
        try { game = new JavaGame(o.gamePort(), o.data().resolve("image.bin")); }
        catch (BindException e) {
            Log.info("ModCast is already open on this PC.");
            if (o.window() && Files.exists(o.data().resolve(LINK))) open(Files.readString(o.data().resolve(LINK)));
            System.exit(2);
            return;
        }
        Access access = new Access(o.data(), o.noCode());
        Preferences preferences = new Preferences(o.data());
        Dashboard dashboard = new Dashboard(game, access, o, preferences);
        new WebServer(game, access, dashboard, o.webPort()).start(o.data());
        try { new BedrockServer(game, access, o, new Sounds(game, o, preferences)).start(); }
        catch (Exception e) { Log.error("Bedrock unavailable, port " + o.bedrockPort(), e); }
        if (o.attach()) new Attacher(agent(o), o.gamePort(), o.filter()).start();
        String address = "http://127.0.0.1:" + o.webPort() + "/pc#" + access.pcSecret;
        Files.writeString(o.data().resolve(LINK), address);
        if (o.window()) open(address); else Log.info("dashboard: " + address);
        Thread.currentThread().join();
    }

    private static Path agent(Options o) throws Exception {
        if (o.agent() != null) return o.agent();
        return Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolveSibling("modcast-agent.jar");
    }

    private static void open(String address) {
        try { new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", address).start(); }
        catch (IOException e) { Log.info("open this address on this PC: " + address); }
    }
}
