package modcast.agent;

import java.lang.instrument.Instrumentation;

public final class Startup {
    public static void launch(String args, Instrumentation inst) {
        try {
            Settings.read(args);
            Link.start();
            inst.addTransformer(new Patcher(), true);
            // Game already open: loaded classes are patched again, later ones go through the transformer
            for (Class<?> c : inst.getAllLoadedClasses()) if (Patcher.isTarget(c.getName()) && inst.isModifiableClass(c)) {
                try {
                    if (c.getName().endsWith(".GLFW")) GlfwBridge.late = true;
                    inst.retransformClasses(c);
                } catch (Throwable t) { Link.log("could not patch " + c.getName() + ": " + t); }
            }
            Link.log("agent active, Java " + System.getProperty("java.version"));
        } catch (Throwable t) {
            // A broken agent must never keep the game from starting
            System.err.println("[ModCast] agent disabled: " + t);
        }
    }
}
