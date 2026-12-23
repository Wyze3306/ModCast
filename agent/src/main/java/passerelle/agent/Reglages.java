package passerelle.agent;

public final class Reglages {
    public static volatile int port = 25590, largeur = 0, hauteur = 0, ips = 60;
    public static volatile boolean cache = false, audio = true;

    static void lire(String args) {
        if (args == null) return;
        for (String bout : args.split(";")) {
            int e = bout.indexOf('=');
            if (e < 0) continue;
            String v = bout.substring(e + 1).trim();
            switch (bout.substring(0, e).trim()) {
                case "port": port = Integer.parseInt(v); break;
                case "largeur": largeur = Integer.parseInt(v); break;
                case "hauteur": hauteur = Integer.parseInt(v); break;
                case "ips": ips = Integer.parseInt(v); break;
                case "cache": cache = v.equals("1"); break;
                case "audio": audio = v.equals("1"); break;
                default: break;
            }
        }
    }
}
