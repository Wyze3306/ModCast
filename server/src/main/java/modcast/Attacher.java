package modcast;

import com.sun.tools.attach.AgentLoadException;
import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Watches the PC: as soon as a Minecraft Java starts, whatever its launcher (CurseForge, Modrinth, Prism, official...),
 * the agent attaches to it. Nothing is changed in the game's files.
 */
public final class Attacher {
    private static final String[] LAUNCH_CLASSES = {"net.minecraft.client.main.Main", "net.minecraft.client.Minecraft", "net.minecraft.launchwrapper.Launch",
        "cpw.mods.bootstraplauncher.BootstrapLauncher", "cpw.mods.modlauncher.Launcher", "net.fabricmc.loader.", "org.quiltmc.loader.",
        "net.neoforged.", "net.minecraftforge.bootstrap.", "org.prismlauncher.EntryPoint", "org.multimc.EntryPoint", "io.github.zekerzhayard.forgewrapper",
        "top.theillusivec4.", "com.gtnewhorizons.retrofuturabootstrap.", "net.minecraft.client.ClientBrandRetriever"};
    private final Path agent;
    private final int port;
    private final String filter;
    private final Set<String> seen = new HashSet<>();

    public Attacher(Path agent, int port, String filter) { this.agent = agent; this.port = port; this.filter = filter; }

    public void start() {
        if (!Files.exists(agent)) { Log.info("agent not found: " + agent); return; }
        Thread.ofPlatform().daemon().name("attach").start(() -> {
            while (true) {
                try { search(); Thread.sleep(700); }
                catch (InterruptedException e) { return; }
                catch (Throwable t) { Log.error("looking for the game", t); }
            }
        });
    }

    private void search() {
        String self = "" + ProcessHandle.current().pid();
        for (VirtualMachineDescriptor d : VirtualMachine.list()) {
            if (d.id().equals(self) || seen.contains(d.id()) || !minecraft(d.displayName()) || !d.displayName().contains(filter)) continue;
            seen.add(d.id());
            try {
                VirtualMachine m = VirtualMachine.attach(d);
                try { m.loadAgent(agent.toAbsolutePath().toString(), "port=" + port); }
                catch (AgentLoadException e) { if (!String.valueOf(e.getMessage()).matches("(.*: )?0")) throw e; } // Java 8 answers "0": that is its way of saying everything went fine
                finally { m.detach(); }
                Log.info("attached to Minecraft (process " + d.id() + ")");
            } catch (Throwable t) { Log.info("could not attach to process " + d.id() + ": " + t.getMessage()); }
        }
    }

    static boolean minecraft(String command) {
        String c = command.split(" ")[0];
        // A dedicated server has no screen to show
        if (command.contains("--nogui") || command.contains(" nogui")) return false;
        for (String d : LAUNCH_CLASSES) if (c.startsWith(d)) return !command.toLowerCase().contains("server --");
        return false;
    }
}
