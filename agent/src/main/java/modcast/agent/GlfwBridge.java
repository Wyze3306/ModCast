package modcast.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.nio.DoubleBuffer;
import java.util.concurrent.ConcurrentHashMap;

/** Minecraft 1.13 to 26.2 (GLFW). The public methods are called by the patched code. */
public final class GlfwBridge extends Bridge {
    private static final GlfwBridge SELF = new GlfwBridge();
    static volatile ClassLoader loader;
    /** Attached to a game that is already open: its window and callbacks have to be found again. */
    static volatile boolean late;
    private static final String GLFW = "org.lwjgl.glfw.GLFW";
    private static final int FOCUS = 0x20001, CURSOR_MODE = 0x33001, CURSOR_DISABLED = 0x34003;

    private static final ConcurrentHashMap<String, Object> callbacks = new ConcurrentHashMap<String, Object>();
    private static final ConcurrentHashMap<Class<?>, MethodHandle> calls = new ConcurrentHashMap<Class<?>, MethodHandle>();
    private static volatile long window;
    private static MethodHandle keyCode, framebufferSize, windowSize;

    public static void windowCreated(long f) { if (f != 0) window = f; }
    public static int vsync(int i) { return Settings.hidden ? 0 : i; }
    public static void callback(String type, long f, Object cb) {
        if (cb == null) { if (f == window) callbacks.remove(type); return; }
        window = f;
        callbacks.put(type, cb);
    }
    public static void inputMode(long f, int mode, int value) { if (mode == CURSOR_MODE) grabbed = value == CURSOR_DISABLED; }
    public static void cursorSet(double x, double y) { cx = x; cy = y; }
    public static int keyState(int real, int t) { return t >= 0 && t < keys.length && keys[t] ? 1 : real; }
    public static int buttonState(int real, int b) { return b >= 0 && b < buttons.length && buttons[b] ? 1 : real; }
    public static int attribute(int real, int a) { return a == FOCUS && remote ? 1 : real; }
    public static void cursorPosition(double[] x, double[] y) {
        if (!remote) return;
        if (x != null) x[0] = cx;
        if (y != null) y[0] = cy;
    }
    public static void cursorPosition(DoubleBuffer x, DoubleBuffer y) {
        if (!remote) return;
        if (x != null) x.put(x.position(), cx);
        if (y != null) y.put(y.position(), cy);
    }
    public static void afterEvents() { SELF.events(); }
    public static void beforeSwap(long f) {
        if (late) { late = false; recover(f); }
        if (f == window) SELF.image();
    }

    /** GLFW returns the previous callback when a new one is set: we take it, then put it back. */
    private static void recover(long f) {
        window = f;
        int n = 0;
        for (String t : new String[]{"Key", "Char", "CharMods", "MouseButton", "CursorPos", "Scroll", "WindowFocus"}) try {
            Method m = Class.forName(GLFW, true, loader).getMethod("glfwSet" + t + "Callback", long.class, Class.forName(GLFW + t + "CallbackI", true, loader));
            Object cb = m.invoke(null, f, null);
            if (cb == null) continue;
            m.invoke(null, f, cb);
            n++;
        } catch (Throwable x) { Link.log("callback " + t + " not found: " + x); }
        try { grabbed = (Integer) SELF.call(GLFW, "glfwGetInputMode", long.class, int.class).invoke(f, CURSOR_MODE) == CURSOR_DISABLED; } catch (Throwable ignore) { }
        Link.log("attached to a game that was already open, " + n + " callbacks recovered");
    }

    @Override ClassLoader loader() { return loader; }
    @Override void key(int t, int action, int mods) throws Throwable {
        if (keyCode == null) keyCode = call(GLFW, "glfwGetKeyScancode", int.class);
        fire("Key", t, (Integer) keyCode.invoke(t), action, mods);
    }
    @Override void character(int c) throws Throwable { fire("Char", c); fire("CharMods", c, 0); }
    @Override void button(int b, int action, int mods) throws Throwable { fire("MouseButton", b, action, mods); }
    @Override void mouse(double dx, double dy) throws Throwable { fire("CursorPos", cx, cy); }
    @Override void wheel(double x, double y) throws Throwable { fire("Scroll", x, y); }
    @Override void keepActive() throws Throwable { fire("WindowFocus", true); }
    @Override void size(int[] t) throws Throwable {
        if (framebufferSize == null) framebufferSize = call(GLFW, "glfwGetFramebufferSize", long.class, int[].class, int[].class);
        int[] l = new int[1], h = new int[1];
        framebufferSize.invoke(window, l, h);
        t[0] = l[0]; t[1] = h[0];
    }
    @Override void resize(int l, int h) throws Throwable {
        if (windowSize == null) windowSize = call(GLFW, "glfwSetWindowSize", long.class, int.class, int.class);
        windowSize.invoke(window, l, h);
    }
    @Override void moveOffScreen() throws Throwable {
        // Off screen rather than hidden: the graphics driver keeps drawing
        call(GLFW, "glfwSetWindowPos", long.class, int.class, int.class).invoke(window, -8000, 0);
        call(GLFW, "glfwSwapInterval", int.class).invoke(0);
    }

    /** Calls the callback that the game (or a mod) gave to GLFW. */
    private static void fire(String type, Object... args) throws Throwable {
        Object cb = callbacks.get(type);
        if (cb == null) return;
        MethodHandle h = calls.get(cb.getClass());
        if (h == null) {
            for (Method m : Class.forName(GLFW + type + "CallbackI", true, loader).getMethods()) if (m.getName().equals("invoke")) h = MethodHandles.publicLookup().unreflect(m);
            calls.put(cb.getClass(), h);
        }
        Object[] all = new Object[args.length + 2];
        all[0] = cb; all[1] = window;
        System.arraycopy(args, 0, all, 2, args.length);
        h.invokeWithArguments(all);
    }
}
