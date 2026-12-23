package modcast.agent;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayDeque;

/** Minecraft 1.12 and earlier (LWJGL 2): the game fetches its events one by one, so we mix ours in. */
public final class LegacyBridge extends Bridge {
    private static final LegacyBridge SELF = new LegacyBridge();
    static volatile ClassLoader loader;
    private static final String L = "org.lwjgl.";

    private static final class KeyEvent { int code; char letter; boolean down, repeated; }
    private static final class MouseEvent { int button = -1, x, y, dx, dy, wheel; boolean down; }
    private static final ArrayDeque<KeyEvent> keyEvents = new ArrayDeque<KeyEvent>();
    private static final ArrayDeque<MouseEvent> mouseEvents = new ArrayDeque<MouseEvent>();
    private static final boolean[] codes = new boolean[256];
    /** The state as the game knows it from the events it has already read: a very short click must not be missed. */
    private static final boolean[] readCodes = new boolean[256], readButtons = new boolean[16];
    /** The current event, or null when it is a real event from this PC. */
    private static KeyEvent keyEvent;
    private static MouseEvent mouseEvent;
    private static double pendingX, pendingY;
    private static int pendingWheel, windowHeight = 1, wantedWidth, wantedHeight, attempts;
    private static MethodHandle width, height;

    public static void beforeSwap() { SELF.image(); }

    // ---- keyboard
    public static boolean nextKeyboard(boolean real) {
        SELF.events();
        keyEvent = null;
        if (real) return true;
        keyEvent = keyEvents.poll();
        if (keyEvent != null) readCodes[keyEvent.code] = keyEvent.down;
        return keyEvent != null;
    }
    public static int eventKey(int real) { return keyEvent == null ? real : keyEvent.code; }
    public static char eventCharacter(char real) { return keyEvent == null ? real : keyEvent.letter; }
    public static boolean eventKeyState(boolean real) { return keyEvent == null ? real : keyEvent.down; }
    public static boolean eventRepeat(boolean real) { return keyEvent == null ? real : keyEvent.repeated; }
    public static boolean keyDown(boolean real, int c) { return real || c >= 0 && c < 256 && (behind(keyEvent != null, keyEvents.size()) ? readCodes : codes)[c]; }
    private static boolean behind(boolean current, int waiting) { return (current || waiting > 0) && waiting < 100; }

    // ---- mouse
    public static boolean nextMouse(boolean real) {
        SELF.events();
        mouseEvent = null;
        if (real) return true;
        mouseEvent = mouseEvents.poll();
        if (mouseEvent != null && mouseEvent.button >= 0) readButtons[mouseEvent.button] = mouseEvent.down;
        return mouseEvent != null;
    }
    public static int eventButton(int real) { return mouseEvent == null ? real : mouseEvent.button; }
    public static boolean eventButtonState(boolean real) { return mouseEvent == null ? real : mouseEvent.down; }
    public static int eventX(int real) { return mouseEvent == null ? real : mouseEvent.x; }
    public static int eventY(int real) { return mouseEvent == null ? real : mouseEvent.y; }
    public static int eventDX(int real) { return mouseEvent == null ? real : mouseEvent.dx; }
    public static int eventDY(int real) { return mouseEvent == null ? real : mouseEvent.dy; }
    public static int eventWheel(int real) { return mouseEvent == null ? real : mouseEvent.wheel; }
    public static int x(int real) { return remote ? (int) cx : real; }
    public static int y(int real) { return remote ? windowHeight - 1 - (int) cy : real; }
    /** The game reads "how far the mouse moved since last time": we hand over our share, only once. */
    public static int dx(int real) { SELF.events(); int n = (int) pendingX; pendingX -= n; return real + n; }
    public static int dy(int real) { int n = (int) pendingY; pendingY -= n; return real - n; }
    public static int dWheel(int real) { int n = pendingWheel; pendingWheel = 0; return real + n; }
    public static boolean buttonDown(boolean real, int b) { return real || b >= 0 && b < buttons.length && (behind(mouseEvent != null, mouseEvents.size()) ? readButtons : buttons)[b]; }
    public static void mouseGrabbed(boolean on) {
        if (on != grabbed) { pendingX = 0; pendingY = 0; pendingWheel = 0; }
        grabbed = on;
    }
    public static void cursorSet(int x, int y) { cx = x; cy = windowHeight - 1 - y; }
    public static boolean active(boolean real) { return real || remote; }

    @Override ClassLoader loader() { return loader; }
    @Override void key(int t, int action, int mods) {
        int c = Codes.LEGACY[t];
        if (c == 0) return;
        codes[c] = action != 0;
        KeyEvent f = new KeyEvent();
        f.code = c; f.down = action != 0; f.repeated = action == 2;
        enqueue(keyEvents, f);
    }
    /** If nobody reads them (frozen game, unusual mod), they must not pile up forever. */
    private static <T> void enqueue(ArrayDeque<T> queue, T e) { if (queue.size() > 500) queue.poll(); queue.add(e); }
    @Override void character(int c) {
        for (char x : Character.toChars(c)) {
            KeyEvent f = new KeyEvent();
            f.letter = x; f.down = true;
            enqueue(keyEvents, f);
        }
    }
    private static MouseEvent newEvent() { MouseEvent g = new MouseEvent(); g.x = (int) cx; g.y = windowHeight - 1 - (int) cy; return g; }
    @Override void button(int b, int action, int mods) { MouseEvent g = newEvent(); g.button = b; g.down = action != 0; enqueue(mouseEvents, g); }
    @Override void mouse(double dx, double dy) {
        if (grabbed) { pendingX += dx; pendingY += dy; return; }
        MouseEvent g = newEvent();
        g.dx = (int) dx; g.dy = (int) -dy;
        enqueue(mouseEvents, g);
    }
    @Override void wheel(double x, double y) {
        MouseEvent g = newEvent();
        g.wheel = (int) Math.round(y * 120);
        pendingWheel += g.wheel;
        enqueue(mouseEvents, g);
    }
    @Override void keepActive() throws Throwable { if (attempts > 0) adjust(); }
    @Override void size(int[] t) throws Throwable {
        if (width == null) {
            width = call(L + "opengl.Display", "getWidth");
            height = call(L + "opengl.Display", "getHeight");
            try { grabbed = (Boolean) call(L + "input.Mouse", "isGrabbed").invoke(); } catch (Throwable ignore) { }
        }
        t[0] = (Integer) width.invoke(); t[1] = (Integer) height.invoke();
        windowHeight = Math.max(1, t[1]);
    }
    @Override void resize(int l, int h) { wantedWidth = l; wantedHeight = h; attempts = 5; }

    /** LWJGL 2 cannot resize its window: we go through Windows, correcting for the borders we end up with. */
    private static void adjust() throws Throwable {
        attempts--;
        int[] t = new int[2];
        SELF.size(t);
        if (t[0] == wantedWidth && t[1] == wantedHeight) { attempts = 0; return; }
        Class<?> display = Class.forName(L + "opengl.Display", true, loader);
        if ((Boolean) display.getMethod("isFullscreen").invoke(null)) { attempts = 0; return; }
        Field impl = display.getDeclaredField("display_impl");
        impl.setAccessible(true);
        Object w = impl.get(null);
        if (!w.getClass().getSimpleName().equals("WindowsDisplay")) { attempts = 0; return; }
        Field handle = w.getClass().getDeclaredField("hwnd");
        handle.setAccessible(true);
        long hwnd = handle.getLong(w);
        IntBuffer r = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asIntBuffer();
        Method getRect = w.getClass().getDeclaredMethod("getWindowRect", long.class, IntBuffer.class);
        getRect.setAccessible(true);
        getRect.invoke(w, hwnd, r);
        Method setPos = w.getClass().getDeclaredMethod("setWindowPos", long.class, long.class, int.class, int.class, int.class, int.class, long.class);
        setPos.setAccessible(true);
        // Without changing the position, the window order or the focus
        setPos.invoke(null, hwnd, 0L, 0, 0, r.get(2) - r.get(0) + wantedWidth - t[0], r.get(3) - r.get(1) + wantedHeight - t[1], (long) (0x2 | 0x4 | 0x10));
    }
}
