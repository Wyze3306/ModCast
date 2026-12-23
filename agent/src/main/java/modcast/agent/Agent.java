package modcast.agent;

import java.io.File;
import java.lang.instrument.Instrumentation;
import java.util.jar.JarFile;

/**
 * Two ways in: attached to a Minecraft that is already running (the normal case, works with every launcher), or
 * -javaagent:modcast-agent.jar=port=NNNN;hidden=1 at startup.
 */
public final class Agent {
    public static void premain(String args, Instrumentation inst) throws Exception { launch(args, inst); }

    public static void agentmain(String args, Instrumentation inst) throws Exception {
        // ModCast was restarted: the agent already in place reconnects by itself
        if (System.getProperty("modcast.agent") == null) launch(args, inst);
    }

    private static void launch(String args, Instrumentation inst) throws Exception {
        System.setProperty("modcast.agent", "1");
        // Game classes live in different class loaders depending on Forge, Fabric or NeoForge.
        // The bootstrap loader is the only one that all of them can see.
        File self = new File(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        inst.appendToBootstrapClassLoaderSearch(new JarFile(self));
        Class.forName("modcast.agent.Startup", true, null)
             .getMethod("launch", String.class, Instrumentation.class).invoke(null, args, inst);
    }
}
