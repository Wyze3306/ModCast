package modcast.bedrock;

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
import modcast.Access;
import modcast.JavaGame;
import modcast.Log;
import modcast.Options;
import tel.schich.libdatachannel.LibDataChannelArchDetect;

import javax.crypto.SecretKey;
import java.net.InetSocketAddress;
import java.util.List;

public final class BedrockServer {
    static final List<BedrockCodec> VERSIONS = List.of(Bedrock_v2168_hotfix4.CODEC, Bedrock_v2169.CODEC, Bedrock_v2193.CODEC, Bedrock_v2225.CODEC, Bedrock_v2259.CODEC);
    /** Minecraft Preview, one version ahead: same packets as 26.70 for what we send. */
    private static final BedrockCodec PREVIEW = Bedrock_v2259.CODEC.toBuilder().protocolVersion(2272).minecraftVersion("1.27.0").build();
    /** Port where Bedrock games look for worlds on the local network. */
    private static final int LAN_PORT = 7551;

    private final JavaGame game;
    private final Access access;
    private final Options options;
    private final Sounds sounds;

    public BedrockServer(JavaGame game, Access access, Options options, Sounds sounds) { this.game = game; this.access = access; this.options = options; this.sounds = sounds; }

    static BedrockCodec codec(int protocol) {
        if (protocol == PREVIEW.getProtocolVersion()) return PREVIEW;
        return VERSIONS.stream().filter(c -> c.getProtocolVersion() == protocol).findFirst().orElse(null);
    }

    private PongData announcement() {
        BedrockCodec c = Boolean.getBoolean("modcast.preview") ? PREVIEW : VERSIONS.getLast();
        return new PongData.Builder().setServerName("ModCast").setLevelName("Modded Minecraft Java")
            .setProtocol(c.getProtocolVersion()).setVersion(c.getMinecraftVersion()).setPlayerCount(0).setMaxPlayerCount(1).build();
    }

    public void start() throws Exception {
        LibDataChannelArchDetect.initialize();
        NetherNetLogging.setNativeLogLevel("WARN");
        var identity = OperatorIdentity.fromPemOrCreate(options.data().resolve("identity.pem").toFile(), "ModCast");
        var group = new NioEventLoopGroup(2, Thread.ofPlatform().daemon().name("bedrock-", 0).factory());

        var http = new NetherNetHTTPServerSignaling.Builder().setIdentity(identity).setIceOnLocalPort(true)
            .setTokenTrust(TokenTrust.MINECRAFT_AUTH).setMotdProvider((h, a, c) -> announcement()).build();
        new ServerBootstrap().group(group).channelFactory(NetherNetChannelFactory.server(http)).childHandler(new Acceptor())
            .bind(new InetSocketAddress("0.0.0.0", options.bedrockPort())).sync();
        Log.info("Bedrock: port " + options.bedrockPort() + " ready");

        Thread.ofPlatform().daemon().name("lan").start(() -> {
            boolean told = false;
            while (true) {
                try {
                    var lan = new NetherNetDiscoverySignaling();
                    lan.setServerIdentity(identity);
                    lan.setTokenTrust(TokenTrust.MINECRAFT_AUTH);
                    lan.setMotdProvider((h, a, c) -> announcement());
                    new ServerBootstrap().group(group).channelFactory(NetherNetChannelFactory.server(lan)).childHandler(new Acceptor())
                        .bind(new InetSocketAddress("0.0.0.0", LAN_PORT)).sync();
                    Log.info("Bedrock: visible on the local network (consoles, phones)");
                    return;
                } catch (InterruptedException e) { return; }
                catch (Exception e) {
                    // Minecraft Bedrock holds this port while it is open on this PC: joining by address still works
                    if (!told) Log.info("Bedrock: not listed on consoles while another program uses port " + LAN_PORT + ", such as Minecraft Bedrock on this PC");
                    told = true;
                }
                try { Thread.sleep(15000); } catch (InterruptedException e) { return; }
            }
        });
    }

    private final class Acceptor extends BedrockServerInitializer {
        @Override protected void preInitChannel(Channel c) {
            c.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.CLIENT_BOUND);
            c.pipeline().addLast("frames", new Framing())
                .addLast(CompressionCodec.NAME, new CompressionCodec(new SimpleCompressionStrategy(new NoopCompression()), false));
        }
        @Override protected void initPacketCodec(Channel c) { c.pipeline().addLast(BedrockPacketCodec.NAME, new BedrockPacketCodec_v3()); }
        @Override protected BedrockPeer createPeer(Channel c) { return new Peer(c, this::createSession); }
        @Override protected void initSession(BedrockServerSession s) { s.setPacketHandler(new Player(s, game, access, options, sounds)); }
    }

    /** NetherNet already encrypts everything (DTLS) and has no RakNet version. */
    private static final class Peer extends BedrockPeer {
        Peer(Channel c, org.cloudburstmc.protocol.bedrock.BedrockSessionFactory f) { super(c, f); }
        @Override public void enableEncryption(SecretKey k) { }
        @Override public int getRakVersion() { return 11; }
    }

    @ChannelHandler.Sharable
    private static final class Framing extends MessageToMessageCodec<ByteBuf, BedrockBatchWrapper> {
        @Override protected void encode(ChannelHandlerContext c, BedrockBatchWrapper m, List<Object> o) { o.add(m.getCompressed().retainedSlice()); }
        @Override protected void decode(ChannelHandlerContext c, ByteBuf m, List<Object> o) {
            if (m.isReadable()) o.add(BedrockBatchWrapper.newInstance(m.readRetainedSlice(m.readableBytes()), null));
        }
    }
}
