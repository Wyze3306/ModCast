package modcast.bedrock;

import io.netty.buffer.Unpooled;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.data.*;
import org.cloudburstmc.protocol.bedrock.data.biome.BiomeDefinitions;
import org.cloudburstmc.protocol.bedrock.data.camera.*;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.SimpleCompressionStrategy;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.ZlibCompression;
import org.cloudburstmc.protocol.bedrock.packet.*;
import org.cloudburstmc.protocol.bedrock.util.EncryptionUtils;
import org.cloudburstmc.protocol.common.NamedDefinition;
import org.cloudburstmc.protocol.common.PacketSignal;
import org.cloudburstmc.protocol.common.SimpleDefinitionRegistry;
import org.cloudburstmc.protocol.common.util.OptionalBoolean;
import org.cloudburstmc.protocol.common.util.Zlib;
import modcast.Access;
import modcast.JavaGame;
import modcast.Log;
import modcast.Timers;
import modcast.Options;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A Bedrock player (PC, phone or console) sitting in front of the screen and controlling the Java game. */
final class Player implements BedrockPacketHandler {
    private static final long SELF = 1;
    private static final Vector3i FEET = Vector3i.from(8, 100, 40);

    record Camera(String getIdentifier, int getRuntimeId) implements NamedDefinition {}
    static final List<Camera> CAMERAS = List.of(new Camera("minecraft:first_person", 0), new Camera("minecraft:free", 1));
    private static final int PART = 1 << 17;

    private final BedrockServerSession session;
    private final JavaGame game;
    private final Access access;
    private final Options options;
    private final Painter painter;
    private final Sounds sounds;
    private final Speaker speaker = new Speaker(this);
    private SoundPack pack;
    private final Controls controls;
    final Forms forms = new Forms(this);
    private volatile boolean inside, installed;
    private int protocol;
    private String name = "?", xuid = "";

    Player(BedrockServerSession s, JavaGame game, Access access, Options o, Sounds sounds) {
        session = s; this.game = game; this.access = access; options = o; this.sounds = sounds;
        painter = new Painter(this, game, o);
        controls = new Controls(game, this);
    }

    void send(BedrockPacket p) { session.sendPacket(p); }

    @Override public PacketSignal handlePacket(BedrockPacket p) {
        if (options.packetLog() && !(p instanceof PlayerAuthInputPacket) && !(p instanceof NetworkStackLatencyPacket)
            && !(p instanceof LoginPacket) && !(p instanceof MapInfoRequestPacket)) {
            String t = p.toString();
            Log.info("<- " + t.substring(0, Math.min(400, t.length())));
        }
        try { p.handle(this); } catch (Throwable t) { Log.error("packet " + p.getPacketType(), t); }
        return PacketSignal.HANDLED;
    }

    @Override public void onDisconnect(CharSequence reason) {
        Log.info(name + " left: " + reason);
        if (!inside) return;
        inside = false;
        painter.close();
        if (game.soundListeners.remove(speaker)) game.listen();
        game.releaseAll();
        game.leave();
    }

    @Override public PacketSignal handle(RequestNetworkSettingsPacket p) {
        protocol = p.getProtocolVersion();
        BedrockCodec c = BedrockServer.codec(protocol);
        Log.info("Bedrock connecting, protocol " + protocol + (c == null ? " (not supported)" : " = " + c.getMinecraftVersion()));
        if (c == null) {
            session.setCodec(BedrockServer.VERSIONS.getLast());
            session.disconnect("ModCast does not support this version of Minecraft");
            return PacketSignal.HANDLED;
        }
        session.setCodec(c);
        var r = new NetworkSettingsPacket();
        r.setCompressionAlgorithm(PacketCompressionAlgorithm.ZLIB);
        r.setCompressionThreshold(512);
        session.sendPacketImmediately(r);
        var z = new ZlibCompression(Zlib.RAW);
        z.setLevel(1);
        session.getPeer().setCompression(new SimpleCompressionStrategy(z));
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(LoginPacket p) {
        try {
            var v = EncryptionUtils.validatePayload(p.getAuthPayload());
            if (!v.signed()) { session.disconnect("Sign in to your Xbox account"); return PacketSignal.HANDLED; }
            var id = v.identityClaims();
            if (EncryptionUtils.verifyClientData(p.getClientJwt(), id.parsedIdentityPublicKey()) == null) throw new IllegalStateException("signature");
            name = id.extraData.displayName;
            xuid = id.extraData.xuid;
        } catch (Exception e) {
            Log.error("connection refused", e);
            session.disconnect("Connection refused");
            return PacketSignal.HANDLED;
        }
        Log.info(name + " is joining");
        var s = new PlayStatusPacket();
        s.setStatus(PlayStatusPacket.Status.LOGIN_SUCCESS);
        send(s);
        offerPacks(sameComputer() ? 0 : 20);
        return PacketSignal.HANDLED;
    }

    /** On the PC that runs the game, its sound is already in the room: sending it again would be an echo. */
    private boolean sameComputer() {
        try {
            return session.getSocketAddress() instanceof InetSocketAddress a && a.getAddress() != null
                && (a.getAddress().isLoopbackAddress() || NetworkInterface.getByInetAddress(a.getAddress()) != null);
        } catch (SocketException e) { return false; }
    }

    /** Sounds are optional: if they are not ready after a few seconds, the player comes in without them. */
    private void offerPacks(int tries) {
        if (tries > 0 && sounds.pack() == null && sounds.busy()) { Timers.after(500, () -> offerPacks(tries - 1)); return; }
        pack = tries > 0 ? sounds.pack() : null;
        var i = new ResourcePacksInfoPacket();
        i.setWorldTemplateId(new UUID(0, 0));
        i.setWorldTemplateVersion("");
        // The reflections and haze of Vibrant Visuals would change the colours of the Java game
        i.setVibrantVisualsForceDisabled(true);
        if (pack != null) i.getResourcePackInfos().add(new ResourcePacksInfoPacket.Entry(pack.id, SoundPack.VERSION, pack.size, "", "", pack.id.toString(), false, false, false, ""));
        send(i);
    }

    @Override public PacketSignal handle(ResourcePackChunkRequestPacket p) {
        if (pack == null || !pack.id.equals(p.getPackId())) return PacketSignal.HANDLED;
        try {
            var d = new ResourcePackChunkDataPacket();
            d.setPackId(pack.id); d.setPackVersion(SoundPack.VERSION);
            d.setChunkIndex(p.getChunkIndex());
            d.setProgress((long) p.getChunkIndex() * PART);
            d.setData(Unpooled.wrappedBuffer(pack.part(p.getChunkIndex(), PART)));
            send(d);
        } catch (IOException e) { Log.error("sounds", e); }
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(ResourcePackClientResponsePacket p) {
        switch (p.getStatus()) {
            case SEND_PACKS -> {
                if (pack == null || p.getPackIds().stream().noneMatch(x -> x.startsWith(pack.id.toString()))) break;
                Log.info(name + " receives the sounds of the game, " + (pack.size >> 20) + " MB");
                var d = new ResourcePackDataInfoPacket();
                d.setPackId(pack.id); d.setPackVersion(SoundPack.VERSION);
                d.setMaxChunkSize(PART);
                d.setChunkCount((pack.size + PART - 1) / PART);
                d.setCompressedPackSize(pack.size);
                d.setHash(pack.sha256);
                d.setType(ResourcePackType.RESOURCES);
                send(d);
            }
            case HAVE_ALL_PACKS -> {
                var s = new ResourcePackStackPacket();
                if (pack != null) s.getResourcePacks().add(new ResourcePackStackPacket.Entry(pack.id.toString(), SoundPack.VERSION, ""));
                s.setGameVersion("*");
                send(s);
            }
            case COMPLETED -> enter();
            default -> { }
        }
        return PacketSignal.HANDLED;
    }

    private void enter() {
        var helper = session.getPeer().getCodecHelper();
        var items = Registries.items(protocol);
        helper.setItemDefinitions(items.registry());
        helper.setBlockDefinitions(Registries.BLOCKS);
        var cams = SimpleDefinitionRegistry.<NamedDefinition>builder();
        CAMERAS.forEach(cams::add);
        helper.setCameraPresetDefinitions(cams.build());

        var g = new JigsawStructureDataPacket();
        g.setJigsawStructureDataTag(NbtMap.fromMap(Map.of("processors", NbtList.EMPTY, "template_pools", NbtList.EMPTY,
            "jigsaws", NbtList.EMPTY, "structure_sets", NbtList.EMPTY)));
        send(g);
        var f = new VoxelShapesPacket();
        f.setNameMap(new HashMap<>());
        f.setShapes(new ArrayList<>());
        send(f);
        send(startGame());
        var o = new ItemComponentPacket();
        o.getItems().addAll(items.list());
        send(o);

        var r = new ChunkRadiusUpdatedPacket();
        r.setRadius(8);
        send(r);
        var n = new NetworkChunkPublisherUpdatePacket();
        n.setPosition(FEET);
        n.setRadius(128);
        send(n);
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 5; z++) send(empty(x, z));

        var b = new BiomeDefinitionListPacket();
        b.setBiomes(new BiomeDefinitions(new HashMap<>()));
        send(b);
        var e = new AvailableEntityIdentifiersPacket();
        e.setIdentifiers(Registries.ENTITIES);
        send(e);
        var c = new CameraPresetsPacket();
        CAMERAS.forEach(x -> {
            var preset = CameraPreset.builder().identifier(x.getIdentifier()).build();
            // The ears stay on the player, who turns; the camera never moves
            if (x.getRuntimeId() == 1) preset.setListener(CameraAudioListener.PLAYER);
            c.getPresets().add(preset);
        });
        send(c);
        send(new CreativeContentPacket());
        var s = new PlayStatusPacket();
        s.setStatus(PlayStatusPacket.Status.PLAYER_SPAWN);
        send(s);
    }

    private StartGamePacket startGame() {
        var p = new StartGamePacket();
        p.setUniqueEntityId(SELF); p.setRuntimeEntityId(SELF);
        p.setPlayerGameType(GameType.SURVIVAL); p.setLevelGameType(GameType.SURVIVAL);
        p.setPlayerPosition(Vector3f.from(FEET.getX() + 0.5, FEET.getY() + 1.62, FEET.getZ() + 0.5));
        p.setRotation(Vector2f.from(0, 180));
        p.setSeed(-1); p.setDimensionId(0); p.setGeneratorId(1); p.setDifficulty(0);
        p.setDefaultSpawn(FEET);
        p.setAchievementsDisabled(true);
        p.setCurrentTick(0);
        p.setDayCycleStopTime(6000);
        p.setMultiplayerGame(true); p.setBroadcastingToLan(true);
        p.setPlatformBroadcastMode(GamePublishSetting.PUBLIC); p.setXblBroadcastMode(GamePublishSetting.PUBLIC);
        p.setCommandsEnabled(true);
        p.setTrustingPlayers(true);
        p.setDefaultPlayerPermission(PlayerPermission.MEMBER);
        p.setServerChunkTickRange(4);
        p.setSpawnBiomeType(SpawnBiomeType.DEFAULT); p.setCustomBiomeName(""); p.setEducationProductionId("");
        p.setForceExperimentalGameplay(OptionalBoolean.empty());
        p.setLevelId("modcast"); p.setLevelName("ModCast");
        p.setPremiumWorldTemplateId("00000000-0000-0000-0000-000000000000");
        p.setMultiplayerCorrelationId(""); p.setVanillaVersion("*"); p.setServerEngine("ModCast");
        p.setInventoriesServerAuthoritative(true); p.setServerAuthoritativeBlockBreaking(true);
        p.setBlockNetworkIdsHashed(true);
        p.setPlayerPropertyData(NbtMap.EMPTY); p.setWorldTemplateId(new UUID(0, 0));
        p.setChatRestrictionLevel(ChatRestrictionLevel.NONE);
        p.setServerId(""); p.setWorldId(""); p.setScenarioId(""); p.setOwnerId("");
        p.getGamerules().add(new GameRuleData<>("dodaylightcycle", false));
        p.getGamerules().add(new GameRuleData<>("doimmediaterespawn", true));
        p.getGamerules().add(new GameRuleData<>("showcoordinates", false));
        return p;
    }

    private static LevelChunkPacket empty(int x, int z) {
        // 24 biome sections: the first one says "everything is biome 0", the others "same as before"
        byte[] d = new byte[2 + 23 + 1];
        d[0] = 1; d[1] = 0;
        Arrays.fill(d, 2, 25, (byte) 0xFF);
        var c = new LevelChunkPacket();
        c.setChunkX(x); c.setChunkZ(z);
        c.setSubChunksLength(0);
        c.setData(Unpooled.wrappedBuffer(d));
        return c;
    }

    void block(Vector3i p, BlockDefinition d) {
        var u = new UpdateBlockPacket();
        u.setBlockPosition(p); u.setDefinition(d); u.setDataLayer(0);
        u.getFlags().add(UpdateBlockPacket.Flag.NETWORK);
        u.getFlags().add(UpdateBlockPacket.Flag.PRIORITY);
        send(u);
    }

    @Override public PacketSignal handle(RequestChunkRadiusPacket p) {
        var r = new ChunkRadiusUpdatedPacket();
        r.setRadius(8);
        send(r);
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(SetLocalPlayerAsInitializedPacket p) {
        if (installed) return PacketSignal.HANDLED;
        installed = true;
        Log.info(name + " joined");
        var t = new SetTimePacket();
        t.setTime(6000);
        send(t);
        // A cage: the body cannot move, and there is always a block to aim at, which makes clicks readable
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = -1; y <= 2; y++)
            if (x != 0 || z != 0 || y < 0 || y > 1) block(FEET.add(x, y, z), Registries.CAGE);
        var h = new SetHudPacket();
        h.getElements().addAll(Arrays.asList(HudElement.values()));
        h.getElements().remove(HudElement.TOUCH_CONTROLS);
        h.setVisibility(HudVisibility.HIDE);
        send(h);
        if (access.bedrockKnown(xuid)) begin();
        else Timers.after(1200, () -> askCode("Type the code shown in ModCast, on the PC that runs Minecraft Java."));
        return PacketSignal.HANDLED;
    }

    private void begin() {
        controls.enter();
        inside = true;
        game.enter();
        painter.setUp();
        if (pack != null) { speaker.use(pack); game.soundListeners.add(speaker); game.listen(); }
    }

    private void askCode(String text) {
        if (inside || !session.isConnected()) return;
        forms.ask("ModCast", text, "6-digit code", "123456", r -> {
            // Closed without answering, or Bedrock was still busy: ask again
            if (r == null) { Timers.after(1500, () -> askCode(text)); return; }
            if (access.attempt(xuid, r)) { access.rememberBedrock(xuid); begin(); }
            else askCode("That is not the right code. Look at the one shown in ModCast, on the PC.");
        });
    }

    @Override public PacketSignal handle(ModalFormResponsePacket p) { forms.response(p); return PacketSignal.HANDLED; }

    void look(float pitch, float yaw) {
        var m = new MovePlayerPacket();
        m.setRuntimeEntityId(SELF);
        m.setPosition(Vector3f.from(FEET.getX() + 0.5, FEET.getY() + 1.62, FEET.getZ() + 0.5));
        m.setRotation(Vector3f.from(pitch, yaw, yaw));
        m.setMode(MovePlayerPacket.Mode.TELEPORT);
        m.setTeleportationCause(MovePlayerPacket.TeleportationCause.UNKNOWN);
        m.setOnGround(true);
        send(m);
    }

    @Override public PacketSignal handle(NetworkStackLatencyPacket p) {
        if (inside) painter.received();
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(MapInfoRequestPacket p) {
        painter.resend(p.getUniqueMapId());
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(PlayerAuthInputPacket p) { if (inside) controls.input(p); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(InventoryTransactionPacket p) { if (inside) controls.item(p); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(InteractPacket p) { if (inside && p.getAction() == InteractPacket.Action.OPEN_INVENTORY) controls.inventory(); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(MobEquipmentPacket p) { if (inside) controls.hotbar(p.getHotbarSlot()); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(TextPacket p) { if (inside) controls.text(p.getMessage()); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(CommandRequestPacket p) { if (inside) controls.text(p.getCommand()); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(ItemStackRequestPacket p) { if (inside) controls.drop(p); return PacketSignal.HANDLED; }

    int protocol() { return protocol; }

    /** A point around the head of the player, given from where they are looking. */
    Vector3f around(float right, float up, float forward) {
        double y = Math.toRadians(controls.yaw()), p = Math.toRadians(controls.pitch()), sy = Math.sin(y), cy = Math.cos(y), sp = Math.sin(p), cp = Math.cos(p);
        return Vector3f.from(FEET.getX() + 0.5 - right * cy - up * sy * sp - forward * sy * cp, FEET.getY() + 1.62 + up * cp - forward * sp,
            FEET.getZ() + 0.5 - right * sy + up * cy * sp + forward * cy * cp);
    }
}
