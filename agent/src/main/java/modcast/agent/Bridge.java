package modcast.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/** What every generation of Minecraft has in common: a window, an image, a keyboard and a mouse. */
abstract class Bridge {
    static final boolean[] keys = new boolean[400], buttons = new boolean[16];
    /** grabbed = the game holds the mouse (playing); remote = someone is controlling it from another device. */
    static volatile boolean grabbed, remote;
    static double cx, cy;

    private int width, height;
    private boolean checkSize = true;
    private Capture capture;
    private long next, previousEnd = System.nanoTime(), reportedAt, work;
    private int counted;

    abstract ClassLoader loader();
    abstract void key(int t, int action, int mods) throws Throwable;
    abstract void character(int c) throws Throwable;
    abstract void button(int b, int action, int mods) throws Throwable;
    /** cx and cy are already up to date. */
    abstract void mouse(double dx, double dy) throws Throwable;
    abstract void wheel(double x, double y) throws Throwable;
    /** The window is in the background: without this the game would pause itself. */
    abstract void keepActive() throws Throwable;
    abstract void size(int[] lh) throws Throwable;
    abstract void resize(int l, int h) throws Throwable;
    void moveOffScreen() throws Throwable { }

    /** On the game thread, right when it is polling its own events. */
    final void events() {
        if (!Link.connected && !remote) return;
        try {
            int[] c;
            while ((c = Link.controls.poll()) != null) handle(c);
        } catch (Throwable t) { Link.log("command rejected: " + t); }
    }

    private void handle(int[] c) throws Throwable {
        switch (c[0]) {
            case 1: press(c[1], c[2], c[3]); break;
            case 2: character(c[1]); break;
            case 3:
                if (c[1] < 0 || c[1] >= buttons.length) break;
                buttons[c[1]] = c[2] != 0;
                button(c[1], c[2], c[3]);
                break;
            case 4: move(cx + c[1] / 100.0, cy + c[2] / 100.0); break;
            case 5: move(c[1] / 100.0, c[2] / 100.0); break;
            case 6: wheel(c[1] / 100.0, c[2] / 100.0); break;
            case 7:
                Settings.width = c[1]; Settings.height = c[2]; Settings.fps = c[3];
                remote = true;
                checkSize = true;
                break;
            case 8: releaseAll(); remote = false; break;
            case 9: releaseAll(); break;
            case 10: AudioBridge.listening = c[1] != 0; AudioBridge.stream = (c[1] & 1) != 0; SoundEvents.wanted = (c[1] & 2) != 0; break;
            default: break;
        }
    }

    private void move(double x, double y) throws Throwable {
        double ax = cx, ay = cy;
        cx = x; cy = y;
        if (!grabbed) {
            cx = Math.max(0, Math.min(cx, Math.max(1, width) - 1));
            cy = Math.max(0, Math.min(cy, Math.max(1, height) - 1));
        }
        mouse(cx - ax, cy - ay);
    }

    private void press(int t, int action, int mods) throws Throwable {
        if (t < 0 || t >= keys.length) return;
        keys[t] = action != 0;
        key(t, action, mods);
    }

    private void releaseAll() throws Throwable {
        for (int i = 0; i < keys.length; i++) if (keys[i]) press(i, 0, 0);
        for (int i = 0; i < buttons.length; i++) if (buttons[i]) { buttons[i] = false; button(i, 0, 0); }
    }

    /** Just before the game shows its image: it is complete, menus and mods included. */
    final void image() {
        if (!Link.connected || !remote) return;
        try {
            keepActive();
            int[] t = new int[2];
            size(t);
            if (capture == null) {
                capture = new Capture(loader());
                if (Settings.hidden) moveOffScreen();
            }
            if (checkSize && Settings.width > 0 && (t[0] != Settings.width || t[1] != Settings.height)) resize(Settings.width, Settings.height);
            checkSize = false;
            width = t[0]; height = t[1];
            if (t[0] > 0 && t[1] > 0) capture.read(t[0], t[1], grabbed, cx, cy);
            pace();
        } catch (Throwable x) { Link.log("image not captured: " + x); remote = false; }
    }

    private void pace() throws InterruptedException {
        work += System.nanoTime() - previousEnd;
        if (++counted == 600) {
            if (reportedAt != 0) Link.log(String.format(java.util.Locale.ROOT, "game: %.0f images/s, %.1f ms of work per image", 600e9 / (System.nanoTime() - reportedAt), work / 600e6));
            counted = 0; work = 0; reportedAt = System.nanoTime();
        }
        long step = 1000000000L / Math.max(1, Settings.fps), now = System.nanoTime();
        if (next < now - step) next = now;
        long d = next - now;
        if (d > 0) Thread.sleep(d / 1000000, (int) (d % 1000000));
        next += step;
        previousEnd = System.nanoTime();
    }

    final MethodHandle call(String owner, String name, Class<?>... p) throws Exception {
        return MethodHandles.publicLookup().unreflect(Class.forName(owner, true, loader()).getMethod(name, p));
    }
}
