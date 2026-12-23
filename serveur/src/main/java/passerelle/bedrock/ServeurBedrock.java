package passerelle.bedrock;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.handler.codec.MessageToMessageCodec;
import org.cloudburstmc.netty.channel.nethernet.NetherNetChannelFactory;
import org.cloudburstmc.netty.channel.nethernet.signaling.NetherNetDiscoverySignaling;
import org.cloudburstmc.netty.channel.nethernet.signaling.NetherNetHTTPServerSignaling;
import org.cloudburstmc.netty.channel.nethernet.signaling.PongData;
import org.cloudburstmc.netty.util.nethernet.NetherNetLogging;
import org.cloudburstmc.netty.util.nethernet.OperatorIdentity;
import org.cloudburstmc.netty.util.nethernet.TokenTrust;
import org.cloudburstmc.protocol.bedrock.BedrockPeer;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.v2168.Bedrock_v2168_hotfix4;
import org.cloudburstmc.protocol.bedrock.codec.v2169.Bedrock_v2169;
import org.cloudburstmc.protocol.bedrock.codec.v2193.Bedrock_v2193;
import org.cloudburstmc.protocol.bedrock.codec.v2225.Bedrock_v2225;
import org.cloudburstmc.protocol.bedrock.codec.v2259.Bedrock_v2259;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.NoopCompression;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.SimpleCompressionStrategy;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec_v3;
import org.cloudburstmc.protocol.bedrock.netty.initializer.BedrockServerInitializer;
import passerelle.Acces;
import passerelle.JeuJava;
import passerelle.Journal;
import passerelle.Options;
import tel.schich.libdatachannel.LibDataChannelArchDetect;

import javax.crypto.SecretKey;
import java.net.InetSocketAddress;
import java.util.List;

public final class ServeurBedrock {
    static final List<BedrockCodec> VERSIONS = List.of(Bedrock_v2168_hotfix4.CODEC, Bedrock_v2169.CODEC, Bedrock_v2193.CODEC, Bedrock_v2225.CODEC, Bedrock_v2259.CODEC);
    /** Minecraft Preview, en avance d'une version : memes paquets que la 26.70 pour ce que nous envoyons. */
    private static final BedrockCodec PREVIEW = Bedrock_v2259.CODEC.toBuilder().protocolVersion(2272).minecraftVersion("1.27.0").build();
    /** Port ou les jeux Bedrock cherchent les parties du reseau local. */
    private static final int PORT_LAN = 7551;

    private final JeuJava jeu;
    private final Acces acces;
    private final Options options;

    public ServeurBedrock(JeuJava jeu, Acces acces, Options options) { this.jeu = jeu; this.acces = acces; this.options = options; }

    static BedrockCodec codec(int protocole) {
        if (protocole == PREVIEW.getProtocolVersion()) return PREVIEW;
        return VERSIONS.stream().filter(c -> c.getProtocolVersion() == protocole).findFirst().orElse(null);
    }

    private PongData annonce() {
        BedrockCodec c = Boolean.getBoolean("passerelle.preview") ? PREVIEW : VERSIONS.getLast();
        return new PongData.Builder().setServerName("Passerelle").setLevelName("Minecraft Java avec mods")
            .setProtocol(c.getProtocolVersion()).setVersion(c.getMinecraftVersion()).setPlayerCount(0).setMaxPlayerCount(1).build();
    }

    public void demarrer() throws Exception {
        LibDataChannelArchDetect.initialize();
        NetherNetLogging.setNativeLogLevel("WARN");
        var identite = OperatorIdentity.fromPemOrCreate(options.donnees().resolve("identite.pem").toFile(), "Passerelle");
        var groupe = new NioEventLoopGroup(2, Thread.ofPlatform().daemon().name("bedrock-", 0).factory());

        var http = new NetherNetHTTPServerSignaling.Builder().setIdentity(identite).setIceOnLocalPort(true)
            .setTokenTrust(TokenTrust.MINECRAFT_AUTH).setMotdProvider((h, a, c) -> annonce()).build();
        new ServerBootstrap().group(groupe).channelFactory(NetherNetChannelFactory.server(http)).childHandler(new Accueil())
            .bind(new InetSocketAddress("0.0.0.0", options.portBedrock())).sync();
        Journal.info("Bedrock : port " + options.portBedrock() + " pret");

        try {
            var lan = new NetherNetDiscoverySignaling();
            lan.setServerIdentity(identite);
            lan.setTokenTrust(TokenTrust.MINECRAFT_AUTH);
            lan.setMotdProvider((h, a, c) -> annonce());
            new ServerBootstrap().group(groupe).channelFactory(NetherNetChannelFactory.server(lan)).childHandler(new Accueil())
                .bind(new InetSocketAddress("0.0.0.0", PORT_LAN)).sync();
            Journal.info("Bedrock : visible sur le reseau local (consoles, telephones)");
        } catch (Exception e) {
            // Minecraft ouvert sur ce PC occupe parfois ce port : l'ajout par adresse marche toujours
            Journal.info("Bedrock : annonce sur le reseau local impossible, port " + PORT_LAN + " pris (" + e.getMessage() + ")");
        }
    }

    private final class Accueil extends BedrockServerInitializer {
        @Override protected void preInitChannel(Channel c) {
            c.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.CLIENT_BOUND);
            c.pipeline().addLast("trames", new Trames())
                .addLast(CompressionCodec.NAME, new CompressionCodec(new SimpleCompressionStrategy(new NoopCompression()), false));
        }
        @Override protected void initPacketCodec(Channel c) { c.pipeline().addLast(BedrockPacketCodec.NAME, new BedrockPacketCodec_v3()); }
        @Override protected BedrockPeer createPeer(Channel c) { return new Pair(c, this::createSession); }
        @Override protected void initSession(BedrockServerSession s) { s.setPacketHandler(new Joueur(s, jeu, acces, options)); }
    }

    /** NetherNet chiffre deja tout (DTLS), et n'a pas de version RakNet. */
    private static final class Pair extends BedrockPeer {
        Pair(Channel c, org.cloudburstmc.protocol.bedrock.BedrockSessionFactory f) { super(c, f); }
        @Override public void enableEncryption(SecretKey k) { }
        @Override public int getRakVersion() { return 11; }
    }

    @ChannelHandler.Sharable
    private static final class Trames extends MessageToMessageCodec<ByteBuf, BedrockBatchWrapper> {
        @Override protected void encode(ChannelHandlerContext c, BedrockBatchWrapper m, List<Object> o) { o.add(m.getCompressed().retainedSlice()); }
        @Override protected void decode(ChannelHandlerContext c, ByteBuf m, List<Object> o) {
            if (m.isReadable()) o.add(BedrockBatchWrapper.newInstance(m.readRetainedSlice(m.readableBytes()), null));
        }
    }
}
