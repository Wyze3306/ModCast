package modcast.web;

import com.google.gson.Gson;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.*;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.ssl.OptionalSslHandler;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import modcast.Access;
import modcast.JavaGame;
import modcast.Log;
import modcast.Dashboard;

import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.Map;

/** One port for both http and https: recent browsers only allow gamepads and full sound over https. */
public final class WebServer {
    private static final Map<String, String> TYPES = Map.of("html", "text/html; charset=utf-8", "js", "text/javascript; charset=utf-8", "css", "text/css; charset=utf-8",
        "png", "image/png", "svg", "image/svg+xml", "json", "application/json", "woff2", "font/woff2");
    private final JavaGame game;
    private final Access access;
    private final Dashboard dashboard;
    private final int port;

    public WebServer(JavaGame game, Access access, Dashboard dashboard, int port) { this.game = game; this.access = access; this.dashboard = dashboard; this.port = port; }

    public void start(Path folder) throws Exception {
        SslContext tls = certificate(folder.resolve("https.p12"));
        var group = new NioEventLoopGroup(2, Thread.ofPlatform().daemon().name("web-", 0).factory());
        new ServerBootstrap().group(group).channel(NioServerSocketChannel.class).childHandler(new ChannelInitializer<SocketChannel>() {
            @Override protected void initChannel(SocketChannel c) {
                c.config().setTcpNoDelay(true);
                c.pipeline().addLast(new OptionalSslHandler(tls), new HttpServerCodec(), new HttpObjectAggregator(1 << 16), new Pages(),
                    new WebSocketServerProtocolHandler("/ws", null, true, 1 << 16), new BrowserClient(game, access));
            }
        }).bind(port).sync();
        Log.info("Browser: port " + port + " ready");
    }

    private static SslContext certificate(Path f) throws Exception {
        char[] password = "modcast".toCharArray(); // only satisfies the file format: the file never leaves the user's folder
        KeyStore k = KeyStore.getInstance("PKCS12");
        if (Files.exists(f)) try (InputStream i = Files.newInputStream(f)) { k.load(i, password); }
        else {
            k.load(null, null);
            var g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            var p = g.generateKeyPair();
            var n = new X500Name("CN=ModCast");
            long j = 86_400_000L, t = System.currentTimeMillis();
            X509Certificate c = new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(n, BigInteger.valueOf(t), new Date(t - j), new Date(t + 3650 * j), n, p.getPublic())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(p.getPrivate())));
            k.setKeyEntry("a", p.getPrivate(), password, new X509Certificate[]{c});
            try (var o = Files.newOutputStream(f)) { k.store(o, password); }
        }
        return SslContextBuilder.forServer((PrivateKey) k.getKey("a", password), (X509Certificate) k.getCertificate("a")).build();
    }

    private final class Pages extends SimpleChannelInboundHandler<FullHttpRequest> {
        Pages() { super(false); }

        @Override protected void channelRead0(ChannelHandlerContext c, FullHttpRequest r) throws Exception {
            String path = new QueryStringDecoder(r.uri()).path(), host = r.headers().get(HttpHeaderNames.HOST, "");
            if (path.equals("/ws")) {
                // A website opened elsewhere must not be able to control the game through the browser
                String o = r.headers().get(HttpHeaderNames.ORIGIN);
                if (o != null && !o.replaceFirst("^https?://", "").equalsIgnoreCase(host)) { reply(c, r, 403, "text/plain", new byte[0]); return; }
                c.fireChannelRead(r);
                return;
            }
            try {
                if (path.equals("/pc") || path.startsWith("/pc/")) { fromPc(c, r, path, host); return; }
                String f = path.equals("/") ? "index.html" : path.substring(1);
                if (r.method() != HttpMethod.GET || !f.matches("[a-z0-9-]+\\.[a-z0-9]+") || f.equals("pc.html")) { reply(c, r, 404, "text/plain", new byte[0]); return; }
                file(c, r, f);
            } finally { r.release(); }
        }

        /** The dashboard: only from this PC, and with the secret handed over when it opens. */
        private void fromPc(ChannelHandlerContext c, FullHttpRequest r, String path, String host) throws Exception {
            boolean local = ((InetSocketAddress) c.channel().remoteAddress()).getAddress().isLoopbackAddress() && host.matches("(127\\.0\\.0\\.1|localhost)(:\\d+)?");
            if (!local) { reply(c, r, 403, "text/plain", new byte[0]); return; }
            if (path.equals("/pc")) { file(c, r, "pc.html"); return; }
            if (!access.pcSecret.equals(r.headers().get("X-ModCast"))) { reply(c, r, 403, "text/plain", new byte[0]); return; }
            Object o = r.method() == HttpMethod.POST && path.length() > 4 ? dashboard.act(path.substring(4), r.content().toString(StandardCharsets.UTF_8)) : dashboard.state();
            reply(c, r, 200, TYPES.get("json"), new Gson().toJson(o).getBytes(StandardCharsets.UTF_8));
        }

        private void file(ChannelHandlerContext c, FullHttpRequest r, String f) throws Exception {
            try (InputStream i = WebServer.class.getResourceAsStream("/web/" + f)) {
                if (i == null) { reply(c, r, 404, "text/plain", new byte[0]); return; }
                reply(c, r, 200, TYPES.getOrDefault(f.substring(f.lastIndexOf('.') + 1), "application/octet-stream"), i.readAllBytes());
            }
        }

        private void reply(ChannelHandlerContext c, FullHttpRequest r, int code, String type, byte[] b) {
            var p = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(code), Unpooled.wrappedBuffer(b));
            p.headers().set(HttpHeaderNames.CONTENT_TYPE, type).set(HttpHeaderNames.CONTENT_LENGTH, b.length).set(HttpHeaderNames.CACHE_CONTROL, "no-cache")
                .set("X-Content-Type-Options", "nosniff").set("X-Frame-Options", "DENY").set("Referrer-Policy", "no-referrer");
            boolean keep = HttpUtil.isKeepAlive(r);
            if (keep) p.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.KEEP_ALIVE);
            var e = c.writeAndFlush(p);
            if (!keep) e.addListener(ChannelFutureListener.CLOSE);
        }

        @Override public void exceptionCaught(ChannelHandlerContext c, Throwable t) { c.close(); }
    }
}
