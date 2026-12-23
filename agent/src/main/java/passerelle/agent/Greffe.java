package passerelle.agent;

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

/** Ajoute nos appels dans les classes LWJGL (fenetre, clavier, souris, son), jamais dans Minecraft ni dans les mods. */
public final class Greffe implements ClassFileTransformer, Opcodes {
    private static final String P = "passerelle/agent/", GLFW = P + "PontGlfw", SDL = P + "PontSdl", ANCIEN = P + "PontAncien", SON = P + "PontAudio";
    private static final Set<String> CIBLES = new HashSet<String>(Arrays.asList(
        "org/lwjgl/glfw/GLFW", "org/lwjgl/glfw/GLFWVulkan",
        "org/lwjgl/sdl/SDLVideo", "org/lwjgl/sdl/SDLEvents", "org/lwjgl/sdl/SDLMouse", "org/lwjgl/sdl/SDLVulkan",
        "org/lwjgl/opengl/Display", "org/lwjgl/input/Keyboard", "org/lwjgl/input/Mouse",
        "org/lwjgl/openal/ALC10", "org/lwjgl/openal/SOFTHRTF"));

    static boolean concerne(String c) { return CIBLES.contains(c.replace('.', '/')); }

    @Override
    public byte[] transform(ClassLoader cl, final String nom, Class<?> c, ProtectionDomain d, byte[] octets) {
        if (nom == null || !CIBLES.contains(nom) || nom.contains("/openal/") && !Reglages.audio) return null;
        if (nom.contains("/glfw/")) PontGlfw.chargeur = cl;
        else if (nom.contains("/sdl/")) PontSdl.chargeur = cl;
        else if (nom.contains("/openal/")) PontAudio.chargeur = cl;
        else PontAncien.chargeur = cl;
        try {
            ClassReader r = new ClassReader(octets);
            final boolean cadres = (r.readShort(6) & 0xFFFF) >= V1_6;
            // COMPUTE_FRAMES demanderait de charger des classes du jeu : on ecrit nos cadres a la main
            ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
            r.accept(new ClassVisitor(ASM9, w) {
                @Override
                public MethodVisitor visitMethod(int acc, String m, String desc, String sig, String[] ex) {
                    MethodVisitor v = super.visitMethod(acc, m, desc, sig, ex);
                    if ((acc & ACC_STATIC) == 0 || (acc & (ACC_NATIVE | ACC_PRIVATE)) != 0) return v;
                    if (nom.contains("/glfw/")) return glfw(v, m, desc, cadres);
                    if (nom.contains("/sdl/")) return sdl(v, m, desc, cadres);
                    if (nom.contains("/openal/")) return audio(v, m, desc, cadres);
                    return nom.endsWith("/Display") ? fenetre(v, m, desc) : nom.endsWith("/Keyboard") ? clavier(v, m, desc) : souris(v, m, desc);
                }
            }, 0);
            Lien.journal("greffe posee sur " + nom);
            return w.toByteArray();
        } catch (Throwable t) {
            Lien.journal("greffe impossible sur " + nom + " : " + t);
            return null;
        }
    }

    // ---- 1.13 a 26.2
    private static MethodVisitor glfw(MethodVisitor v, final String m, String desc, boolean cadres) {
        if (m.equals("glfwVulkanSupported")) return refuser(v, SDL, "sansVulkan", "", ICONST_0, cadres);
        if (m.equals("glfwSwapBuffers")) return avant(v, GLFW, "avantEchange", "J");
        if (m.equals("glfwPollEvents") || m.startsWith("glfwWaitEvents")) return sortie(v, new Ajout() { public void ecrire(MethodVisitor x) { appel(x, GLFW, "apresEvenements", "()V"); } });
        if (m.startsWith("glfwSet") && m.endsWith("Callback") && desc.startsWith("(JLorg/lwjgl/glfw/")) return entree(v, new Ajout() { public void ecrire(MethodVisitor x) {
            x.visitLdcInsn(m.substring(7, m.length() - 8)); x.visitVarInsn(LLOAD, 0); x.visitVarInsn(ALOAD, 2);
            appel(x, GLFW, "rappel", "(Ljava/lang/String;JLjava/lang/Object;)V"); } });
        if (m.equals("glfwSetInputMode")) return avant(v, GLFW, "modeEntree", "JII");
        if (m.equals("glfwSetCursorPos")) return entree(v, new Ajout() { public void ecrire(MethodVisitor x) {
            x.visitVarInsn(DLOAD, 2); x.visitVarInsn(DLOAD, 4); appel(x, GLFW, "curseurPlace", "(DD)V"); } });
        if ((m.equals("glfwGetKey") || m.equals("glfwGetMouseButton") || m.equals("glfwGetWindowAttrib")) && desc.equals("(JI)I"))
            return resultat(v, GLFW, m.equals("glfwGetKey") ? "etatTouche" : m.equals("glfwGetMouseButton") ? "etatBouton" : "attribut", "(II)I", ILOAD, 2);
        if (m.equals("glfwGetCursorPos")) {
            final String t = Type.getArgumentTypes(desc)[1].getDescriptor();
            return sortie(v, new Ajout() { public void ecrire(MethodVisitor x) {
                x.visitVarInsn(ALOAD, 2); x.visitVarInsn(ALOAD, 3); appel(x, GLFW, "positionCurseur", "(" + t + t + ")V"); } });
        }
        if (m.equals("glfwCreateWindow") && desc.endsWith(")J")) return sortie(v, new Ajout() { public void ecrire(MethodVisitor x) { x.visitInsn(DUP2); appel(x, GLFW, "fenetreCreee", "(J)V"); } });
        if (m.equals("glfwSwapInterval")) return remplacer(v, GLFW);
        return v;
    }

    // ---- 26.3 et plus
    private static MethodVisitor sdl(MethodVisitor v, String m, final String desc, boolean cadres) {
        if (m.equals("SDL_GL_SwapWindow")) return avant(v, SDL, "avantEchange", "J");
        if (m.equals("SDL_GL_SetSwapInterval")) return remplacer(v, SDL);
        if (m.equals("SDL_PollEvent")) return avant(v, SDL, "avantLecture", "");
        if (m.equals("SDL_GetWindowFlags")) return resultat(v, SDL, "drapeaux", "(J)J");
        if (m.equals("SDL_SetWindowRelativeMouseMode")) return entree(v, new Ajout() { public void ecrire(MethodVisitor x) { x.visitVarInsn(ILOAD, 2); appel(x, SDL, "souriPrise", "(Z)V"); } });
        if (m.equals("SDL_WarpMouseInWindow")) return refuser(v, SDL, "curseurPlace", "_JFF", -1, cadres);
        if ((m.equals("SDL_GetMouseState") || m.equals("SDL_GetGlobalMouseState")) && desc.startsWith("(Ljava/nio/FloatBuffer;"))
            return resultat(v, SDL, m.equals("SDL_GetMouseState") ? "etatSouris" : "etatSourisEcran", "(ILjava/nio/FloatBuffer;Ljava/nio/FloatBuffer;)I", ALOAD, 0, ALOAD, 1);
        if (m.equals("SDL_Vulkan_LoadLibrary")) return refuser(v, SDL, "sansVulkan", "", ICONST_0, cadres);
        return v;
    }

    // ---- 1.12 et avant
    private static MethodVisitor fenetre(MethodVisitor v, String m, String desc) {
        if (m.equals("swapBuffers")) return avant(v, ANCIEN, "avantEchange", "");
        if (m.equals("isActive")) return resultat(v, ANCIEN, "actif", "(Z)Z");
        return v;
    }
    private static MethodVisitor clavier(MethodVisitor v, String m, String desc) {
        if (m.equals("next")) return resultat(v, ANCIEN, "clavierSuivant", "(Z)Z");
        if (m.equals("getEventKey")) return resultat(v, ANCIEN, "codeFrappe", "(I)I");
        if (m.equals("getEventCharacter")) return resultat(v, ANCIEN, "lettreFrappe", "(C)C");
        if (m.equals("getEventKeyState")) return resultat(v, ANCIEN, "etatFrappe", "(Z)Z");
        if (m.equals("isRepeatEvent")) return resultat(v, ANCIEN, "repetition", "(Z)Z");
        if (m.equals("isKeyDown")) return resultat(v, ANCIEN, "toucheEnfoncee", "(ZI)Z", ILOAD, 0);
        return v;
    }
    private static MethodVisitor souris(MethodVisitor v, String m, String desc) {
        if (m.equals("next")) return resultat(v, ANCIEN, "sourisSuivante", "(Z)Z");
        if (m.equals("getEventButton")) return resultat(v, ANCIEN, "boutonGeste", "(I)I");
        if (m.equals("getEventButtonState")) return resultat(v, ANCIEN, "etatGeste", "(Z)Z");
        if (m.equals("getEventX")) return resultat(v, ANCIEN, "xGeste", "(I)I");
        if (m.equals("getEventY")) return resultat(v, ANCIEN, "yGeste", "(I)I");
        if (m.equals("getEventDX")) return resultat(v, ANCIEN, "dxGeste", "(I)I");
        if (m.equals("getEventDY")) return resultat(v, ANCIEN, "dyGeste", "(I)I");
        if (m.equals("getEventDWheel")) return resultat(v, ANCIEN, "moletteGeste", "(I)I");
        if (m.equals("getX")) return resultat(v, ANCIEN, "x", "(I)I");
        if (m.equals("getY")) return resultat(v, ANCIEN, "y", "(I)I");
        if (m.equals("getDX")) return resultat(v, ANCIEN, "dx", "(I)I");
        if (m.equals("getDY")) return resultat(v, ANCIEN, "dy", "(I)I");
        if (m.equals("getDWheel")) return resultat(v, ANCIEN, "dmolette", "(I)I");
        if (m.equals("isButtonDown")) return resultat(v, ANCIEN, "boutonEnfonce", "(ZI)Z", ILOAD, 0);
        if (m.equals("isInsideWindow")) return resultat(v, ANCIEN, "actif", "(Z)Z");
        if (m.equals("setGrabbed")) return avant(v, ANCIEN, "sourisPrise", "Z");
        if (m.equals("setCursorPosition")) return avant(v, ANCIEN, "curseurPlace", "II");
        return v;
    }

    // ---- son, toutes versions
    private static MethodVisitor audio(MethodVisitor v, String m, String desc, final boolean cadres) {
        final boolean ancien = desc.contains("org/lwjgl/openal/ALC");
        if (m.equals("alcOpenDevice") && !desc.endsWith(")V")) return entree(v, new Ajout() { public void ecrire(MethodVisitor x) {
            Label non = new Label();
            if (ancien) {
                appel(x, SON, "ouvrirAncien", "()Ljava/lang/Object;");
                x.visitInsn(DUP); x.visitJumpInsn(IFNULL, non);
                x.visitTypeInsn(CHECKCAST, "org/lwjgl/openal/ALCdevice"); x.visitInsn(ARETURN);
                x.visitLabel(non);
                if (cadres) x.visitFrame(F_SAME1, 0, null, 1, new Object[]{"java/lang/Object"});
                x.visitInsn(POP);
            } else {
                appel(x, SON, "ouvrir", "()J");
                x.visitInsn(DUP2); x.visitInsn(LCONST_0); x.visitInsn(LCMP); x.visitJumpInsn(IFEQ, non);
                x.visitInsn(LRETURN);
                x.visitLabel(non);
                if (cadres) x.visitFrame(F_SAME1, 0, null, 1, new Object[]{LONG});
                x.visitInsn(POP2);
            }
        } });
        if (m.equals("alcCreateContext") || m.equals("alcResetDeviceSOFT")) {
            final String t = Type.getArgumentTypes(desc)[1].getDescriptor();
            if (!t.equals("[I") && !t.equals("Ljava/nio/IntBuffer;")) return v;
            return entree(v, new Ajout() { public void ecrire(MethodVisitor x) {
                int b = ancien ? 1 : 2;
                x.visitVarInsn(ancien ? ALOAD : LLOAD, 0); x.visitVarInsn(ALOAD, b);
                appel(x, SON, "attributs", "(" + (ancien ? "Ljava/lang/Object;" : "J") + t + ")" + t);
                x.visitVarInsn(ASTORE, b); } });
        }
        if (m.equals("alcGetInteger") && desc.equals("(JI)I")) return resultat(v, SON, "etat", "(II)I", ILOAD, 2);
        if (m.equals("alcCloseDevice") && desc.equals("(J)Z")) return avant(v, SON, "fermer", "J");
        return v;
    }

    private interface Ajout { void ecrire(MethodVisitor v); }

    private static void appel(MethodVisitor x, String classe, String nom, String desc) { x.visitMethodInsn(INVOKESTATIC, classe, nom, desc, false); }

    private static MethodVisitor entree(MethodVisitor v, final Ajout a) {
        return new MethodVisitor(ASM9, v) { @Override public void visitCode() { super.visitCode(); a.ecrire(mv); } };
    }

    private static MethodVisitor sortie(MethodVisitor v, final Ajout a) {
        return new MethodVisitor(ASM9, v) { @Override public void visitInsn(int op) {
            if (op >= IRETURN && op <= RETURN) a.ecrire(mv);
            super.visitInsn(op); } };
    }

    /** Charge les premiers arguments de la methode, tels que decrits. Un _ devant dit de sauter le premier. */
    private static String charger(MethodVisitor x, String args) {
        boolean saut = args.startsWith("_");
        StringBuilder d = new StringBuilder("(");
        int case_ = 0;
        for (Type t : Type.getArgumentTypes("(" + (saut ? args.substring(1) : args) + ")V")) {
            if (saut) saut = false; else { x.visitVarInsn(t.getOpcode(ILOAD), case_); d.append(t.getDescriptor()); }
            case_ += t.getSize();
        }
        return d.append(")").toString();
    }

    private static MethodVisitor avant(MethodVisitor v, final String classe, final String nom, final String args) {
        return entree(v, new Ajout() { public void ecrire(MethodVisitor x) { String d = charger(x, args); appel(x, classe, nom, d + "V"); } });
    }

    /** Le premier argument, un entier, passe par synchro(). */
    private static MethodVisitor remplacer(MethodVisitor v, final String classe) {
        return entree(v, new Ajout() { public void ecrire(MethodVisitor x) { x.visitVarInsn(ILOAD, 0); appel(x, classe, "synchro", "(I)I"); x.visitVarInsn(ISTORE, 0); } });
    }

    /** Si notre methode repond vrai, celle de LWJGL n'est pas executee et rend la valeur donnee (-1 = rien a rendre). */
    private static MethodVisitor refuser(MethodVisitor v, final String classe, final String nom, final String args, final int rendu, final boolean cadres) {
        return entree(v, new Ajout() { public void ecrire(MethodVisitor x) {
            Label non = new Label();
            String d = charger(x, args);
            appel(x, classe, nom, d + "Z");
            x.visitJumpInsn(IFEQ, non);
            if (rendu < 0) x.visitInsn(RETURN); else { x.visitInsn(rendu); x.visitInsn(IRETURN); }
            x.visitLabel(non);
            if (cadres) x.visitFrame(F_SAME, 0, null, 0, null);
            x.visitInsn(NOP);
        } });
    }

    /** La valeur rendue passe par notre methode, suivie des variables indiquees (instruction, numero). */
    private static MethodVisitor resultat(MethodVisitor v, final String classe, final String nom, final String desc, final int... variables) {
        return sortie(v, new Ajout() { public void ecrire(MethodVisitor x) {
            for (int i = 0; i < variables.length; i += 2) x.visitVarInsn(variables[i], variables[i + 1]);
            appel(x, classe, nom, desc); } });
    }
}
