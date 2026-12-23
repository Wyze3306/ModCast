package passerelle.bedrock;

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
import passerelle.Acces;
import passerelle.JeuJava;
import passerelle.Journal;
import passerelle.Minuteur;
import passerelle.Options;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Un joueur Bedrock (PC, telephone ou console) assis devant l'ecran, manette du jeu Java en main. */
final class Joueur implements BedrockPacketHandler {
    private static final long MOI = 1;
    private static final Vector3i PIEDS = Vector3i.from(8, 100, 40);

    record Camera(String getIdentifier, int getRuntimeId) implements NamedDefinition {}
    static final List<Camera> CAMERAS = List.of(new Camera("minecraft:first_person", 0), new Camera("minecraft:free", 1));

    private final BedrockServerSession session;
    private final JeuJava jeu;
    private final Acces acces;
    private final Options options;
    private final Peintre peintre;
    private final Commandes commandes;
    final Fiches fiches = new Fiches(this);
    private volatile boolean dedans, installe;
    private int protocole;
    private String nom = "?", xuid = "";

    Joueur(BedrockServerSession s, JeuJava jeu, Acces acces, Options o) {
        session = s; this.jeu = jeu; this.acces = acces; options = o;
        peintre = new Peintre(this, jeu, o);
        commandes = new Commandes(jeu, this);
    }

    void envoyer(BedrockPacket p) { session.sendPacket(p); }

    @Override public PacketSignal handlePacket(BedrockPacket p) {
        if (options.journalPaquets() && !(p instanceof PlayerAuthInputPacket) && !(p instanceof NetworkStackLatencyPacket)
            && !(p instanceof LoginPacket) && !(p instanceof MapInfoRequestPacket)) {
            String t = p.toString();
            Journal.info("<- " + t.substring(0, Math.min(400, t.length())));
        }
        try { p.handle(this); } catch (Throwable t) { Journal.erreur("paquet " + p.getPacketType(), t); }
        return PacketSignal.HANDLED;
    }

    @Override public void onDisconnect(CharSequence raison) {
        Journal.info(nom + " est parti : " + raison);
        if (!dedans) return;
        dedans = false;
        peintre.fermer();
        jeu.toutRelacher();
        jeu.part();
    }

    @Override public PacketSignal handle(RequestNetworkSettingsPacket p) {
        protocole = p.getProtocolVersion();
        BedrockCodec c = ServeurBedrock.codec(protocole);
        Journal.info("Bedrock se connecte, protocole " + protocole + (c == null ? " (non gere)" : " = " + c.getMinecraftVersion()));
        if (c == null) {
            session.setCodec(ServeurBedrock.VERSIONS.getLast());
            session.disconnect("Version de Minecraft non prise en charge par Passerelle");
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
            if (!v.signed()) { session.disconnect("Connecte-toi a ton compte Xbox"); return PacketSignal.HANDLED; }
            var id = v.identityClaims();
            if (EncryptionUtils.verifyClientData(p.getClientJwt(), id.parsedIdentityPublicKey()) == null) throw new IllegalStateException("signature");
            nom = id.extraData.displayName;
            xuid = id.extraData.xuid;
        } catch (Exception e) {
            Journal.erreur("connexion refusee", e);
            session.disconnect("Connexion refusee");
            return PacketSignal.HANDLED;
        }
        Journal.info(nom + " arrive");
        var s = new PlayStatusPacket();
        s.setStatus(PlayStatusPacket.Status.LOGIN_SUCCESS);
        envoyer(s);
        var i = new ResourcePacksInfoPacket();
        i.setWorldTemplateId(new UUID(0, 0));
        i.setWorldTemplateVersion("");
        // Les reflets et la brume de Vibrant Visuals changeraient les couleurs du jeu Java
        i.setVibrantVisualsForceDisabled(true);
        envoyer(i);
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(ResourcePackClientResponsePacket p) {
        switch (p.getStatus()) {
            case HAVE_ALL_PACKS -> {
                var s = new ResourcePackStackPacket();
                s.setGameVersion("*");
                envoyer(s);
            }
            case COMPLETED -> entrer();
            default -> { }
        }
        return PacketSignal.HANDLED;
    }

    private void entrer() {
        var aide = session.getPeer().getCodecHelper();
        var objets = Registres.objets(protocole);
        aide.setItemDefinitions(objets.registre());
        aide.setBlockDefinitions(Registres.BLOCS);
        var cams = SimpleDefinitionRegistry.<NamedDefinition>builder();
        CAMERAS.forEach(cams::add);
        aide.setCameraPresetDefinitions(cams.build());

        var g = new JigsawStructureDataPacket();
        g.setJigsawStructureDataTag(NbtMap.fromMap(Map.of("processors", NbtList.EMPTY, "template_pools", NbtList.EMPTY,
            "jigsaws", NbtList.EMPTY, "structure_sets", NbtList.EMPTY)));
        envoyer(g);
        var f = new VoxelShapesPacket();
        f.setNameMap(new HashMap<>());
        f.setShapes(new ArrayList<>());
        envoyer(f);
        envoyer(debut());
        var o = new ItemComponentPacket();
        o.getItems().addAll(objets.liste());
        envoyer(o);

        var r = new ChunkRadiusUpdatedPacket();
        r.setRadius(8);
        envoyer(r);
        var n = new NetworkChunkPublisherUpdatePacket();
        n.setPosition(PIEDS);
        n.setRadius(128);
        envoyer(n);
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 5; z++) envoyer(vide(x, z));

        var b = new BiomeDefinitionListPacket();
        b.setBiomes(new BiomeDefinitions(new HashMap<>()));
        envoyer(b);
        var e = new AvailableEntityIdentifiersPacket();
        e.setIdentifiers(Registres.ENTITES);
        envoyer(e);
        var c = new CameraPresetsPacket();
        CAMERAS.forEach(x -> c.getPresets().add(CameraPreset.builder().identifier(x.getIdentifier()).build()));
        envoyer(c);
        envoyer(new CreativeContentPacket());
        var s = new PlayStatusPacket();
        s.setStatus(PlayStatusPacket.Status.PLAYER_SPAWN);
        envoyer(s);
    }

    private StartGamePacket debut() {
        var p = new StartGamePacket();
        p.setUniqueEntityId(MOI); p.setRuntimeEntityId(MOI);
        p.setPlayerGameType(GameType.SURVIVAL); p.setLevelGameType(GameType.SURVIVAL);
        p.setPlayerPosition(Vector3f.from(PIEDS.getX() + 0.5, PIEDS.getY() + 1.62, PIEDS.getZ() + 0.5));
        p.setRotation(Vector2f.from(0, 180));
        p.setSeed(-1); p.setDimensionId(0); p.setGeneratorId(1); p.setDifficulty(0);
        p.setDefaultSpawn(PIEDS);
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
        p.setLevelId("passerelle"); p.setLevelName("Passerelle");
        p.setPremiumWorldTemplateId("00000000-0000-0000-0000-000000000000");
        p.setMultiplayerCorrelationId(""); p.setVanillaVersion("*"); p.setServerEngine("Passerelle");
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

    private static LevelChunkPacket vide(int x, int z) {
        // 24 sections de biomes : la premiere dit "tout en biome 0", les suivantes "pareil qu'avant"
        byte[] d = new byte[2 + 23 + 1];
        d[0] = 1; d[1] = 0;
        Arrays.fill(d, 2, 25, (byte) 0xFF);
        var c = new LevelChunkPacket();
        c.setChunkX(x); c.setChunkZ(z);
        c.setSubChunksLength(0);
        c.setData(Unpooled.wrappedBuffer(d));
        return c;
    }

    void bloc(Vector3i p, BlockDefinition d) {
        var u = new UpdateBlockPacket();
        u.setBlockPosition(p); u.setDefinition(d); u.setDataLayer(0);
        u.getFlags().add(UpdateBlockPacket.Flag.NETWORK);
        u.getFlags().add(UpdateBlockPacket.Flag.PRIORITY);
        envoyer(u);
    }

    @Override public PacketSignal handle(RequestChunkRadiusPacket p) {
        var r = new ChunkRadiusUpdatedPacket();
        r.setRadius(8);
        envoyer(r);
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(SetLocalPlayerAsInitializedPacket p) {
        if (installe) return PacketSignal.HANDLED;
        installe = true;
        Journal.info(nom + " est entre");
        var t = new SetTimePacket();
        t.setTime(6000);
        envoyer(t);
        // Une cage : le corps ne bouge pas, et il y a toujours un bloc a viser, ce qui rend les clics lisibles
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = -1; y <= 2; y++)
            if (x != 0 || z != 0 || y < 0 || y > 1) bloc(PIEDS.add(x, y, z), Registres.CAGE);
        var h = new SetHudPacket();
        h.getElements().addAll(Arrays.asList(HudElement.values()));
        h.getElements().remove(HudElement.TOUCH_CONTROLS);
        h.setVisibility(HudVisibility.HIDE);
        envoyer(h);
        if (acces.bedrockConnu(xuid)) commencer();
        else Minuteur.dans(1200, () -> demanderCode("Écris le code affiché dans Passerelle, sur le PC où tourne Minecraft Java."));
        return PacketSignal.HANDLED;
    }

    private void commencer() {
        commandes.entrer();
        dedans = true;
        jeu.arrive();
        peintre.poser();
    }

    private void demanderCode(String texte) {
        if (dedans || !session.isConnected()) return;
        fiches.question("Passerelle", texte, "Code à 6 chiffres", "123456", r -> {
            // Ferme sans repondre, ou le jeu Bedrock etait encore occupe : on repose la question
            if (r == null) { Minuteur.dans(1500, () -> demanderCode(texte)); return; }
            if (acces.essayer(xuid, r)) { acces.retenirBedrock(xuid); commencer(); }
            else demanderCode("Ce code n'est pas le bon. Regarde celui affiché dans Passerelle, sur le PC.");
        });
    }

    @Override public PacketSignal handle(ModalFormResponsePacket p) { fiches.reponse(p); return PacketSignal.HANDLED; }

    void regarder(float tangage, float lacet) {
        var m = new MovePlayerPacket();
        m.setRuntimeEntityId(MOI);
        m.setPosition(Vector3f.from(PIEDS.getX() + 0.5, PIEDS.getY() + 1.62, PIEDS.getZ() + 0.5));
        m.setRotation(Vector3f.from(tangage, lacet, lacet));
        m.setMode(MovePlayerPacket.Mode.TELEPORT);
        m.setTeleportationCause(MovePlayerPacket.TeleportationCause.UNKNOWN);
        m.setOnGround(true);
        envoyer(m);
    }

    @Override public PacketSignal handle(NetworkStackLatencyPacket p) {
        if (dedans) peintre.recu();
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(MapInfoRequestPacket p) {
        peintre.redemande(p.getUniqueMapId());
        return PacketSignal.HANDLED;
    }

    @Override public PacketSignal handle(PlayerAuthInputPacket p) { if (dedans) commandes.entree(p); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(InventoryTransactionPacket p) { if (dedans) commandes.objet(p); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(InteractPacket p) { if (dedans && p.getAction() == InteractPacket.Action.OPEN_INVENTORY) commandes.inventaire(); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(MobEquipmentPacket p) { if (dedans) commandes.barre(p.getHotbarSlot()); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(TextPacket p) { if (dedans) commandes.texte(p.getMessage()); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(CommandRequestPacket p) { if (dedans) commandes.texte(p.getCommand()); return PacketSignal.HANDLED; }
    @Override public PacketSignal handle(ItemStackRequestPacket p) { if (dedans) commandes.jeter(p); return PacketSignal.HANDLED; }

    int protocole() { return protocole; }
}
