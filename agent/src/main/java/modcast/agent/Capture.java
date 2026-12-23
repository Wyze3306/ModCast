package modcast.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;

/** Reads the image asynchronously (two alternating buffers) so the game is not slowed down. */
final class Capture {
    private static final int PACK = 0x88EB, PACK_BOUND = 0x88ED, FBO_READ = 0x8CA8, FBO_BOUND = 0x8CAA, BGRA = 0x80E1, BYTE = 0x1401;
    private final MethodHandle getInt, pixelStore, readToBuffer, readBuffer, createBuffer, bindBuffer, allocate, map, unmap, bindFramebuffer;
    private final int[] pbo = new int[2];
    private final boolean[] filled = new boolean[2];
    private int l, h, turn;
    /** 0 = mapped buffer, 1 = copied buffer, 2 = direct read. The fastest one depends on the graphics driver, so we measure. */
    private int method = 1;
    private int images, trial = -1;
    private final long[] cost = new long[3];
    private ByteBuffer staging;
    private final MethodHandle copyBuffer, readDirect;

    Capture(ClassLoader cl) throws Throwable {
        getInt = m(cl, "GL11", "glGetInteger", int.class);
        pixelStore = m(cl, "GL11", "glPixelStorei", int.class, int.class);
        readToBuffer = m(cl, "GL11", "glReadPixels", int.class, int.class, int.class, int.class, int.class, int.class, long.class);
        readBuffer = m(cl, "GL11", "glReadBuffer", int.class);
        createBuffer = m(cl, "GL15", "glGenBuffers");
        bindBuffer = m(cl, "GL15", "glBindBuffer", int.class, int.class);
        allocate = m(cl, "GL15", "glBufferData", int.class, long.class, int.class);
        MethodHandle o;
        try { o = m(cl, "GL15", "glMapBuffer", int.class, int.class); }
        catch (NoSuchMethodException legacy) { o = MethodHandles.insertArguments(m(cl, "GL15", "glMapBuffer", int.class, int.class, ByteBuffer.class), 2, (Object) null); }
        map = o;
        unmap = m(cl, "GL15", "glUnmapBuffer", int.class);
        copyBuffer = m(cl, "GL15", "glGetBufferSubData", int.class, long.class, ByteBuffer.class);
        readDirect = m(cl, "GL11", "glReadPixels", int.class, int.class, int.class, int.class, int.class, int.class, ByteBuffer.class);
        bindFramebuffer = m(cl, "GL30", "glBindFramebuffer", int.class, int.class);
        pbo[0] = (Integer) createBuffer.invoke();
        pbo[1] = (Integer) createBuffer.invoke();
    }

    private static MethodHandle m(ClassLoader cl, String c, String n, Class<?>... p) throws Exception {
        return MethodHandles.publicLookup().unreflect(Class.forName("org.lwjgl.opengl." + c, true, cl).getMethod(n, p));
    }

    void read(int nl, int nh, boolean grabbed, double cx, double cy) throws Throwable {
        int oldPack = (Integer) getInt.invoke(PACK_BOUND), oldFbo = (Integer) getInt.invoke(FBO_BOUND);
        int alignment = (Integer) getInt.invoke(0x0D05), rowLength = (Integer) getInt.invoke(0x0D02);
        int skipRows = (Integer) getInt.invoke(0x0D03), skipPixels = (Integer) getInt.invoke(0x0D04);
        bindFramebuffer.invoke(FBO_READ, 0);
        int oldReadBuffer = (Integer) getInt.invoke(0x0C02);
        try {
            if (nl != l || nh != h) {
                l = nl; h = nh;
                staging = ByteBuffer.allocateDirect(l * h * 4);
                for (int i = 0; i < 2; i++) {
                    bindBuffer.invoke(PACK, pbo[i]);
                    allocate.invoke(PACK, (long) l * h * 4, 0x88E1);
                    filled[i] = false;
                }
            }
            pixelStore.invoke(0x0D05, 4); pixelStore.invoke(0x0D02, 0); pixelStore.invoke(0x0D03, 0); pixelStore.invoke(0x0D04, 0);
            readBuffer.invoke(0x0405);
            long t0 = System.nanoTime();
            if (method == 2) {
                bindBuffer.invoke(PACK, 0);
                staging.clear();
                readDirect.invoke(0, 0, l, h, BGRA, BYTE, staging);
                Link.image(staging, l, h, grabbed, cx, cy);
            } else {
                bindBuffer.invoke(PACK, pbo[turn]);
                readToBuffer.invoke(0, 0, l, h, BGRA, BYTE, 0L);
                filled[turn] = true;
                turn ^= 1;
                if (filled[turn]) {
                    bindBuffer.invoke(PACK, pbo[turn]);
                    if (method == 1) {
                        staging.clear();
                        copyBuffer.invoke(PACK, 0L, staging);
                        Link.image(staging, l, h, grabbed, cx, cy);
                    } else {
                        ByteBuffer b = (ByteBuffer) map.invoke(PACK, 0x88B8);
                        if (b != null) {
                            Link.image(b, l, h, grabbed, cx, cy);
                            boolean ok = (Boolean) unmap.invoke(PACK);
                        }
                    }
                }
            }
            choose(System.nanoTime() - t0);
        } finally {
            readBuffer.invoke(oldReadBuffer);
            pixelStore.invoke(0x0D05, alignment); pixelStore.invoke(0x0D02, rowLength); pixelStore.invoke(0x0D03, skipRows); pixelStore.invoke(0x0D04, skipPixels);
            bindBuffer.invoke(PACK, oldPack);
            bindFramebuffer.invoke(FBO_READ, oldFbo);
        }
    }

    /** Compared once at the start and twice later: timings are misleading while the game is still loading. */
    private void choose(long duration) {
        images++;
        if (trial < 0) {
            if (images != 40 && images != 1500 && images != 15000) return;
            java.util.Arrays.fill(cost, Long.MAX_VALUE);
            method = 0; trial = 0;
            return;
        }
        // The first 3 images of each method warm it up; after that the best of 6 counts
        if (trial >= 3) cost[method] = Math.min(cost[method], duration);
        if (++trial < 9) return;
        trial = 0;
        if (++method < 3) return;
        method = 0; trial = -1;
        for (int i = 1; i < 3; i++) if (cost[i] < cost[method]) method = i;
        Link.log(String.format(java.util.Locale.ROOT, "image reading, ms per method: %.1f / %.1f / %.1f -> %d", cost[0] / 1e6, cost[1] / 1e6, cost[2] / 1e6, method));
    }
}
