package passerelle.bedrock;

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

/** Les fenetres du jeu Bedrock lui-meme : utilisables a la manette, au doigt et a la souris. */
final class Fiches {
    private final Joueur joueur;
    private final Map<Integer, Consumer<String>> attendues = new ConcurrentHashMap<>();
    private int suivante = 1;

    Fiches(Joueur j) { joueur = j; }

    /** choix recoit le numero du bouton, ou -1 si le joueur ferme. */
    void boutons(String titre, String texte, List<String> noms, IntConsumer choix) {
        montrer(Map.of("type", "form", "title", titre, "content", texte, "buttons", noms.stream().map(n -> Map.of("text", n)).toList()),
            r -> choix.accept(r == null ? -1 : JsonParser.parseString(r).getAsInt()));
    }

    /** ecrit recoit le texte, ou null si le joueur ferme. */
    void question(String titre, String texte, String champ, String exemple, Consumer<String> ecrit) {
        montrer(Map.of("type", "custom_form", "title", titre, "content", List.of(Map.of("type", "label", "text", texte),
            Map.of("type", "input", "text", champ, "placeholder", exemple, "default", ""))), r -> {
            if (r == null) { ecrit.accept(null); return; }
            // Selon la version, le texte fixe compte ou non comme une reponse : la saisie est toujours la derniere
            JsonArray a = JsonParser.parseString(r).getAsJsonArray();
            var v = a.isEmpty() ? JsonNull.INSTANCE : a.get(a.size() - 1);
            ecrit.accept(v.isJsonNull() ? "" : v.getAsString());
        });
    }

    private synchronized void montrer(Object fiche, Consumer<String> suite) {
        int n = suivante++;
        attendues.put(n, suite);
        var p = new ModalFormRequestPacket();
        p.setFormId(n);
        p.setFormData(new Gson().toJson(fiche));
        joueur.envoyer(p);
    }

    void reponse(ModalFormResponsePacket p) {
        Consumer<String> s = attendues.remove(p.getFormId());
        String d = p.getFormData();
        if (s != null) s.accept(d == null || d.isBlank() || d.trim().equals("null") ? null : d.trim());
    }
}
