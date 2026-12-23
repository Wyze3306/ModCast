package passerelle;

import java.nio.file.Path;

public record Options(Path donnees, int portJeu, int portBedrock, int portWeb, int colonnes, int lignes, int ipsBedrock, int ipsMin, boolean sansCode, boolean journalPaquets, boolean accroche, String filtre, Path greffon, boolean fenetre) {
    static Options lire(String[] a) {
        Path d = Path.of(System.getProperty("user.home"), ".passerelle");
        int pj = 25590, pb = 19132, pw = 8090, c = 9, l = 5, i = 30, im = 15;
        boolean sc = false, jp = false, ac = true;
        String fi = "";
        Path gr = null;
        boolean fe = true;
        for (String x : a) {
            String[] kv = x.replaceFirst("^--", "").split("=", 2);
            String v = kv.length > 1 ? kv[1] : "";
            switch (kv[0]) {
                case "donnees" -> d = Path.of(v);
                case "port-jeu" -> pj = Integer.parseInt(v);
                case "port-bedrock" -> pb = Integer.parseInt(v);
                case "port-web" -> pw = Integer.parseInt(v);
                case "colonnes" -> c = Integer.parseInt(v);
                case "lignes" -> l = Integer.parseInt(v);
                case "ips" -> i = Integer.parseInt(v);
                case "ips-min" -> im = Integer.parseInt(v);
                case "sans-code" -> sc = true;
                case "accroche" -> ac = !v.equals("non");
                case "accroche-filtre" -> fi = v; // ne viser que les jeux dont la ligne de commande contient ce texte
                case "greffon" -> gr = Path.of(v);
                case "sans-fenetre" -> fe = false;
                case "journal-paquets" -> jp = true;
                default -> Journal.info("option inconnue : " + x);
            }
        }
        return new Options(d, pj, pb, pw, c, l, i, im, sc, jp, ac, fi, gr, fe);
    }
}
