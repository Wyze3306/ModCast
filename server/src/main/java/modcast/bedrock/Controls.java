package modcast.bedrock;

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.action.DropAction;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.InventoryContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import modcast.JavaGame;
import modcast.Timers;
import modcast.Keys;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Turns what the Bedrock player does, on any device, into keyboard and mouse input for the Java game. In game
 * everything is direct. In a Java menu, looking around (or the stick) moves the mouse, jump = left click, use = right
 * click.
 */
final class Controls {
    private static final int LEFT = 0, SHIFT = 1, MENU_LEFT = 1000, MENU_RIGHT = 1001;
    private final JavaGame game;
    private final Player player;
    private final Keys keys;

    private float yaw, pitch;
    private boolean known, inGame, attacking, jump;
    private boolean forward, back, left, right, sprint, sneak;
    private float gameYaw = 180, gamePitch;
    private double cx, cy;
    private int hotbar;
    private long lastUse;
    private boolean using;
    private int resync;

    Controls(JavaGame j, Player o) { game = j; player = o; keys = new Keys(j); }

    void enter() {
        // A trident can be "held" without ammo: Bedrock then tells us when the button is released
        var d = Registries.items(player.protocol()).registry().getDefinition("minecraft:trident");
        List<ItemData> l = new ArrayList<>();
        for (int i = 0; i < 36; i++) l.add(i < 9 ? ItemData.builder().definition(d).count(1).tag(NbtMap.EMPTY).usingNetId(true).netId(i + 1).build() : ItemData.AIR);
        var c = new InventoryContentPacket();
        c.setContainerId(0);
        c.setContents(l);
        player.send(c);
    }

    void input(PlayerAuthInputPacket p) {
        Set<PlayerAuthInputData> f = p.getInputData();
        var im = game.image();
        boolean grabbed = im != null && im.mouseGrabbed();
        if (grabbed != inGame) switchMode(grabbed);

        float t = p.getRotation().getX(), l = p.getRotation().getY();
        if (resync > 0) { resync--; known = false; }
        if (known) {
            float dl = l - yaw, dt = t - pitch;
            if (dl > 180) dl -= 360;
            if (dl < -180) dl += 360;
            if (dl != 0 || dt != 0) turn(dl, dt);
        }
        yaw = l; pitch = t; known = true;

        var v = p.getRawMoveVector();
        if (inGame) {
            forward = set(forward, v.getY() > 0.35, keys.forward());
            back = set(back, v.getY() < -0.35, keys.back());
            left = set(left, v.getX() > 0.35, keys.left());
            right = set(right, v.getX() < -0.35, keys.right());
            sprint = set(sprint, f.contains(PlayerAuthInputData.SPRINT_DOWN) || f.contains(PlayerAuthInputData.SPRINTING), keys.sprint());
        } else if (v.getX() != 0 || v.getY() != 0) moveCursor(-v.getX() * game.width() / 45.0, -v.getY() * game.width() / 45.0);

        boolean s = f.contains(PlayerAuthInputData.JUMP_CURRENT_RAW) || f.contains(PlayerAuthInputData.JUMP_DOWN);
        if (s != jump) {
            jump = s;
            if (inGame) keys.press(keys.jump(), s, 0); else game.button(LEFT, s, sneak ? SHIFT : 0);
        }
        boolean a = f.contains(PlayerAuthInputData.SNEAK_CURRENT_RAW) || f.contains(PlayerAuthInputData.SNEAK_DOWN) || f.contains(PlayerAuthInputData.SNEAKING);
        sneak = set(sneak, a, keys.sneak());

        for (var b : p.getPlayerActions()) switch (b.getAction()) {
            case START_BREAK, CONTINUE_BREAK, BLOCK_CONTINUE_DESTROY -> attack(true);
            case ABORT_BREAK, STOP_BREAK -> attack(false);
            default -> { }
        }
        if (f.contains(PlayerAuthInputData.MISSED_SWING) && !attacking) game.click(LEFT);
        if (p.getItemUseTransaction() != null || f.contains(PlayerAuthInputData.START_USING_ITEM)) use();
        if (p.getItemStackRequest() != null && p.getItemStackRequest().getActions().length > 0 && p.getItemStackRequest().getActions()[0] instanceof DropAction) dropItem();
        if (using && System.currentTimeMillis() - lastUse > 350 && !held) releaseUse();
    }

    private boolean held;

    float yaw() { return yaw; }
    float pitch() { return pitch; }

    private boolean set(boolean state, boolean wanted, int key) {
        if (state != wanted) keys.press(key, wanted, 0);
        return wanted;
    }

    private void turn(float dl, float dt) {
        if (inGame) {
            // Look angle in degrees to mouse pixels: 0.15 degree per pixel at default sensitivity
            double k = 1 / (0.15 * keys.mouseGain());
            game.look(dl * k / 2, dt * k / 2);
            // Bedrock talks 20 times per second: sending half of the movement 25 ms later makes looking around smoother
            Timers.after(25, () -> game.look(dl * k / 2, dt * k / 2));
        } else moveCursor(dl * game.width() / 60.0, dt * game.width() / 60.0);
    }

    private void moveCursor(double dx, double dy) {
        cx = Math.max(0, Math.min(game.width() - 1, cx + dx));
        cy = Math.max(0, Math.min(game.height() - 1, cy + dy));
        game.cursor(cx, cy);
    }

    /** A Java menu has just opened or closed. */
    private void switchMode(boolean toGame) {
        inGame = toGame;
        game.releaseAll();
        forward = back = left = right = sprint = sneak = attacking = jump = using = held = false;
        if (toGame) player.look(gamePitch, gameYaw);
        else {
            // Look reset to the horizon, otherwise the mouse would get stuck when the player was staring at the ground
            gamePitch = pitch; gameYaw = yaw;
            cx = game.width() / 2.0; cy = game.height() / 2.0;
            player.look(0, yaw);
        }
        resync = 6;
    }

    private void attack(boolean b) {
        if (attacking == b) return;
        attacking = b;
        keys.press(inGame ? keys.attack() : MENU_LEFT, b, sneak ? SHIFT : 0);
    }

    private void use() {
        lastUse = System.currentTimeMillis();
        if (using) return;
        using = true;
        keys.press(inGame ? keys.use() : MENU_RIGHT, true, sneak ? SHIFT : 0);
    }

    private void releaseUse() { using = false; held = false; keys.press(inGame ? keys.use() : MENU_RIGHT, false, 0); }

    void item(InventoryTransactionPacket p) {
        if (p.getTransactionType() == InventoryTransactionType.ITEM_USE) { if (p.getActionType() != 2) { if (p.getActionType() == 1) held = true; use(); } }
        else if (p.getTransactionType() == InventoryTransactionType.ITEM_RELEASE) releaseUse();
        else if (p.getTransactionType() == InventoryTransactionType.NORMAL && !p.getActions().isEmpty()) dropItem();
    }

    void drop(ItemStackRequestPacket p) {
        for (var r : p.getRequests()) for (var a : r.getActions()) if (a instanceof DropAction) { dropItem(); return; }
    }

    private void dropItem() {
        if (inGame) game.tap(keys.drop()); else game.tap(Keys.ESCAPE);
        enter();
    }

    void inventory() {
        if (sneak) { game.releaseAll(); sneak = false; menu(); return; }
        game.tap(inGame ? keys.inventory() : Keys.ESCAPE);
    }

    /** Sneak + inventory: everything a gamepad or a touch screen does not have. */
    private void menu() {
        player.forms.buttons("ModCast", "", List.of("Mod keys", "All keys", "Type text", "Pause (Escape)", "Enter", "Change View", "Debug info (F3)"), n -> {
            switch (n) {
                case 0 -> keys("Mods");
                case 1 -> keys("");
                case 2 -> player.forms.ask("Type", "The text goes wherever you are typing in the Java game.", "Text", "", t -> { if (t != null) game.type(t); });
                case 3 -> game.tap(Keys.ESCAPE);
                case 4 -> game.tap(Keys.ENTER);
                case 5 -> game.tap(keys.base().get("view"));
                case 6 -> game.tap(292);
                default -> { }
            }
        });
    }

    private void keys(String group) {
        var l = keys.all().stream().filter(t -> group.isEmpty() || t.group().equals(group)).toList();
        player.forms.buttons("Keys", l.isEmpty() ? "No mod keys yet." : "Choose what to do.", l.stream().map(Keys.Key::name).toList(),
            n -> { if (n >= 0 && n < l.size()) keys.tap(l.get(n)); });
    }

    void hotbar(int n) {
        if (n == hotbar || n < 0 || n > 8) return;
        int d = n - hotbar;
        if (d > 4) d -= 9;
        if (d < -4) d += 9;
        hotbar = n;
        if (inGame) game.tap(keys.hotbar(n)); else game.wheel(-d);
    }

    void text(String t) {
        if (t == null || t.isEmpty()) return;
        if (!inGame) { game.type(t); return; }
        game.tap(keys.chat());
        Timers.after(200, () -> { game.type(t); Timers.after(100, () -> game.tap(Keys.ENTER)); });
    }
}
