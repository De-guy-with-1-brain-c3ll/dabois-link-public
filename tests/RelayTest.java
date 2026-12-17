package link.dabois;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Properties;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;

public final class RelayTest {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("dabois-relay-test-");
        var settings = new Properties();
        String password = Link.secret();
        settings.setProperty("password", password);
        int unusedPort = 25576;
        String fingerprint = HostSetup.prepare(directory, settings, unusedPort);

        KeyStore store = HostSetup.keyStore(directory.resolve("server.p12"), password);
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password.toCharArray());
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        SSLServerSocket echo = (SSLServerSocket) context.getServerSocketFactory()
                .createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        echo.setEnabledProtocols(new String[]{"TLSv1.3"});
        Thread.startVirtualThread(() -> {
            while (!echo.isClosed()) {
                try {
                    Socket client = echo.accept();
                    Thread.startVirtualThread(() -> {
                        try (client) {
                            InputStream in = client.getInputStream();
                            OutputStream out = client.getOutputStream();
                            byte[] buffer = new byte[1024];
                            int count;
                            while ((count = in.read(buffer)) >= 0) {
                                out.write(buffer, 0, count);
                                out.flush();
                            }
                        } catch (Exception ignored) {
                        }
                    });
                } catch (Exception e) {
                    return;
                }
            }
        });

        ServerSocket relaySocket = new ServerSocket(0, 128, InetAddress.getByName("127.0.0.1"));
        var relay = new Relay();
        Thread.startVirtualThread(() -> {
            try { relay.listen(relaySocket); } catch (Exception ignored) { }
        });
        String url = "ws://127.0.0.1:" + relaySocket.getLocalPort() + "/relay";
        String playerCode = "7531";
        String adminCode = "abcdef0123456789abcdef01";
        RelayHost host = new RelayHost(url, "Relay test", fingerprint, 24454, "127.0.0.1", echo.getLocalPort(),
                new RelayHost.Codes() {
                    @Override public String player() { return playerCode; }
                    @Override public String admin() { return adminCode; }
                }, "TestNet", "TestPass123", 25565, () -> "26.1.2.3");
        host.start();
        try {
            RelayClient.Resolved resolved = null;
            long deadline = System.currentTimeMillis() + 8000;
            Exception last = null;
            while (resolved == null && System.currentTimeMillis() < deadline) {
                try {
                    resolved = RelayClient.resolve(url, playerCode);
                } catch (Exception e) {
                    last = e;
                    Thread.sleep(150);
                }
            }
            if (resolved == null) throw new AssertionError("relay registration failed", last);
            check(resolved.fingerprint().equals(fingerprint), "wrong fingerprint from relay");
            check(resolved.voicePort() == 24454, "wrong voice port from relay");
            check(resolved.name().equals("Relay test"), "wrong server name from relay");
            check(resolved.vip().equals("26.1.2.3"), "wrong VIP from relay");
            check(resolved.networkName().equals("TestNet") && resolved.networkPassword().equals("TestPass123"), "wrong network metadata");
            check(RelayClient.resolve(url, adminCode).fingerprint().equals(fingerprint), "admin code did not resolve");

            var invite = new Guest.Invite("relay.test", 443, resolved.name(), resolved.fingerprint(),
                    resolved.voicePort(), null, "", 0, url);
            try (Socket tls = Guest.tls(invite)) {
                byte[] message = "hello through relay".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                tls.getOutputStream().write(message);
                tls.getOutputStream().flush();
                byte[] echoed = tls.getInputStream().readNBytes(message.length);
                check(java.util.Arrays.equals(message, echoed), "TLS echo through relay failed");
            }

            var world = new WorldInvite("relay.test", 443, "Relay test", fingerprint, 24454, url);
            check(WorldInvite.decode(world.encode()).equals(world), "relay world invite round-trip failed");
            System.out.println("Relay test passed.");
        } finally {
            host.close();
            relaySocket.close();
            echo.close();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
