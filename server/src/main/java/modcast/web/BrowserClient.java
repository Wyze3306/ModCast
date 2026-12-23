package modcast.web;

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
import modcast.Access;
import modcast.JavaGame;
import modcast.Log;
import modcast.Keys;
import modcast.bedrock.Cursor;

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

/** A phone, a tablet, an Xbox or another PC, through its browser. */
final class BrowserClient extends SimpleChannelInboundHandler<WebSocketFrame> {
    private static final int WIDTH = 1280, HEIGHT = 720, COLUMNS = 4, ROWS = 6, MAX_IN_FLIGHT = 3;
    private static final long SETTLE = 250_000_000L;
    /** Three cores at most: the Java game needs the others. */
    private static final ExecutorService DRAWING = Executors.newFixedThreadPool(Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() / 3)),
        Thread.ofPlatform().daemon().priority(Thread.NORM_PRIORITY + 1).name("jpeg-", 0).factory());

    private static final ExecutorService READING = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("keys").factory());

    private final JavaGame game;
    private final Access access;
    private final Keys keys;
    private Channel channel;
    private String ip = "?";
    private volatile boolean admitted;
    private volatile int received, sent;
    private Consumer<byte[]> sound;

    BrowserClient(JavaGame j, Access a) { game = j; access = a; keys = new Keys(j); }

    @Override public void userEventTriggered(ChannelHandlerContext c, Object e) throws Exception {
        if (e instanceof WebSocketServerProtocolHandler.HandshakeComplete) {
            channel = c.channel();
            ip = ((InetSocketAddress) channel.remoteAddress()).getAddress().getHostAddress();
        }
        super.userEventTriggered(c, e);
    }

    @Override protected void channelRead0(ChannelHandlerContext c, WebSocketFrame f) {
        if (!(f instanceof TextWebSocketFrame t)) return;
        try {
            JsonElement e = JsonParser.parseString(t.text());
            if (e.isJsonObject()) request(e.getAsJsonObject());
            else if (admitted) command(e.getAsJsonArray());
        } catch (RuntimeException x) { c.close(); }
    }

    private void request(JsonObject o) {
        switch (o.get("t").getAsString()) {
            case "enter" -> {
                if (admitted) return;
                String j = o.has("token") && !o.get("token").isJsonNull() ? o.get("token").getAsString() : null;
                boolean known = access.browserKnown(j);
                if (!known && o.has("code") && access.attempt(ip, o.get("code").getAsString())) { j = access.rememberBrowser(); known = true; }
                if (!known) { say(Map.of("t", "code", "failed", o.has("code"))); return; }
                admitted = true;
                Log.info("browser connected: " + ip);
                say(j == null ? Map.of("t", "ok") : Map.of("t", "ok", "token", j));
                game.enter();
                game.format(WIDTH, HEIGHT, 60);
                Thread.ofPlatform().daemon().name("browser-" + ip).start(this::paint);
            }
            // Reading names from the mods can take seconds: never on the thread that receives commands
            case "keys" -> { if (admitted) READING.execute(() -> say(Map.of("t", "keys", "base", keys.base(), "gain", keys.mouseGain(), "list", keys.all()))); }
            case "key" -> { if (admitted) READING.execute(() -> keys.all().stream().filter(k -> k.id().equals(o.get("id").getAsString())).findFirst().ifPresent(keys::tap)); }
            case "format" -> {
                if (!admitted) return;
                double r = o.get("ratio").getAsDouble();
                // Phone held upright: a tall image would be unplayable, so we stay at 16:9
                int l = r < 1.2 ? WIDTH : (int) Math.round(HEIGHT * Math.min(r, 2.2)) & ~15;
                if (l != game.width() || HEIGHT != game.height()) game.format(l, HEIGHT, 60);
            }
            case "text" -> { if (admitted) game.type(o.get("text").getAsString()); }
            case "sound" -> { if (admitted) listen(o.get("on").getAsBoolean()); }
            default -> { }
        }
    }

    /** Frequent commands as a short array: ["k", code, 1]. */
    private void command(JsonArray a) {
        switch (a.get(0).getAsString()) {
            case "a" -> { synchronized (this) { received = a.get(1).getAsInt(); notifyAll(); } }
            case "k" -> keys.press(a.get(1).getAsInt(), a.get(2).getAsInt() != 0, a.size() > 3 ? a.get(3).getAsInt() : 0);
            case "c" -> game.character(a.get(1).getAsInt());
            case "m" -> game.look(a.get(1).getAsDouble(), a.get(2).getAsDouble());
            case "p" -> game.cursor(a.get(1).getAsDouble() * game.width(), a.get(2).getAsDouble() * game.height());
            case "s" -> game.wheel(a.get(1).getAsDouble());
            case "r" -> game.releaseAll();
            default -> { }
        }
    }

    private synchronized void listen(boolean on) {
        if (on == (sound != null)) return;
        if (on) {
            sound = b -> {
                if (!channel.isWritable()) return;
                ByteBuf p = Unpooled.buffer(b.length + 1);
                p.writeByte(2).writeBytes(b);
                channel.writeAndFlush(new BinaryWebSocketFrame(p));
            };
            game.listeners.add(sound);
        } else { game.listeners.remove(sound); sound = null; }
        game.listen();
    }

    private void say(Object o) { channel.writeAndFlush(new TextWebSocketFrame(new Gson().toJson(o))); }

    @Override public void channelInactive(ChannelHandlerContext c) throws Exception {
        if (admitted) {
            admitted = false;
            listen(false);
            game.releaseAll();
            game.leave();
            Log.info("browser left: " + ip);
        }
        super.channelInactive(c);
    }

    @Override public void exceptionCaught(ChannelHandlerContext c, Throwable t) { c.close(); }

    private record Tile(int x, int y, int l, int h, byte[] jpeg) {}

    private void paint() {
        BufferedImage im = null;
        int[] px = null, previous = null;
        boolean[] blurry = new boolean[COLUMNS * ROWS];
        long[] changed = new long[blurry.length];
        long seen = -1, reportedAt = System.nanoTime(), bytes = 0;
        int images = 0;
        String state = "";
        try {
            while (admitted) {
                synchronized (this) { if (sent - received >= MAX_IN_FLIGHT) { wait(300); continue; } }
                var i = game.awaitImage(seen, 100);
                String e = !game.connected() ? "waiting" : i != null || seen >= 0 ? game.image() != null && game.image().mouseGrabbed() ? "game" : "menu" : "loading";
                if (!e.equals(state)) { state = e; say(Map.of("t", "state", "state", e)); }
                if (!game.connected()) { seen = -1; Thread.sleep(200); continue; }
                boolean all = false;
                if (i != null) {
                    if (im == null || im.getWidth() != i.width() || im.getHeight() != i.height()) {
                        im = new BufferedImage(i.width(), i.height(), BufferedImage.TYPE_INT_RGB);
                        px = ((DataBufferInt) im.getRaster().getDataBuffer()).getData();
                        previous = new int[px.length];
                        all = true;
                    }
                    seen = i.number();
                    game.copy(i, px);
                    if (!i.mouseGrabbed()) Cursor.draw(px, i.width(), i.height(), i.cx(), i.cy());
                } else if (im == null) continue;

                long now = System.nanoTime();
                int l = im.getWidth(), h = im.getHeight();
                List<Future<Tile>> f = new ArrayList<>();
                for (int k = 0; k < blurry.length; k++) {
                    int x = k % COLUMNS * l / COLUMNS & ~15, y = k / COLUMNS * h / ROWS & ~15;
                    int x2 = k % COLUMNS == COLUMNS - 1 ? l : (k % COLUMNS + 1) * l / COLUMNS & ~15, y2 = k / COLUMNS == ROWS - 1 ? h : (k / COLUMNS + 1) * h / ROWS & ~15;
                    boolean moved = all;
                    for (int r = y; r < y2 && !moved; r++) moved = Arrays.mismatch(px, r * l + x, r * l + x2, previous, r * l + x, r * l + x2) >= 0;
                    if (moved) for (int r = y; r < y2; r++) System.arraycopy(px, r * l + x, previous, r * l + x, x2 - x);
                    // In motion: light. As soon as it stops: the same image at top quality
                    boolean sharp = !moved && blurry[k] && now - changed[k] > SETTLE;
                    if (!moved && !sharp) continue;
                    if (moved) changed[k] = now;
                    blurry[k] = moved;
                    BufferedImage source = im;
                    f.add(DRAWING.submit(() -> new Tile(x, y, x2 - x, y2 - y, jpeg(source.getSubimage(x, y, x2 - x, y2 - y), sharp ? 0.95f : 0.75f))));
                }
                if (f.isEmpty()) continue;
                ByteBuf b = Unpooled.buffer(1 << 17);
                b.writeByte(1).writeInt(++sent).writeShort(l).writeShort(h).writeByte(f.size());
                for (var t : f) { Tile c = t.get(); b.writeShort(c.x).writeShort(c.y).writeInt(c.jpeg.length).writeBytes(c.jpeg); }
                bytes += b.readableBytes();
                images++;
                channel.writeAndFlush(new BinaryWebSocketFrame(b));
                if (now - reportedAt > 5_000_000_000L) {
                    double s = (now - reportedAt) / 1e9;
                    Log.info(String.format(java.util.Locale.ROOT, "browser %s: %.1f images/s, %.1f Mbit/s", ip, images / s, bytes * 8 / s / 1e6));
                    images = 0; bytes = 0; reportedAt = now;
                }
            }
        } catch (InterruptedException ignore) {
        } catch (Throwable t) { Log.error("browser", t); channel.close(); }
    }

    private static final ThreadLocal<ImageWriter> WRITER = ThreadLocal.withInitial(() -> ImageIO.getImageWritersByFormatName("jpeg").next());

    private static byte[] jpeg(BufferedImage i, float q) throws java.io.IOException {
        ImageWriter w = WRITER.get();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(q);
        var o = new ByteArrayOutputStream(1 << 15);
        try (var s = new MemoryCacheImageOutputStream(o)) { w.setOutput(s); w.write(null, new IIOImage(i, null, null), p); }
        return o.toByteArray();
    }
}
