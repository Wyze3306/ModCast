package modcast.agent;

public final class Settings {
    public static volatile int port = 25590, width = 0, height = 0, fps = 60;
    public static volatile boolean hidden = false, audio = true;

    static void read(String args) {
        if (args == null) return;
        for (String part : args.split(";")) {
            int e = part.indexOf('=');
            if (e < 0) continue;
            String v = part.substring(e + 1).trim();
            switch (part.substring(0, e).trim()) {
                case "port": port = Integer.parseInt(v); break;
                case "width": width = Integer.parseInt(v); break;
                case "height": height = Integer.parseInt(v); break;
                case "fps": fps = Integer.parseInt(v); break;
                case "hidden": hidden = v.equals("1"); break;
                case "audio": audio = v.equals("1"); break;
                default: break;
            }
        }
    }
}
