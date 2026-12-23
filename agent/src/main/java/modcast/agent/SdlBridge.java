package modcast.agent;

import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** Minecraft 26.3 and later (SDL 3): our commands go into SDL's real event queue. */
public final class SdlBridge extends Bridge {
    private static final SdlBridge SELF = new SdlBridge();
    static volatile ClassLoader loader;
    private static final String S = "org.lwjgl.sdl.SDL";
    private static final int KEY = 0x300, TEXT = 0x303, MOTION = 0x400, BUTTON = 0x401, WHEEL = 0x403, FOCUS = 0x20E;
    private static final long WINDOW_ACTIVE = 0x200 | 0x400;
    private static final int[] BUTTONS = {1, 3, 2, 4, 5};

    private static volatile long window;
    private static int number;
    private static ByteBuffer event;
    private static long address;
    private static MethodHandle push, keyCode, keyboard, size, resize, position;
    /** SDL keeps the address of the text without copying it: it has to live until the game has read it. */
    private static final ByteBuffer[] TEXTS = new ByteBuffer[256];
    private static int textIndex;

    public static void beforeSwap(long f) {
        if (f != window) { window = f; number = 0; }
        SELF.image();
    }
    public static void beforePoll() { if (window != 0) SELF.events(); }
    public static void mouseGrab(boolean on) { grabbed = on; }
    /** True = the game is kept from moving the real mouse of the PC while someone plays remotely. */
    public static boolean cursorSet(float x, float y) { cx = x; cy = y; return remote; }
    public static long flags(long real) { return remote ? real | WINDOW_ACTIVE : real; }
    public static int mouseState(int real, FloatBuffer x, FloatBuffer y) { return fill(real, x, y, 0, 0); }
    public static int globalMouseState(int real, FloatBuffer x, FloatBuffer y) {
        if (!remote) return real;
        try {
            if (position == null) position = SELF.call(S + "Video", "SDL_GetWindowPosition", long.class, IntBuffer.class, IntBuffer.class);
            IntBuffer px = intBuffer(), py = intBuffer();
            position.invoke(window, px, py);
            return fill(real, x, y, px.get(0), py.get(0));
        } catch (Throwable t) { return real; }
    }
    private static int fill(int real, FloatBuffer x, FloatBuffer y, int dx, int dy) {
        if (!remote) return real;
        if (x != null) x.put(x.position(), (float) cx + dx);
        if (y != null) y.put(y.position(), (float) cy + dy);
        for (int i = 0; i < BUTTONS.length; i++) if (buttons[i]) real |= 1 << BUTTONS[i] - 1;
        return real;
    }
    /** Only OpenGL images can be read: when Vulkan says no, Minecraft switches to OpenGL by itself. */
    public static boolean noVulkan() { Link.log("Vulkan refused, Minecraft will use OpenGL"); return true; }
    public static int vsync(int i) { return Settings.hidden ? 0 : i; }

    private static IntBuffer intBuffer() { return ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).asIntBuffer(); }

    private static void prepare(int type) throws Throwable {
        if (push == null) {
            event = ByteBuffer.allocateDirect(128).order(ByteOrder.nativeOrder());
            address = (Long) SELF.call("org.lwjgl.system.MemoryUtil", "memAddress", ByteBuffer.class).invoke(event);
            push = SELF.call(S + "Events", "nSDL_PushEvent", long.class);
        }
        if (number == 0) number = (Integer) SELF.call(S + "Video", "SDL_GetWindowID", long.class).invoke(window);
        for (int i = 0; i < 128; i += 8) event.putLong(i, 0);
        event.putInt(0, type).putLong(8, System.nanoTime()).putInt(16, number);
    }
    private static void send() throws Throwable { boolean ok = (Boolean) push.invoke(address); }

    @Override ClassLoader loader() { return loader; }
    @Override void key(int t, int action, int mods) throws Throwable {
        int s = Codes.SDL[t];
        if (s == 0) return;
        if (keyCode == null) {
            keyCode = call(S + "Keyboard", "SDL_GetKeyFromScancode", int.class, short.class, boolean.class);
            keyboard = call(S + "Keyboard", "SDL_GetKeyboardState");
        }
        // The game also reads the keyboard state straight from SDL's memory
        ByteBuffer k = (ByteBuffer) keyboard.invoke();
        if (k != null && s < k.capacity()) k.put(s, (byte) (action != 0 ? 1 : 0));
        short m = (short) ((mods & 1) != 0 ? 1 : 0);
        if ((mods & 2) != 0) m |= 0x40;
        if ((mods & 4) != 0) m |= 0x100;
        int code = (Integer) keyCode.invoke(s, (short) 0, true);
        prepare(KEY + (action == 0 ? 1 : 0));
        event.putInt(24, s).putInt(28, code).putShort(32, m).put(36, (byte) (action != 0 ? 1 : 0)).put(37, (byte) (action == 2 ? 1 : 0));
        send();
    }
    @Override void character(int c) throws Throwable {
        byte[] o = new String(Character.toChars(c)).getBytes("UTF-8");
        ByteBuffer t = ByteBuffer.allocateDirect(o.length + 1).order(ByteOrder.nativeOrder());
        t.put(o).put((byte) 0).flip();
        TEXTS[textIndex++ & 255] = t;
        long a = (Long) call("org.lwjgl.system.MemoryUtil", "memAddress", ByteBuffer.class).invoke(t);
        prepare(TEXT);
        event.putLong(24, a);
        send();
    }
    @Override void button(int b, int action, int mods) throws Throwable {
        if (b >= BUTTONS.length) return;
        prepare(BUTTON + (action == 0 ? 1 : 0));
        event.put(24, (byte) BUTTONS[b]).put(25, (byte) (action != 0 ? 1 : 0)).put(26, (byte) 1).putFloat(28, (float) cx).putFloat(32, (float) cy);
        send();
    }
    @Override void mouse(double dx, double dy) throws Throwable {
        prepare(MOTION);
        event.putFloat(28, (float) cx).putFloat(32, (float) cy).putFloat(36, (float) dx).putFloat(40, (float) dy);
        send();
    }
    @Override void wheel(double x, double y) throws Throwable {
        prepare(WHEEL);
        event.putFloat(24, (float) x).putFloat(28, (float) y).putFloat(36, (float) cx).putFloat(40, (float) cy).putInt(44, (int) x).putInt(48, (int) y);
        send();
    }
    @Override void keepActive() throws Throwable { prepare(FOCUS); send(); }
    @Override void size(int[] t) throws Throwable {
        if (size == null) size = call(S + "Video", "SDL_GetWindowSizeInPixels", long.class, IntBuffer.class, IntBuffer.class);
        IntBuffer l = intBuffer(), h = intBuffer();
        size.invoke(window, l, h);
        t[0] = l.get(0); t[1] = h.get(0);
    }
    @Override void resize(int l, int h) throws Throwable {
        if (resize == null) resize = call(S + "Video", "SDL_SetWindowSize", long.class, int.class, int.class);
        resize.invoke(window, l, h);
    }
    @Override void moveOffScreen() throws Throwable { call(S + "Video", "SDL_SetWindowPosition", long.class, int.class, int.class).invoke(window, -8000, 0); }
}
