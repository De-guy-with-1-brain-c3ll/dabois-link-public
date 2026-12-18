package link.dabois;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.cert.*;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Semaphore;
import javax.net.ssl.*;

final class Guest {
    record Invite(String host, int port, String name, String fingerprint, int voicePort,
                  EmbeddedZeroTier.Settings overlay, String radminHost, int radminPort, String relay) {
        Invite(String host, int port, String name, String fingerprint, int voicePort) {
            this(host, port, name, fingerprint, voicePort, null, "", 0, "");
        }

        Invite(String host, int port, String name, String fingerprint) {
            this(host, port, name, fingerprint, 0);
        }

        static Invite packaged() throws IOException {
            try (InputStream in = Guest.class.getResourceAsStream("/" + HostSetup.INVITE)) {
                if (in == null) {
                    throw new IOException("No server found on your LAN or through the relay.");
                }
                Properties invite = new Properties();
                invite.load(in);
                int voice = invite.containsKey("voicePort") ? HostSetup.port(invite.getProperty("voicePort")) : 0;
                return new Invite(invite.getProperty("host"), HostSetup.port(invite.getProperty("port")),
                        invite.getProperty("name"), invite.getProperty("fingerprint"), voice,
                        EmbeddedZeroTier.Settings.read(invite), HostSetup.radminAddress(invite),
                        invite.containsKey("radminPort") ? HostSetup.port(invite.getProperty("radminPort")) : 25576,
                        invite.getProperty("relay", ""));
            }
        }
    }

    private record Session(ServerSocket listener, VoiceTunnel.Local voice, Path file) {
        String address() {
            return "127.0.0.1:" + listener.getLocalPort();
        }

        void close() {
            Link.close(listener);
            if (voice != null) {
                voice.close();
            }
        }
    }

    private static final Map<String, Session> sessions = new HashMap<>();

    static synchronized void removeSavedServer(String address) throws IOException {
        var iterator = sessions.values().iterator();
        while (iterator.hasNext()) {
            Session session = iterator.next();
            if (!session.address().equals(address)) continue;
            // Keep the device credential for re-pairing, but release the local port.
            if (Files.isRegularFile(session.file)) {
                Properties paired = Link.read(session.file);
                paired.remove("port");
                Link.save(session.file, paired);
            }
            iterator.remove();
            session.close();
            return;
        }
    }

    static synchronized String resume(Invite invite, Path file) throws IOException {
        Session session = sessions.get(invite.fingerprint);
        if (session != null) {
            return session.address();
        }
        if (Files.notExists(file)) {
            return null;
        }
        Properties paired = Link.read(file);
        if (!paired.containsKey("port")) return null;
        String token = paired.getProperty("token");
        if (token == null || !token.matches("[a-f0-9]{64}")) {
            throw new IOException("Saved pairing is invalid. Pair with a new code.");
        }
        int port = HostSetup.port(paired.getProperty("port"));
        session = start(invite, token, port, file);
        sessions.put(invite.fingerprint, session);
        return session.address();
    }

    static void request(Invite invite, String name, String code, String token) throws IOException {
        try (Socket socket = channel(invite, Link.PAIR)) {
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.writeUTF(name);
            out.writeUTF(code);
            out.writeUTF(token);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            if (!in.readBoolean()) {
                throw new IOException(in.readUTF());
            }
        }
    }

    static synchronized String remember(Invite invite, Path file, String token) throws IOException {
        Session session = sessions.remove(invite.fingerprint);
        int port = 0;
        if (session != null) {
            port = session.listener.getLocalPort();
            session.close();
        } else if (Files.isRegularFile(file)) {
            String savedPort = Link.read(file).getProperty("port");
            if (savedPort != null) port = HostSetup.port(savedPort);
        }
        Session next = start(invite, token, port, file);
        Properties paired = new Properties();
        paired.setProperty("token", token);
        paired.setProperty("port", Integer.toString(next.listener.getLocalPort()));
        try {
            Link.save(file, paired);
        } catch (IOException e) {
            next.close();
            throw e;
        }
        sessions.put(invite.fingerprint, next);
        return next.address();
    }

    private static Session start(Invite invite, String token, int port, Path file) throws IOException {
        ServerSocket listener = new ServerSocket();
        try {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress("127.0.0.1", port));
        } catch (IOException e) {
            listener.close();
            throw e;
        }
        Semaphore capacity = new Semaphore(8);
        Thread.startVirtualThread(() -> {
            while (!listener.isClosed()) {
                try {
                    Socket local = listener.accept();
                    if (capacity.tryAcquire()) {
                        Thread.startVirtualThread(() -> {
                            try (local; Socket remote = channel(invite, Link.PLAY)) {
                                local.setTcpNoDelay(true);
                                DataOutputStream out = new DataOutputStream(remote.getOutputStream());
                                out.writeUTF(token);
                                if (new DataInputStream(remote.getInputStream()).readBoolean()) {
                                    Link.bridge(local, remote);
                                }
                            } catch (IOException ignored) {
                                // Minecraft reports a failed connection in its normal UI.
                            } finally {
                                capacity.release();
                            }
                        });
                    } else {
                        local.close();
                    }
                } catch (IOException e) {
                    Link.close(listener);
                }
            }
        });
        VoiceTunnel.Local voice = null;
        if (invite.voicePort > 0) {
            try {
                voice = new VoiceTunnel.Local(invite, token);
            } catch (IOException e) {
                System.err.println("DABOIS Link could not open the local voice port: " + e.getMessage());
            }
        }
        return new Session(listener, voice, file);
    }

    static SSLSocket channel(Invite invite, int operation) throws IOException {
        SSLSocket socket = tls(invite);
        boolean negotiated = false;
        try {
            var out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(Link.DAB013_PREFIX);
            out.writeShort(Link.DAB013_SUFFIX);
            out.flush();
            negotiated = socket.getInputStream().read() == Link.DAB013_ACK;
        } catch (IOException ignored) {
            // Older servers close the connection when they see an unfamiliar preamble.
        } finally {
            if (!negotiated) Link.close(socket);
        }
        if (!negotiated) socket = tls(invite);
        try {
            var out = new DataOutputStream(socket.getOutputStream());
            if (!negotiated) out.writeInt(Link.MAGIC);
            out.writeByte(operation);
            return socket;
        } catch (IOException e) {
            Link.close(socket);
            throw e;
        }
    }

    static SSLSocket tls(Invite invite) throws IOException {
        X509TrustManager trust = new X509TrustManager() {
            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0 || !MessageDigest.isEqual(
                        Link.digest(chain[0].getEncoded()), Link.HEX.parseHex(invite.fingerprint))) {
                    throw new CertificateException("The server certificate does not match this invite.");
                }
                chain[0].checkValidity();
            }

            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("Client certificates are unsupported.");
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        if (invite.relay.equals(OpenRadBridge.MARKER)) {
            try {
                return pinnedTls(invite, trust, OpenRadBridge.connect(invite.host, invite.port), invite.host, invite.port);
            } catch (IOException e) {
                throw new IOException("Could not connect through OpenRad: " + e.getMessage(), e);
            }
        }
        if (!invite.relay.isEmpty()) {
            try {
                return pinnedTls(invite, trust, RelayClient.connectFingerprint(invite.relay, invite.fingerprint),
                        invite.host, invite.port);
            } catch (IOException e) {
                throw new IOException("Could not connect through the DABOIS relay: " + e.getMessage(), e);
            }
        }
        if (!invite.radminHost.isEmpty() && hasRadminAddress()) {
            try {
                return pinnedTls(invite, trust, Link.connect(invite.radminHost, invite.radminPort, 1200),
                        invite.radminHost, invite.radminPort);
            } catch (IOException ignored) {
                // The native VPN may be connected while the host is unavailable on that route.
            }
        }
        Socket overlay = EmbeddedZeroTier.connect(invite.overlay);
        Socket tcp = overlay != null ? overlay : Link.connect(invite.host, invite.port);
        return pinnedTls(invite, trust, tcp, invite.host, invite.port);
    }

    private static boolean hasRadminAddress() {
        try {
            return NetworkInterface.networkInterfaces().anyMatch(adapter ->
                    adapter.getName().startsWith("utun")
                            && adapter.inetAddresses().anyMatch(address -> address instanceof Inet4Address
                            && address.getAddress()[0] == 26));
        } catch (SocketException e) {
            return false;
        }
    }

    private static SSLSocket pinnedTls(Invite invite, X509TrustManager trust, Socket tcp,
                                        String host, int port) throws IOException {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[]{trust}, null);
            SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket(
                    tcp, host, port, true);
            socket.setEnabledProtocols(new String[]{"TLSv1.3"});
            socket.startHandshake();
            return socket;
        } catch (Exception e) {
            Link.close(tcp);
            throw new IOException("Could not verify the server connection: " + e.getMessage(), e);
        }
    }
}
