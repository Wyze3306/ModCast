package passerelle.agent;

import java.lang.instrument.Instrumentation;

public final class Demarrage {
    public static void lancer(String args, Instrumentation inst) {
        try {
            Reglages.lire(args);
            Lien.demarrer();
            inst.addTransformer(new Greffe(), true);
            // Jeu deja ouvert : les classes chargees sont reprises, celles a venir passeront par la greffe
            for (Class<?> c : inst.getAllLoadedClasses()) if (Greffe.concerne(c.getName()) && inst.isModifiableClass(c)) {
                try {
                    if (c.getName().endsWith(".GLFW")) PontGlfw.tardif = true;
                    inst.retransformClasses(c);
                } catch (Throwable t) { Lien.journal("reprise impossible de " + c.getName() + " : " + t); }
            }
            Lien.journal("greffon actif, Java " + System.getProperty("java.version"));
        } catch (Throwable t) {
            // Un greffon en panne ne doit jamais empecher le jeu de demarrer
            System.err.println("[Passerelle] greffon desactive : " + t);
        }
    }
}
