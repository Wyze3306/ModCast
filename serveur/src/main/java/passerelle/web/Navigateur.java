package passerelle.web;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import passerelle.Acces;
import passerelle.JeuJava;
import passerelle.Journal;
import passerelle.Touches;
import passerelle.bedrock.Curseur;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Un telephone, une tablette, une Xbox ou un autre PC, par son navigateur. */
final class Navigateur extends SimpleChannelInboundHandler<WebSocketFrame> {
    private static final int LARGEUR = 1280, HAUTEUR = 720, COLONNES = 4, RANGEES = 6, EN_VOL_MAX = 3;
    private static final long REPOS = 250_000_000L;
    /** Trois coeurs au plus : le jeu Java a besoin des autres. */
    private static final ExecutorService DESSIN = Executors.newFixedThreadPool(Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() / 3)),
        Thread.ofPlatform().daemon().priority(Thread.NORM_PRIORITY + 1).name("jpeg-", 0).factory());

    private static final ExecutorService LECTURE = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("touches").factory());

    private final JeuJava jeu;
    private final Acces acces;
    private final Touches touches;
    private Channel canal;
    private String ip = "?";
    private volatile boolean admis;
    private volatile int recu, envoye;
    private Consumer<byte[]> son;

    Navigateur(JeuJava j, Acces a) { jeu = j; acces = a; touches = new Touches(j); }

    @Override public void userEventTriggered(ChannelHandlerContext c, Object e) throws Exception {
        if (e instanceof WebSocketServerProtocolHandler.HandshakeComplete) {
            canal = c.channel();
            ip = ((InetSocketAddress) canal.remoteAddress()).getAddress().getHostAddress();
        }
        super.userEventTriggered(c, e);
    }

    @Override protected void channelRead0(ChannelHandlerContext c, WebSocketFrame f) {
        if (!(f instanceof TextWebSocketFrame t)) return;
        try {
            JsonElement e = JsonParser.parseString(t.text());
            if (e.isJsonObject()) demande(e.getAsJsonObject());
            else if (admis) commande(e.getAsJsonArray());
        } catch (RuntimeException x) { c.close(); }
    }

    private void demande(JsonObject o) {
        switch (o.get("t").getAsString()) {
            case "entrer" -> {
                if (admis) return;
                String j = o.has("jeton") && !o.get("jeton").isJsonNull() ? o.get("jeton").getAsString() : null;
                boolean connu = acces.navigateurConnu(j);
                if (!connu && o.has("code") && acces.essayer(ip, o.get("code").getAsString())) { j = acces.retenirNavigateur(); connu = true; }
                if (!connu) { dire(Map.of("t", "code", "rate", o.has("code"))); return; }
                admis = true;
                Journal.info("navigateur connecte : " + ip);
                dire(j == null ? Map.of("t", "ok") : Map.of("t", "ok", "jeton", j));
                jeu.arrive();
                jeu.format(LARGEUR, HAUTEUR, 60);
                Thread.ofPlatform().daemon().name("navigateur-" + ip).start(this::peindre);
            }
            // Lire les noms dans les mods peut prendre des secondes : jamais dans le fil qui recoit les commandes
            case "touches" -> { if (admis) LECTURE.execute(() -> dire(Map.of("t", "touches", "base", touches.base(), "gain", touches.gainSouris(), "liste", touches.toutes()))); }
            case "touche" -> { if (admis) LECTURE.execute(() -> touches.toutes().stream().filter(k -> k.id().equals(o.get("id").getAsString())).findFirst().ifPresent(touches::taper)); }
            case "format" -> {
                if (!admis) return;
                double r = o.get("ratio").getAsDouble();
                // Telephone tenu debout : une image toute en hauteur serait injouable, on reste en 16/9
                int l = r < 1.2 ? LARGEUR : (int) Math.round(HAUTEUR * Math.min(r, 2.2)) & ~15;
                if (l != jeu.largeur() || HAUTEUR != jeu.hauteur()) jeu.format(l, HAUTEUR, 60);
            }
            case "texte" -> { if (admis) jeu.ecrire(o.get("texte").getAsString()); }
            case "son" -> { if (admis) ecouter(o.get("oui").getAsBoolean()); }
            default -> { }
        }
    }

    /** Commandes frequentes en tableau court : ["k", code, 1]. */
    private void commande(JsonArray a) {
        switch (a.get(0).getAsString()) {
            case "a" -> { synchronized (this) { recu = a.get(1).getAsInt(); notifyAll(); } }
            case "k" -> touches.agir(a.get(1).getAsInt(), a.get(2).getAsInt() != 0, a.size() > 3 ? a.get(3).getAsInt() : 0);
            case "c" -> jeu.caractere(a.get(1).getAsInt());
            case "m" -> jeu.regarder(a.get(1).getAsDouble(), a.get(2).getAsDouble());
            case "p" -> jeu.curseur(a.get(1).getAsDouble() * jeu.largeur(), a.get(2).getAsDouble() * jeu.hauteur());
            case "s" -> jeu.molette(a.get(1).getAsDouble());
            case "r" -> jeu.toutRelacher();
            default -> { }
        }
    }

    private synchronized void ecouter(boolean oui) {
        if (oui == (son != null)) return;
        if (oui) {
            son = b -> {
                if (!canal.isWritable()) return;
                ByteBuf p = Unpooled.buffer(b.length + 1);
                p.writeByte(2).writeBytes(b);
                canal.writeAndFlush(new BinaryWebSocketFrame(p));
            };
            jeu.auditeurs.add(son);
        } else { jeu.auditeurs.remove(son); son = null; }
        jeu.ecouter();
    }

    private void dire(Object o) { canal.writeAndFlush(new TextWebSocketFrame(new Gson().toJson(o))); }

    @Override public void channelInactive(ChannelHandlerContext c) throws Exception {
        if (admis) {
            admis = false;
            ecouter(false);
            jeu.toutRelacher();
            jeu.part();
            Journal.info("navigateur parti : " + ip);
        }
        super.channelInactive(c);
    }

    @Override public void exceptionCaught(ChannelHandlerContext c, Throwable t) { c.close(); }

    private record Carreau(int x, int y, int l, int h, byte[] jpeg) {}

    private void peindre() {
        BufferedImage im = null;
        int[] px = null, avant = null;
        boolean[] flou = new boolean[COLONNES * RANGEES];
        long[] change = new long[flou.length];
        long vu = -1, bilan = System.nanoTime(), octets = 0;
        int images = 0;
        String etat = "";
        try {
            while (admis) {
                synchronized (this) { if (envoye - recu >= EN_VOL_MAX) { wait(300); continue; } }
                var i = jeu.attendre(vu, 100);
                String e = !jeu.connecte() ? "attente" : i != null || vu >= 0 ? jeu.image() != null && jeu.image().curseurPris() ? "jeu" : "menu" : "charge";
                if (!e.equals(etat)) { etat = e; dire(Map.of("t", "etat", "etat", e)); }
                if (!jeu.connecte()) { vu = -1; Thread.sleep(200); continue; }
                boolean tout = false;
                if (i != null) {
                    if (im == null || im.getWidth() != i.largeur() || im.getHeight() != i.hauteur()) {
                        im = new BufferedImage(i.largeur(), i.hauteur(), BufferedImage.TYPE_INT_RGB);
                        px = ((DataBufferInt) im.getRaster().getDataBuffer()).getData();
                        avant = new int[px.length];
                        tout = true;
                    }
                    vu = i.numero();
                    jeu.copier(i, px);
                    if (!i.curseurPris()) Curseur.dessiner(px, i.largeur(), i.hauteur(), i.cx(), i.cy());
                } else if (im == null) continue;

                long ici = System.nanoTime();
                int l = im.getWidth(), h = im.getHeight();
                List<Future<Carreau>> f = new ArrayList<>();
                for (int k = 0; k < flou.length; k++) {
                    int x = k % COLONNES * l / COLONNES & ~15, y = k / COLONNES * h / RANGEES & ~15;
                    int x2 = k % COLONNES == COLONNES - 1 ? l : (k % COLONNES + 1) * l / COLONNES & ~15, y2 = k / COLONNES == RANGEES - 1 ? h : (k / COLONNES + 1) * h / RANGEES & ~15;
                    boolean bouge = tout;
                    for (int r = y; r < y2 && !bouge; r++) bouge = Arrays.mismatch(px, r * l + x, r * l + x2, avant, r * l + x, r * l + x2) >= 0;
                    if (bouge) for (int r = y; r < y2; r++) System.arraycopy(px, r * l + x, avant, r * l + x, x2 - x);
                    // En mouvement : leger. Des que ca s'arrete : la meme image en qualite maximale
                    boolean net = !bouge && flou[k] && ici - change[k] > REPOS;
                    if (!bouge && !net) continue;
                    if (bouge) change[k] = ici;
                    flou[k] = bouge;
                    BufferedImage source = im;
                    f.add(DESSIN.submit(() -> new Carreau(x, y, x2 - x, y2 - y, jpeg(source.getSubimage(x, y, x2 - x, y2 - y), net ? 0.95f : 0.75f))));
                }
                if (f.isEmpty()) continue;
                ByteBuf b = Unpooled.buffer(1 << 17);
                b.writeByte(1).writeInt(++envoye).writeShort(l).writeShort(h).writeByte(f.size());
                for (var t : f) { Carreau c = t.get(); b.writeShort(c.x).writeShort(c.y).writeInt(c.jpeg.length).writeBytes(c.jpeg); }
                octets += b.readableBytes();
                images++;
                canal.writeAndFlush(new BinaryWebSocketFrame(b));
                if (ici - bilan > 5_000_000_000L) {
                    double s = (ici - bilan) / 1e9;
                    Journal.info(String.format("navigateur %s : %.1f images/s, %.1f Mbit/s", ip, images / s, octets * 8 / s / 1e6));
                    images = 0; octets = 0; bilan = ici;
                }
            }
        } catch (InterruptedException ignore) {
        } catch (Throwable t) { Journal.erreur("navigateur", t); canal.close(); }
    }

    private static final ThreadLocal<ImageWriter> GRAVEUR = ThreadLocal.withInitial(() -> ImageIO.getImageWritersByFormatName("jpeg").next());

    private static byte[] jpeg(BufferedImage i, float q) throws java.io.IOException {
        ImageWriter w = GRAVEUR.get();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(q);
        var o = new ByteArrayOutputStream(1 << 15);
        try (var s = new MemoryCacheImageOutputStream(o)) { w.setOutput(s); w.write(null, new IIOImage(i, null, null), p); }
        return o.toByteArray();
    }
}
