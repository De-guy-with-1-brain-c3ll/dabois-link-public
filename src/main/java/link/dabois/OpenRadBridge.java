package link.dabois;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;

final class OpenRadBridge {
    static final String MARKER = "openrad";
    static final String NETWORK = "DABOIS-Link-Net-b4a62ab3b28a";
    static final String PASSWORD = "1c3673e5e502c4f2ec61fd2cf519da4d881d99ff";
    private static final String OPENRAD_JAR = "OpenRadClientMod-DABOIS.jar";
    private static final String OPENRAD_URL = "https://github.com/De-guy-with-1-brain-c3ll/dabois-link-public/releases/download/v0.8.11/OpenRadClientMod-DABOIS.jar";
    private static final String OPENRAD_SHA256 = "88a5e7fd503a6dc4de042a65df16ff9b5652c01aabfae960f3e1803c19689c02";
    private static final String FABRIC_JAR = "fabric-api-0.169.4+26.3.jar";
    private static final String FABRIC_URL = "https://cdn.modrinth.com/data/P7dR8mSH/versions/wlxCP3za/fabric-api-0.169.4%2B26.3.jar";
    private static final String FABRIC_SHA512 = "a6ac1670aedadd2abd16c50f96f9df762c4ad91755beadebac0e7f7b4fe000ddcb36b166825e10ba1b4049ec2547facc15320d03c7d8303768a7f2cf3af83f6f";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private OpenRadBridge() {}

    static boolean ensureInstalled(Path gameDir) throws IOException {
        Path mods = Files.createDirectories(gameDir.resolve("mods"));
        boolean changed = false;
        changed |= install(mods.resolve(OPENRAD_JAR), OPENRAD_URL, OPENRAD_SHA256, "SHA-256");
        changed |= install(mods.resolve(FABRIC_JAR), FABRIC_URL, FABRIC_SHA512, "SHA-512");
        return changed;
    }

    private static boolean install(Path target, String url, String expected, String algorithm) throws IOException {
        if (Files.isRegularFile(target) && matches(target, expected, algorithm)) return false;
        Path parent = Files.createDirectories(target.getParent());
        Path pending = Files.createTempFile(parent, ".openrad-download-", ".tmp");
        try {
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(120)).build();
            try (var stream = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream()).body()) {
                Files.copy(stream, pending, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!matches(pending, expected, algorithm)) {
                throw new IOException("The OpenRad download failed verification.");
            }
            Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("The OpenRad download was interrupted.", e);
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static boolean matches(Path file, String expected, String algorithm) {
        try {
            var digest = MessageDigest.getInstance(algorithm);
            try (var in = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) >= 0) digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(expected);
        } catch (Exception e) {
            return false;
        }
    }

    static void writeConfig(Path gameDir) throws IOException {
        writeConfig(gameDir, NETWORK, PASSWORD);
    }

    static void writeConfig(Path gameDir, String network, String password) throws IOException {
        if (network == null || network.isBlank()) network = NETWORK;
        if (password == null || password.isBlank()) password = PASSWORD;
        Path directory = Files.createDirectories(gameDir.resolve("config").resolve("openrad-client"));
        String config = "auto-connect=true\n"
                + "network-names=" + network + "\n"
                + "network-passwords=" + network + "=" + password + "\n"
                + "minecraft-selectors=\n"
                + "max-networks=16\n"
                + "max-peers=64\n"
                + "max-connections=16\n"
                + "connection-timeout-seconds=20\n"
                + "force-relay=false\n";
        Path file = directory.resolve("openrad-client.properties");
        if (Files.isRegularFile(file) && Files.readString(file, StandardCharsets.UTF_8).equals(config)) return;
        Path pending = Files.createTempFile(directory, ".openrad-client-", ".tmp");
        try {
            Files.writeString(pending, config, StandardCharsets.UTF_8);
            Files.move(pending, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    static void ensureConnected(Path gameDir) throws IOException {
        ensureConnected(gameDir, NETWORK, PASSWORD);
    }

    static void ensureConnected(Path gameDir, String network, String password) throws IOException {
        writeConfig(gameDir, network, password);
        Object controller = controller();
        if (controller == null) {
            throw new IOException("OpenRad networking was just installed. Restart Minecraft, then press Pair again.");
        }
        try {
            Method active = controller.getClass().getMethod("active");
            if (!Boolean.TRUE.equals(active.invoke(controller))) {
                Class<?> configClass = Class.forName("io.github.gringoestrangeiro.openradclient.ClientConfig");
                Object config;
                try {
                    config = configClass.getMethod("load", Path.class).invoke(null, gameDir.resolve("config").resolve("openrad-client"));
                } catch (java.lang.reflect.InvocationTargetException e) {
                    throw new IOException("OpenRad configuration failed: " + e.getCause().getMessage(), e);
                }
                controller.getClass().getMethod("connect", configClass).invoke(controller, config);
            }
            long deadline = System.currentTimeMillis() + 45_000;
            while (System.currentTimeMillis() < deadline) {
                if (Boolean.TRUE.equals(active.invoke(controller)) && !statusVip(controller).isEmpty()) return;
                Thread.sleep(250);
            }
            throw new IOException("OpenRad VPN did not connect in time. Check your internet connection, then press Pair again.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("OpenRad connection was interrupted.", e);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new IOException("OpenRad VPN failed: " + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage()), e);
        } catch (ReflectiveOperationException e) {
            throw new IOException("OpenRad VPN is unavailable: " + e.getMessage(), e);
        }
    }

    private static String statusVip(Object controller) {
        try {
            Object status = controller.getClass().getMethod("status").invoke(controller);
            Object vip = status.getClass().getMethod("vip").invoke(status);
            return vip == null ? "" : vip.toString();
        } catch (ReflectiveOperationException e) {
            return "";
        }
    }

    private static Object controller() {
        try {
            Class<?> mod = Class.forName("io.github.gringoestrangeiro.openradclient.fabric.OpenRadClientMod");
            return mod.getMethod("controller").invoke(null);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    static WorldInvite directInvite(Path game, DirectCode code) throws IOException {
        ensureConnected(game, NETWORK, PASSWORD);
        // A VIP can appear before OpenRad has joined the network and established a peer route.
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        for (;;) {
            try {
                String pin = fingerprint(code.ip(), 25565);
                return new WorldInvite(code.ip(), 25565, "DABOIS", pin, 24454, MARKER);
            } catch (IOException e) {
                if (System.nanoTime() >= deadline) {
                    throw new IOException("OpenRad could not reach the host. Check the code and try again.", e);
                }
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Pairing interrupted.", interrupted);
                }
            }
        }
    }

    static String fingerprint(String vip, int port) throws IOException {
        try (Socket raw = connect(vip, port)) {
            var context = javax.net.ssl.SSLContext.getInstance("TLS");
            context.init(null, new javax.net.ssl.TrustManager[]{new javax.net.ssl.X509TrustManager() {
                @Override public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) { }
                @Override public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) { }
                @Override public java.security.cert.X509Certificate[] getAcceptedIssuers() { return new java.security.cert.X509Certificate[0]; }
            }}, new java.security.SecureRandom());
            var tls = (javax.net.ssl.SSLSocket) context.getSocketFactory().createSocket(raw, vip, port, true);
            tls.setEnabledProtocols(new String[]{"TLSv1.3"});
            tls.startHandshake();
            var certificate = tls.getSession().getPeerCertificates()[0].getEncoded();
            tls.close();
            return HexFormat.of().formatHex(Link.digest(certificate));
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("Could not read the server certificate: " + e.getMessage(), e);
        }
    }

    static Socket connect(String vip, int port) throws IOException {
        Object controller = controller();
        if (controller == null) {
            throw new IOException("OpenRad networking is not installed. Restart Minecraft after first launch setup.");
        }
        try {
            if (!Boolean.TRUE.equals(controller.getClass().getMethod("active").invoke(controller))) {
                throw new IOException("OpenRad VPN is not connected yet. Open Multiplayer → Pair server and try again.");
            }
            var destination = new InetSocketAddress(InetAddress.getByName(vip), port);
            Object routed = controller.getClass().getMethod("route", InetSocketAddress.class).invoke(controller, destination);
            if (!(routed instanceof InetSocketAddress loopback) || loopback.getAddress() == null
                    || !loopback.getAddress().isLoopbackAddress()) {
                throw new IOException("OpenRad VPN is not ready for " + vip + ".");
            }
            return Link.connect(loopback.getAddress().getHostAddress(), loopback.getPort());
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new IOException("OpenRad VPN failed: " + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage()), e);
        } catch (ReflectiveOperationException e) {
            throw new IOException("OpenRad VPN is unavailable: " + e.getMessage(), e);
        }
    }
}
