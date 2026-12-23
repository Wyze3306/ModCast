package passerelle;

import passerelle.bedrock.ServeurBedrock;
import passerelle.web.ServeurWeb;

import java.io.IOException;
import java.net.BindException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Principal {
    public static void main(String[] a) throws Exception {
        Options o = Options.lire(a);
        Files.createDirectories(o.donnees());
        JeuJava jeu;
        try { jeu = new JeuJava(o.portJeu(), o.donnees().resolve("image.bin")); }
        catch (BindException e) { Journal.info("Passerelle est deja ouvert sur ce PC."); System.exit(2); return; }
        Acces acces = new Acces(o.donnees(), o.sansCode());
        Tableau tableau = new Tableau(jeu, acces, o);
        new ServeurWeb(jeu, acces, tableau, o.portWeb()).demarrer(o.donnees());
        try { new ServeurBedrock(jeu, acces, o).demarrer(); }
        catch (Exception e) { Journal.erreur("Bedrock indisponible, port " + o.portBedrock(), e); }
        if (o.accroche()) new Accroche(greffon(o), o.portJeu(), o.filtre()).demarrer();
        String adresse = "http://127.0.0.1:" + o.portWeb() + "/pc#" + acces.secretPc;
        if (o.fenetre()) ouvrir(adresse); else Journal.info("tableau de bord : " + adresse);
        Thread.currentThread().join();
    }

    private static Path greffon(Options o) throws Exception {
        if (o.greffon() != null) return o.greffon();
        return Path.of(Principal.class.getProtectionDomain().getCodeSource().getLocation().toURI()).resolveSibling("passerelle-agent.jar");
    }

    private static void ouvrir(String adresse) {
        try { new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", adresse).start(); }
        catch (IOException e) { Journal.info("ouvre cette adresse sur ce PC : " + adresse); }
    }
}
