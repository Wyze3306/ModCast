package modcast.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Adds our calls to the LWJGL classes (window, keyboard, mouse, sound), never to Minecraft or to mods. */
public final class Patcher implements ClassFileTransformer, Opcodes {
    private static final String P = "modcast/agent/", GLFW = P + "GlfwBridge", SDL = P + "SdlBridge", LEGACY = P + "LegacyBridge", SOUND = P + "AudioBridge", EVENTS = P + "SoundEvents";
    private static final Set<String> TARGETS = new HashSet<String>(Arrays.asList(
        "org/lwjgl/glfw/GLFW", "org/lwjgl/glfw/GLFWVulkan",
        "org/lwjgl/sdl/SDLVideo", "org/lwjgl/sdl/SDLEvents", "org/lwjgl/sdl/SDLMouse", "org/lwjgl/sdl/SDLVulkan",
        "org/lwjgl/opengl/Display", "org/lwjgl/input/Keyboard", "org/lwjgl/input/Mouse",
        "org/lwjgl/openal/ALC10", "org/lwjgl/openal/SOFTHRTF", "org/lwjgl/openal/AL10"));

    static boolean isTarget(String c) { return TARGETS.contains(c.replace('.', '/')); }

    @Override
    public byte[] transform(ClassLoader cl, final String name, Class<?> c, ProtectionDomain d, byte[] bytes) {
        if (name == null || !TARGETS.contains(name) || name.contains("/openal/") && !Settings.audio) return null;
        if (name.contains("/glfw/")) GlfwBridge.loader = cl;
        else if (name.contains("/sdl/")) SdlBridge.loader = cl;
        else if (name.contains("/openal/")) AudioBridge.loader = cl;
        else LegacyBridge.loader = cl;
        try {
            ClassReader r = new ClassReader(bytes);
            final boolean frames = (r.readShort(6) & 0xFFFF) >= V1_6;
            // COMPUTE_FRAMES would have to load game classes, so we write our stack frames by hand
            ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
            r.accept(new ClassVisitor(ASM9, w) {
                @Override
                public MethodVisitor visitMethod(int acc, String m, String desc, String sig, String[] ex) {
                    MethodVisitor v = super.visitMethod(acc, m, desc, sig, ex);
                    if ((acc & ACC_STATIC) == 0 || (acc & (ACC_NATIVE | ACC_PRIVATE)) != 0) return v;
                    if (name.contains("/glfw/")) return glfw(v, m, desc, frames);
                    if (name.contains("/sdl/")) return sdl(v, m, desc, frames);
                    if (name.endsWith("/AL10")) return heard(v, m, desc);
                    if (name.contains("/openal/")) return audio(v, m, desc, frames);
                    return name.endsWith("/Display") ? window(v, m, desc) : name.endsWith("/Keyboard") ? keyboard(v, m, desc) : mouse(v, m, desc);
                }
            }, 0);
            Link.log("patched " + name);
            return w.toByteArray();
        } catch (Throwable t) {
            Link.log("could not patch " + name + ": " + t);
            return null;
        }
    }

    // ---- 1.13 to 26.2
    private static MethodVisitor glfw(MethodVisitor v, final String m, String desc, boolean frames) {
        if (m.equals("glfwVulkanSupported")) return refuse(v, SDL, "noVulkan", "", ICONST_0, frames);
        if (m.equals("glfwSwapBuffers")) return before(v, GLFW, "beforeSwap", "J");
        if (m.equals("glfwPollEvents") || m.startsWith("glfwWaitEvents")) return atExit(v, new Insertion() { public void write(MethodVisitor x) { call(x, GLFW, "afterEvents", "()V"); } });
        if (m.startsWith("glfwSet") && m.endsWith("Callback") && desc.startsWith("(JLorg/lwjgl/glfw/")) return atEntry(v, new Insertion() { public void write(MethodVisitor x) {
            x.visitLdcInsn(m.substring(7, m.length() - 8)); x.visitVarInsn(LLOAD, 0); x.visitVarInsn(ALOAD, 2);
            call(x, GLFW, "callback", "(Ljava/lang/String;JLjava/lang/Object;)V"); } });
        if (m.equals("glfwSetInputMode")) return before(v, GLFW, "inputMode", "JII");
        if (m.equals("glfwSetCursorPos")) return atEntry(v, new Insertion() { public void write(MethodVisitor x) {
            x.visitVarInsn(DLOAD, 2); x.visitVarInsn(DLOAD, 4); call(x, GLFW, "cursorSet", "(DD)V"); } });
        if ((m.equals("glfwGetKey") || m.equals("glfwGetMouseButton") || m.equals("glfwGetWindowAttrib")) && desc.equals("(JI)I"))
            return filterResult(v, GLFW, m.equals("glfwGetKey") ? "keyState" : m.equals("glfwGetMouseButton") ? "buttonState" : "attribute", "(II)I", ILOAD, 2);
        if (m.equals("glfwGetCursorPos")) {
            final String t = Type.getArgumentTypes(desc)[1].getDescriptor();
            return atExit(v, new Insertion() { public void write(MethodVisitor x) {
                x.visitVarInsn(ALOAD, 2); x.visitVarInsn(ALOAD, 3); call(x, GLFW, "cursorPosition", "(" + t + t + ")V"); } });
        }
        if (m.equals("glfwCreateWindow") && desc.endsWith(")J")) return atExit(v, new Insertion() { public void write(MethodVisitor x) { x.visitInsn(DUP2); call(x, GLFW, "windowCreated", "(J)V"); } });
        if (m.equals("glfwSwapInterval")) return filterInterval(v, GLFW);
        return v;
    }

    // ---- 26.3 and later
    private static MethodVisitor sdl(MethodVisitor v, String m, final String desc, boolean frames) {
        if (m.equals("SDL_GL_SwapWindow")) return before(v, SDL, "beforeSwap", "J");
        if (m.equals("SDL_GL_SetSwapInterval")) return filterInterval(v, SDL);
        if (m.equals("SDL_PollEvent")) return before(v, SDL, "beforePoll", "");
        if (m.equals("SDL_GetWindowFlags")) return filterResult(v, SDL, "flags", "(J)J");
        if (m.equals("SDL_SetWindowRelativeMouseMode")) return atEntry(v, new Insertion() { public void write(MethodVisitor x) { x.visitVarInsn(ILOAD, 2); call(x, SDL, "mouseGrab", "(Z)V"); } });
        if (m.equals("SDL_WarpMouseInWindow")) return refuse(v, SDL, "cursorSet", "_JFF", -1, frames);
        if ((m.equals("SDL_GetMouseState") || m.equals("SDL_GetGlobalMouseState")) && desc.startsWith("(Ljava/nio/FloatBuffer;"))
            return filterResult(v, SDL, m.equals("SDL_GetMouseState") ? "mouseState" : "globalMouseState", "(ILjava/nio/FloatBuffer;Ljava/nio/FloatBuffer;)I", ALOAD, 0, ALOAD, 1);
        if (m.equals("SDL_Vulkan_LoadLibrary")) return refuse(v, SDL, "noVulkan", "", ICONST_0, frames);
        return v;
    }

    // ---- 1.12 and earlier
    private static MethodVisitor window(MethodVisitor v, String m, String desc) {
        if (m.equals("swapBuffers")) return before(v, LEGACY, "beforeSwap", "");
        if (m.equals("isActive")) return filterResult(v, LEGACY, "active", "(Z)Z");
        return v;
    }
    private static MethodVisitor keyboard(MethodVisitor v, String m, String desc) {
        if (m.equals("next")) return filterResult(v, LEGACY, "nextKeyboard", "(Z)Z");
        if (m.equals("getEventKey")) return filterResult(v, LEGACY, "eventKey", "(I)I");
        if (m.equals("getEventCharacter")) return filterResult(v, LEGACY, "eventCharacter", "(C)C");
        if (m.equals("getEventKeyState")) return filterResult(v, LEGACY, "eventKeyState", "(Z)Z");
        if (m.equals("isRepeatEvent")) return filterResult(v, LEGACY, "eventRepeat", "(Z)Z");
        if (m.equals("isKeyDown")) return filterResult(v, LEGACY, "keyDown", "(ZI)Z", ILOAD, 0);
        return v;
    }
    private static MethodVisitor mouse(MethodVisitor v, String m, String desc) {
        if (m.equals("next")) return filterResult(v, LEGACY, "nextMouse", "(Z)Z");
        if (m.equals("getEventButton")) return filterResult(v, LEGACY, "eventButton", "(I)I");
        if (m.equals("getEventButtonState")) return filterResult(v, LEGACY, "eventButtonState", "(Z)Z");
        if (m.equals("getEventX")) return filterResult(v, LEGACY, "eventX", "(I)I");
        if (m.equals("getEventY")) return filterResult(v, LEGACY, "eventY", "(I)I");
        if (m.equals("getEventDX")) return filterResult(v, LEGACY, "eventDX", "(I)I");
        if (m.equals("getEventDY")) return filterResult(v, LEGACY, "eventDY", "(I)I");
        if (m.equals("getEventDWheel")) return filterResult(v, LEGACY, "eventWheel", "(I)I");
        if (m.equals("getX")) return filterResult(v, LEGACY, "x", "(I)I");
        if (m.equals("getY")) return filterResult(v, LEGACY, "y", "(I)I");
        if (m.equals("getDX")) return filterResult(v, LEGACY, "dx", "(I)I");
        if (m.equals("getDY")) return filterResult(v, LEGACY, "dy", "(I)I");
        if (m.equals("getDWheel")) return filterResult(v, LEGACY, "dWheel", "(I)I");
        if (m.equals("isButtonDown")) return filterResult(v, LEGACY, "buttonDown", "(ZI)Z", ILOAD, 0);
        if (m.equals("isInsideWindow")) return filterResult(v, LEGACY, "active", "(Z)Z");
        if (m.equals("setGrabbed")) return before(v, LEGACY, "mouseGrabbed", "Z");
        if (m.equals("setCursorPosition")) return before(v, LEGACY, "cursorSet", "II");
        return v;
    }

    // ---- sound, all versions
    private static MethodVisitor audio(MethodVisitor v, String m, String desc, final boolean frames) {
        final boolean legacy = desc.contains("org/lwjgl/openal/ALC");
        if (m.equals("alcOpenDevice") && !desc.endsWith(")V")) return atEntry(v, new Insertion() { public void write(MethodVisitor x) {
            Label no = new Label();
            if (legacy) {
                call(x, SOUND, "openLegacy", "()Ljava/lang/Object;");
                x.visitInsn(DUP); x.visitJumpInsn(IFNULL, no);
                x.visitTypeInsn(CHECKCAST, "org/lwjgl/openal/ALCdevice"); x.visitInsn(ARETURN);
                x.visitLabel(no);
                if (frames) x.visitFrame(F_SAME1, 0, null, 1, new Object[]{"java/lang/Object"});
                x.visitInsn(POP);
            } else {
                call(x, SOUND, "open", "()J");
                x.visitInsn(DUP2); x.visitInsn(LCONST_0); x.visitInsn(LCMP); x.visitJumpInsn(IFEQ, no);
                x.visitInsn(LRETURN);
                x.visitLabel(no);
                if (frames) x.visitFrame(F_SAME1, 0, null, 1, new Object[]{LONG});
                x.visitInsn(POP2);
            }
        } });
        if (m.equals("alcCreateContext") || m.equals("alcResetDeviceSOFT")) {
            final String t = Type.getArgumentTypes(desc)[1].getDescriptor();
            if (!t.equals("[I") && !t.equals("Ljava/nio/IntBuffer;")) return v;
            return atEntry(v, new Insertion() { public void write(MethodVisitor x) {
                int b = legacy ? 1 : 2;
                x.visitVarInsn(legacy ? ALOAD : LLOAD, 0); x.visitVarInsn(ALOAD, b);
                call(x, SOUND, "attributes", "(" + (legacy ? "Ljava/lang/Object;" : "J") + t + ")" + t);
                x.visitVarInsn(ASTORE, b); } });
        }
        if (m.equals("alcGetInteger") && desc.equals("(JI)I")) return filterResult(v, SOUND, "state", "(II)I", ILOAD, 2);
        if (m.equals("alcCloseDevice") && desc.equals("(J)Z")) return before(v, SOUND, "close", "J");
        return v;
    }

    private static final String[] HEARD = {"alSourcei", "sourcei", "alSourcef", "sourcef", "alSource3f", "source3f", "alSourcefv", "sourcefv", "alSource", "sourcefv",
        "alSourceQueueBuffers", "queue", "alDeleteSources", "delete", "alListenerf", "listenerf", "alListener3f", "listener3f", "alListenerfv", "listenerfv", "alListener", "listenerfv",
        "alDistanceModel", "distanceModel", "alSourcePlay", "play", "alSourcePlayv", "play", "alSourceStop", "stop", "alSourceStopv", "stop", "alSourcePause", "pause", "alSourcePausev", "pause"};

    /** Every change to a sound goes through SoundEvents first, with the same arguments. */
    private static MethodVisitor heard(MethodVisitor v, String m, String desc) {
        String args = desc.substring(1, desc.indexOf(')'));
        if (m.equals("alBufferData")) return args.equals("IILjava/nio/ByteBuffer;I") || args.equals("IILjava/nio/ShortBuffer;I") ? before(v, EVENTS, "bufferData", args) : v;
        for (int i = 0; i < HEARD.length; i += 2) if (HEARD[i].equals(m)) return before(v, EVENTS, HEARD[i + 1], args);
        return v;
    }

    private interface Insertion { void write(MethodVisitor v); }

    private static void call(MethodVisitor x, String owner, String name, String desc) { x.visitMethodInsn(INVOKESTATIC, owner, name, desc, false); }

    private static MethodVisitor atEntry(MethodVisitor v, final Insertion a) {
        return new MethodVisitor(ASM9, v) { @Override public void visitCode() { super.visitCode(); a.write(mv); } };
    }

    private static MethodVisitor atExit(MethodVisitor v, final Insertion a) {
        return new MethodVisitor(ASM9, v) { @Override public void visitInsn(int op) {
            if (op >= IRETURN && op <= RETURN) a.write(mv);
            super.visitInsn(op); } };
    }

    /** Loads the first arguments of the method, as described. A leading _ skips the first one. */
    private static String loadArgs(MethodVisitor x, String args) {
        boolean skip = args.startsWith("_");
        StringBuilder d = new StringBuilder("(");
        int slot = 0;
        for (Type t : Type.getArgumentTypes("(" + (skip ? args.substring(1) : args) + ")V")) {
            if (skip) skip = false; else { x.visitVarInsn(t.getOpcode(ILOAD), slot); d.append(t.getDescriptor()); }
            slot += t.getSize();
        }
        return d.append(")").toString();
    }

    private static MethodVisitor before(MethodVisitor v, final String owner, final String name, final String args) {
        return atEntry(v, new Insertion() { public void write(MethodVisitor x) { String d = loadArgs(x, args); call(x, owner, name, d + "V"); } });
    }

    /** The first argument, an int, goes through vsync(). */
    private static MethodVisitor filterInterval(MethodVisitor v, final String owner) {
        return atEntry(v, new Insertion() { public void write(MethodVisitor x) { x.visitVarInsn(ILOAD, 0); call(x, owner, "vsync", "(I)I"); x.visitVarInsn(ISTORE, 0); } });
    }

    /** If our method answers true, the LWJGL one does not run and returns the given value (-1 = nothing to return). */
    private static MethodVisitor refuse(MethodVisitor v, final String owner, final String name, final String args, final int returned, final boolean frames) {
        return atEntry(v, new Insertion() { public void write(MethodVisitor x) {
            Label no = new Label();
            String d = loadArgs(x, args);
            call(x, owner, name, d + "Z");
            x.visitJumpInsn(IFEQ, no);
            if (returned < 0) x.visitInsn(RETURN); else { x.visitInsn(returned); x.visitInsn(IRETURN); }
            x.visitLabel(no);
            if (frames) x.visitFrame(F_SAME, 0, null, 0, null);
            x.visitInsn(NOP);
        } });
    }

    /** The returned value goes through our method, followed by the given variables (instruction, index). */
    private static MethodVisitor filterResult(MethodVisitor v, final String owner, final String name, final String desc, final int... variables) {
        return atExit(v, new Insertion() { public void write(MethodVisitor x) {
            for (int i = 0; i < variables.length; i += 2) x.visitVarInsn(variables[i], variables[i + 1]);
            call(x, owner, name, desc); } });
    }
}
