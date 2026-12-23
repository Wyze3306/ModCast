package passerelle.agent;

import java.io.File;
import java.lang.instrument.Instrumentation;
import java.util.jar.JarFile;

/**
 * Deux entrees : accroche a un Minecraft deja lance (cas normal, marche avec tous les lanceurs),
 * ou -javaagent:passerelle-agent.jar=port=NNNN;cache=1 au demarrage.
 */
public final class Agent {
    public static void premain(String args, Instrumentation inst) throws Exception { lancer(args, inst); }

    public static void agentmain(String args, Instrumentation inst) throws Exception {
        // Logiciel relance : le greffon deja en place se reconnecte tout seul
        if (System.getProperty("passerelle.greffon") == null) lancer(args, inst);
    }

    private static void lancer(String args, Instrumentation inst) throws Exception {
        System.setProperty("passerelle.greffon", "1");
        // Les classes du jeu vivent dans des chargeurs differents selon Forge/Fabric/NeoForge.
        // Le chargeur d'amorcage est le seul que toutes voient.
        File moi = new File(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        inst.appendToBootstrapClassLoaderSearch(new JarFile(moi));
        Class.forName("passerelle.agent.Demarrage", true, null)
             .getMethod("lancer", String.class, Instrumentation.class).invoke(null, args, inst);
    }
}
