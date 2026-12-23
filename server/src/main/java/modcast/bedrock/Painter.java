package modcast.bedrock;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.camera.CameraEase;
import org.cloudburstmc.protocol.bedrock.data.camera.CameraFovInstruction;
import org.cloudburstmc.protocol.bedrock.data.camera.CameraSetInstruction;
import org.cloudburstmc.protocol.bedrock.packet.CameraInstructionPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import modcast.JavaGame;
import modcast.Log;
import modcast.Options;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Sends the image of the Java game to the Bedrock player. Two screens side by side: a sharp one, and one at half
 * resolution for when the whole image moves. The camera jumps between them depending on what the device can keep up
 * with.
 */
final class Painter {
    private static final float FOV = 60;
    private static final int MAX_IN_FLIGHT = 2;
    /** After this long we assume the reply was lost: better to go on than to stay frozen. */
    private static final long PATIENCE = 2_000_000_000L, CALM = 250_000_000L;

    private record Sent(long sentAt, int pixels, Screen show) {}

    private final Player player;
    private final JavaGame game;
    private final Options options;
    private final Screen sharp, smooth;
    private final ArrayDeque<Sent> inFlight = new ArrayDeque<>();
    private Screen shown;
    /** Pixels per second the player's device can take in, measured continuously. */
    private double throughput = 4e6;
    private float margin = 1;
    private volatile boolean open = true;

    Painter(Player j, JavaGame game, Options o) {
        player = j; this.game = game; options = o;
        sharp = new Screen(0, o.columns() * Screen.MAP, o.rows() * Screen.MAP);
        smooth = new Screen(1, sharp.width / 2, sharp.height / 2);
        shown = sharp;
    }

    void setUp() {
        for (Screen e : new Screen[]{sharp, smooth}) {
            for (int x = -4; x < e.columns + 4; x++) for (int z = -3; z < e.rows + 3; z++) player.block(Vector3i.from(e.x0 + x, Screen.Y - 1, z), Registries.BACKGROUND);
            for (int i = 0; i < e.mapCount(); i++) { player.block(e.frame(i), Registries.FRAME); player.send(e.content(i)); }
        }
        var c = new CameraInstructionPacket();
        c.setFovInstruction(new CameraFovInstruction(FOV, 0, CameraEase.LINEAR, false));
        player.send(c);
        film(sharp);
        game.format(sharp.width, sharp.height, options.bedrockFps());
        Thread.ofPlatform().daemon().name("screen").start(this::loop);
    }

    void close() { open = false; }

    /** Nearly square tablet screen: the camera moves back so the edges are not cut off. */
    void margin(float m) { margin = Math.max(1, Math.min(2, m)); film(shown); }

    private void film(Screen e) {
        var c = new CameraInstructionPacket();
        var s = new CameraSetInstruction();
        s.setPreset(Player.CAMERAS.get(1));
        s.setPos(e.camera(FOV, margin));
        s.setRot(Screen.look());
        c.setSetInstruction(s);
        player.send(c);
        shown = e;
    }

    void resend(long mapId) { synchronized (inFlight) { if (sharp.owns(mapId)) sharp.all = true; else if (smooth.owns(mapId)) smooth.all = true; } }

    /** The player confirms having received an update. */
    void received() {
        synchronized (inFlight) {
            Sent e = inFlight.poll();
            if (e == null) return;
            if (e.pixels > 50_000) throughput = throughput * 0.8 + 0.2 * Math.min(60e6, e.pixels * 1e9 / Math.max(1, System.nanoTime() - e.sentAt));
            if (e.show != null) film(e.show);
            inFlight.notifyAll();
        }
    }

    private void loop() {
        int[] image = new int[sharp.width * sharp.height], previous = new int[image.length], small = new int[smooth.width * smooth.height];
        long seen = -1, lastBusy = 0, reportedAt = System.nanoTime(), pixels = 0;
        int images = 0, smoothImages = 0;
        Screen target = sharp;
        try {
            while (open) {
                synchronized (inFlight) {
                    if (inFlight.size() >= MAX_IN_FLIGHT) {
                        inFlight.wait(200);
                        if (inFlight.size() >= MAX_IN_FLIGHT && System.nanoTime() - inFlight.peek().sentAt > PATIENCE) inFlight.clear();
                        continue;
                    }
                }
                var i = game.awaitImage(seen, 200);
                long now = System.nanoTime();
                if (i != null) {
                    seen = i.number();
                    if (i.width() != sharp.width || i.height() != sharp.height) continue;
                    game.copy(i, image);
                    if (!i.mouseGrabbed()) Cursor.draw(image, i.width(), i.height(), i.cx(), i.cy());
                    boolean busy = changedPixels(image, previous) > throughput / options.minFps();
                    if (busy) lastBusy = now;
                    System.arraycopy(image, 0, previous, 0, image.length);
                    if (busy) target = smooth;
                } else if (seen < 0) continue;
                if (target == smooth && now - lastBusy > CALM) target = sharp;
                if (i == null && target == shown) continue;

                int[] source = target == sharp ? image : shrink(image, small);
                int n = 0, p = 0;
                synchronized (inFlight) {
                    for (int k = 0; k < target.mapCount(); k++) {
                        var m = target.difference(k, source);
                        if (m != null) { player.send(m); n++; p += m.getColors().length; }
                    }
                    target.all = false;
                    if (n > 0 || target != shown) {
                        inFlight.add(new Sent(System.nanoTime(), p, target != shown ? target : null));
                        var l = new NetworkStackLatencyPacket();
                        l.setTimestamp(seen); l.setFromServer(true);
                        player.send(l);
                        images++; pixels += p;
                        if (target == smooth) smoothImages++;
                    }
                }
                if (now - reportedAt > 5_000_000_000L) {
                    double s = (now - reportedAt) / 1e9;
                    if (images > 0) Log.info(String.format(java.util.Locale.ROOT, "Bedrock screen: %.1f images/s including %.1f smooth, %.1f Mpixels/s, estimated throughput %.1f", images / s, smoothImages / s, pixels / s / 1e6, throughput / 1e6));
                    images = smoothImages = 0; pixels = 0; reportedAt = now;
                }
            }
        } catch (InterruptedException ignore) {
        } catch (Throwable t) { Log.error("screen", t); }
    }

    /** Number of pixels to send to go from b to a, counted per map just like the real update. */
    private int changedPixels(int[] a, int[] b) {
        int l = sharp.width, sum = 0;
        for (int ty = 0; ty < sharp.rows; ty++) for (int tx = 0; tx < sharp.columns; tx++) {
            int hy = -1, by = 0;
            for (int y = 0; y < Screen.MAP; y++) {
                int o = (ty * Screen.MAP + y) * l + tx * Screen.MAP;
                if (Arrays.mismatch(a, o, o + Screen.MAP, b, o, o + Screen.MAP) >= 0) { if (hy < 0) hy = y; by = y; }
            }
            if (hy >= 0) sum += (by - hy + 1) * Screen.MAP;
        }
        return sum;
    }

    /** Average of 2 x 2 pixels, at 6 bits per colour: invisible in motion, and almost half the size. */
    private int[] shrink(int[] a, int[] v) {
        int l = sharp.width;
        for (int y = 0; y < smooth.height; y++) for (int x = 0, o = y * 2 * l, d = y * smooth.width; x < smooth.width; x++, o += 2) {
            int m1 = (a[o] >> 1 & 0x7F7F7F) + (a[o + 1] >> 1 & 0x7F7F7F), m2 = (a[o + l] >> 1 & 0x7F7F7F) + (a[o + l + 1] >> 1 & 0x7F7F7F);
            int m = (m1 >> 1 & 0x7F7F7F) + (m2 >> 1 & 0x7F7F7F) & 0xFCFCFC;
            v[d + x] = 0xFF000000 | m | m >> 6 & 0x030303;
        }
        return v;
    }
}
