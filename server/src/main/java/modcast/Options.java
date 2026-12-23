package modcast;

import java.nio.file.Path;

public record Options(Path data, int gamePort, int bedrockPort, int webPort, int columns, int rows, int bedrockFps, int minFps, boolean noCode, boolean packetLog, boolean attach, String filter, Path agent, boolean window) {
    static Options read(String[] args) {
        Path data = Path.of(System.getProperty("user.home"), ".modcast"), agent = null;
        int gamePort = 25590, bedrockPort = 19132, webPort = 8090, columns = 9, rows = 5, fps = 30, minFps = 15;
        boolean noCode = false, packetLog = false, attach = true, window = true;
        String filter = "";
        for (String a : args) {
            String[] kv = a.replaceFirst("^--", "").split("=", 2);
            String v = kv.length > 1 ? kv[1] : "";
            switch (kv[0]) {
                case "data" -> data = Path.of(v);
                case "game-port" -> gamePort = Integer.parseInt(v);
                case "bedrock-port" -> bedrockPort = Integer.parseInt(v);
                case "web-port" -> webPort = Integer.parseInt(v);
                case "columns" -> columns = Integer.parseInt(v);
                case "rows" -> rows = Integer.parseInt(v);
                case "fps" -> fps = Integer.parseInt(v);
                case "min-fps" -> minFps = Integer.parseInt(v);
                case "no-code" -> noCode = true;
                case "preview" -> System.setProperty("modcast.preview", "true");
                case "attach" -> attach = !v.equals("no");
                case "attach-filter" -> filter = v; // only games whose command line contains this text
                case "agent" -> agent = Path.of(v);
                case "no-window" -> window = false;
                case "packet-log" -> packetLog = true;
                default -> Log.info("unknown option: " + a);
            }
        }
        return new Options(data, gamePort, bedrockPort, webPort, columns, rows, fps, minFps, noCode, packetLog, attach, filter, agent, window);
    }
}
