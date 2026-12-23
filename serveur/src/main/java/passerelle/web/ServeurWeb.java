package passerelle.web;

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
import passerelle.Acces;
import passerelle.JeuJava;
import passerelle.Journal;
import passerelle.Tableau;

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

/** Un seul port pour http et https : les navigateurs recents ne donnent la manette et le plein son qu'en https. */
public final class ServeurWeb {
    private static final Map<String, String> TYPES = Map.of("html", "text/html; charset=utf-8", "js", "text/javascript; charset=utf-8", "css", "text/css; charset=utf-8",
        "png", "image/png", "svg", "image/svg+xml", "json", "application/json", "woff2", "font/woff2");
    private final JeuJava jeu;
    private final Acces acces;
    private final Tableau tableau;
    private final int port;

    public ServeurWeb(JeuJava jeu, Acces acces, Tableau tableau, int port) { this.jeu = jeu; this.acces = acces; this.tableau = tableau; this.port = port; }

    public void demarrer(Path dossier) throws Exception {
        SslContext tls = certificat(dossier.resolve("https.p12"));
        var groupe = new NioEventLoopGroup(2, Thread.ofPlatform().daemon().name("web-", 0).factory());
        new ServerBootstrap().group(groupe).channel(NioServerSocketChannel.class).childHandler(new ChannelInitializer<SocketChannel>() {
            @Override protected void initChannel(SocketChannel c) {
                c.config().setTcpNoDelay(true);
                c.pipeline().addLast(new OptionalSslHandler(tls), new HttpServerCodec(), new HttpObjectAggregator(1 << 16), new Pages(),
                    new WebSocketServerProtocolHandler("/ws", null, true, 1 << 16), new Navigateur(jeu, acces));
            }
        }).bind(port).sync();
        Journal.info("Navigateur : port " + port + " pret");
    }

    private static SslContext certificat(Path f) throws Exception {
        char[] passe = "passerelle".toCharArray(); // protege seulement le format : le fichier reste dans le dossier de l'utilisateur
        KeyStore k = KeyStore.getInstance("PKCS12");
        if (Files.exists(f)) try (InputStream i = Files.newInputStream(f)) { k.load(i, passe); }
        else {
            k.load(null, null);
            var g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            var p = g.generateKeyPair();
            var n = new X500Name("CN=Passerelle");
            long j = 86_400_000L, t = System.currentTimeMillis();
            X509Certificate c = new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(n, BigInteger.valueOf(t), new Date(t - j), new Date(t + 3650 * j), n, p.getPublic())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(p.getPrivate())));
            k.setKeyEntry("a", p.getPrivate(), passe, new X509Certificate[]{c});
            try (var o = Files.newOutputStream(f)) { k.store(o, passe); }
        }
        return SslContextBuilder.forServer((PrivateKey) k.getKey("a", passe), (X509Certificate) k.getCertificate("a")).build();
    }

    private final class Pages extends SimpleChannelInboundHandler<FullHttpRequest> {
        Pages() { super(false); }

        @Override protected void channelRead0(ChannelHandlerContext c, FullHttpRequest r) throws Exception {
            String chemin = new QueryStringDecoder(r.uri()).path(), hote = r.headers().get(HttpHeaderNames.HOST, "");
            if (chemin.equals("/ws")) {
                // Un site web ouvert ailleurs ne doit pas pouvoir piloter le jeu a travers le navigateur
                String o = r.headers().get(HttpHeaderNames.ORIGIN);
                if (o != null && !o.replaceFirst("^https?://", "").equalsIgnoreCase(hote)) { repondre(c, r, 403, "text/plain", new byte[0]); return; }
                c.fireChannelRead(r);
                return;
            }
            try {
                if (chemin.equals("/pc") || chemin.startsWith("/pc/")) { duPc(c, r, chemin, hote); return; }
                String f = chemin.equals("/") ? "index.html" : chemin.substring(1);
                if (r.method() != HttpMethod.GET || !f.matches("[a-z0-9-]+\\.[a-z0-9]+") || f.equals("pc.html")) { repondre(c, r, 404, "text/plain", new byte[0]); return; }
                fichier(c, r, f);
            } finally { r.release(); }
        }

        /** Le tableau de bord : seulement depuis ce PC, et avec le secret donne a l'ouverture. */
        private void duPc(ChannelHandlerContext c, FullHttpRequest r, String chemin, String hote) throws Exception {
            boolean local = ((InetSocketAddress) c.channel().remoteAddress()).getAddress().isLoopbackAddress() && hote.matches("(127\\.0\\.0\\.1|localhost)(:\\d+)?");
            if (!local) { repondre(c, r, 403, "text/plain", new byte[0]); return; }
            if (chemin.equals("/pc")) { fichier(c, r, "pc.html"); return; }
            if (!acces.secretPc.equals(r.headers().get("X-Passerelle"))) { repondre(c, r, 403, "text/plain", new byte[0]); return; }
            Object o = r.method() == HttpMethod.POST && chemin.length() > 4 ? tableau.agir(chemin.substring(4), r.content().toString(StandardCharsets.UTF_8)) : tableau.etat();
            repondre(c, r, 200, TYPES.get("json"), new Gson().toJson(o).getBytes(StandardCharsets.UTF_8));
        }

        private void fichier(ChannelHandlerContext c, FullHttpRequest r, String f) throws Exception {
            try (InputStream i = ServeurWeb.class.getResourceAsStream("/web/" + f)) {
                if (i == null) { repondre(c, r, 404, "text/plain", new byte[0]); return; }
                repondre(c, r, 200, TYPES.getOrDefault(f.substring(f.lastIndexOf('.') + 1), "application/octet-stream"), i.readAllBytes());
            }
        }

        private void repondre(ChannelHandlerContext c, FullHttpRequest r, int code, String type, byte[] b) {
            var p = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(code), Unpooled.wrappedBuffer(b));
            p.headers().set(HttpHeaderNames.CONTENT_TYPE, type).set(HttpHeaderNames.CONTENT_LENGTH, b.length).set(HttpHeaderNames.CACHE_CONTROL, "no-cache")
                .set("X-Content-Type-Options", "nosniff").set("X-Frame-Options", "DENY").set("Referrer-Policy", "no-referrer");
            boolean garder = HttpUtil.isKeepAlive(r);
            if (garder) p.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.KEEP_ALIVE);
            var e = c.writeAndFlush(p);
            if (!garder) e.addListener(ChannelFutureListener.CLOSE);
        }

        @Override public void exceptionCaught(ChannelHandlerContext c, Throwable t) { c.close(); }
    }
}
