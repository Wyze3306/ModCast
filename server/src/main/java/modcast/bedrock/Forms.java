package modcast.bedrock;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import org.cloudburstmc.protocol.bedrock.packet.ModalFormRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.ModalFormResponsePacket;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Windows of the Bedrock game itself: usable with a gamepad, a finger or a mouse. */
final class Forms {
    private final Player player;
    private final Map<Integer, Consumer<String>> pending = new ConcurrentHashMap<>();
    private int nextId = 1;

    Forms(Player j) { player = j; }

    /** choice receives the number of the button, or -1 if the player closes the form. */
    void buttons(String title, String text, List<String> names, IntConsumer choice) {
        show(Map.of("type", "form", "title", title, "content", text, "buttons", names.stream().map(n -> Map.of("text", n)).toList()),
            r -> choice.accept(r == null ? -1 : JsonParser.parseString(r).getAsInt()));
    }

    /** onText receives the text, or null if the player closes the form. */
    void ask(String title, String text, String field, String example, Consumer<String> onText) {
        show(Map.of("type", "custom_form", "title", title, "content", List.of(Map.of("type", "label", "text", text),
            Map.of("type", "input", "text", field, "placeholder", example, "default", ""))), r -> {
            if (r == null) { onText.accept(null); return; }
            // Depending on the version, the fixed label counts as an answer or not: the input is always the last one
            JsonArray a = JsonParser.parseString(r).getAsJsonArray();
            var v = a.isEmpty() ? JsonNull.INSTANCE : a.get(a.size() - 1);
            onText.accept(v.isJsonNull() ? "" : v.getAsString());
        });
    }

    private synchronized void show(Object form, Consumer<String> next) {
        int n = nextId++;
        pending.put(n, next);
        var p = new ModalFormRequestPacket();
        p.setFormId(n);
        p.setFormData(new Gson().toJson(form));
        player.send(p);
    }

    void response(ModalFormResponsePacket p) {
        Consumer<String> s = pending.remove(p.getFormId());
        String d = p.getFormData();
        if (s != null) s.accept(d == null || d.isBlank() || d.trim().equals("null") ? null : d.trim());
    }
}
