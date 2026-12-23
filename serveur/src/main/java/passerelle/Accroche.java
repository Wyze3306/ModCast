package passerelle;

import com.sun.tools.attach.AgentLoadException;
import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Surveille le PC : des qu'un Minecraft Java demarre, quel que soit son lanceur (CurseForge, Modrinth, Prism, officiel...),
 * le greffon s'y accroche. Rien n'est modifie sur le disque du jeu.
 */
public final class Accroche {
    private static final String[] DEMARREURS = {"net.minecraft.client.main.Main", "net.minecraft.client.Minecraft", "net.minecraft.launchwrapper.Launch",
        "cpw.mods.bootstraplauncher.BootstrapLauncher", "cpw.mods.modlauncher.Launcher", "net.fabricmc.loader.", "org.quiltmc.loader.",
        "net.neoforged.", "net.minecraftforge.bootstrap.", "org.prismlauncher.EntryPoint", "org.multimc.EntryPoint", "io.github.zekerzhayard.forgewrapper",
        "top.theillusivec4.", "com.gtnewhorizons.retrofuturabootstrap.", "net.minecraft.client.ClientBrandRetriever"};
    private final Path greffon;
    private final int port;
    private final String filtre;
    private final Set<String> vus = new HashSet<>();

    public Accroche(Path greffon, int port, String filtre) { this.greffon = greffon; this.port = port; this.filtre = filtre; }

    public void demarrer() {
        if (!Files.exists(greffon)) { Journal.info("greffon introuvable : " + greffon); return; }
        Thread.ofPlatform().daemon().name("accroche").start(() -> {
            while (true) {
                try { chercher(); Thread.sleep(700); }
                catch (InterruptedException e) { return; }
                catch (Throwable t) { Journal.erreur("recherche du jeu", t); }
            }
        });
    }

    private void chercher() {
        String moi = "" + ProcessHandle.current().pid();
        for (VirtualMachineDescriptor d : VirtualMachine.list()) {
            if (d.id().equals(moi) || vus.contains(d.id()) || !minecraft(d.displayName()) || !d.displayName().contains(filtre)) continue;
            vus.add(d.id());
            try {
                VirtualMachine m = VirtualMachine.attach(d);
                try { m.loadAgent(greffon.toAbsolutePath().toString(), "port=" + port); }
                catch (AgentLoadException e) { if (!String.valueOf(e.getMessage()).matches("(.*: )?0")) throw e; } // Java 8 repond "0" : c'est sa facon de dire que tout va bien
                finally { m.detach(); }
                Journal.info("accroche a Minecraft (processus " + d.id() + ")");
            } catch (Throwable t) { Journal.info("accroche refusee par le processus " + d.id() + " : " + t.getMessage()); }
        }
    }

    static boolean minecraft(String commande) {
        String c = commande.split(" ")[0];
        // Un serveur dedie n'a pas d'ecran a montrer
        if (commande.contains("--nogui") || commande.contains(" nogui")) return false;
        for (String d : DEMARREURS) if (c.startsWith(d)) return !commande.toLowerCase().contains("server --");
        return false;
    }
}
