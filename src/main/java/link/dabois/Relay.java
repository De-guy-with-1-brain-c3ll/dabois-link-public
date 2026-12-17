package link.dabois;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class Relay {
    public static final String DEFAULT_URL = "wss://relay.dabois123413.dpdns.org/relay";
    static final int ROLE_HOST = 1;
    static final int ROLE_UPDATE = 2;
    static final int ROLE_CLIENT = 3;
    static final int META = 4;
    static final int ROLE_HOST_V2 = 5;
    static final int ROLE_UPDATE_V2 = 6;
    static final int ROLE_LOOKUP = 7;
    static final int META_V2 = 8;
    static final int JOIN_REQUEST = 0x10;
    static final int JOIN_ATTACH = 0x11;
    static final int ERROR = 0x7f;

    private static final class Registration {
        final WebSocketChannel control;
        final String name;
        final String fingerprint;
        final int voicePort;
        final Set<String> keys = new HashSet<>();
        volatile String vip = "";
        volatile String networkName = "";
        volatile String networkPassword = "";
        volatile int virtualPort = 25565;

        Registration(WebSocketChannel control, String name, String fingerprint, int voicePort) {
            this.control = control;
            this.name = name;
            this.fingerprint = fingerprint;
            this.voicePort = voicePort;
        }
    }

    private record Pending(Registration registration, CompletableFuture<WebSocketChannel> host) {}

    private final Object lock = new Object();
    private final Map<String, Registration> keys = new HashMap<>();
    private final Map<String, Registration> fingerprints = new HashMap<>();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    public static void main(String[] args) throws Exception {
        int port = 8787;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port") && i + 1 < args.length) port = HostSetup.port(args[++i]);
        }
        var relay = new Relay();
        try (ServerSocket listener = new ServerSocket(port, 128, InetAddress.getByName("127.0.0.1"))) {
            System.out.println("DABOIS relay listening on 127.0.0.1:" + port);
            relay.listen(listener);
        }
    }

    void listen(ServerSocket listener) throws IOException {
        while (!listener.isClosed()) {
            Socket socket = listener.accept();
            Thread.startVirtualThread(() -> handle(socket));
        }
    }

    private void handle(Socket socket) {
        boolean handedOff = false;
        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String headers = WebSocketChannel.readRawHeaders(in);
            String firstLine = headers.split("\r\n", 2)[0];
            boolean upgrade = headers.toLowerCase(java.util.Locale.ROOT).contains("upgrade: websocket");
            if (!upgrade) {
                boolean health = firstLine.startsWith("GET /") && !firstLine.startsWith("GET /relay");
                String body = health ? "ok" : "websocket required";
                String response = "HTTP/1.1 " + (health ? "200 OK" : "426 Upgrade Required")
                        + "\r\nContent-Type: text/plain\r\nContent-Length: " + body.length()
                        + "\r\nConnection: close\r\n\r\n" + body;
                out.write(response.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                return;
            }
            WebSocketChannel ws = WebSocketChannel.accept(socket, in, out, headers);
            try {
                DataInputStream din = new DataInputStream(ws.input());
                int role = din.readUnsignedByte();
                switch (role) {
                    case ROLE_HOST, ROLE_HOST_V2 -> hostControl(ws, din, role == ROLE_HOST_V2);
                    case ROLE_CLIENT -> client(ws, din);
                    case ROLE_LOOKUP -> lookup(ws, din);
                    case JOIN_ATTACH -> handedOff = attach(ws, din);
                    default -> error(ws, "Unknown relay role.");
                }
            } catch (IOException | RuntimeException e) {
                Link.close(ws);
            }
        } catch (IOException ignored) {
            // A client disconnected before or during the handshake.
        } finally {
            if (!handedOff) Link.close(socket);
        }
    }

    private void hostControl(WebSocketChannel ws, DataInputStream din, boolean metadata) throws IOException {
        String name = din.readUTF();
        String fingerprint = din.readUTF();
        int voicePort = din.readInt();
        String player = normalize(din.readUTF());
        String admin = normalize(din.readUTF());
        if (name.isBlank() || name.length() > 64 || !fingerprint.matches("[a-f0-9]{64}") || voicePort < 0 || voicePort > 65535) {
            error(ws, "Invalid host registration.");
            Link.close(ws);
            return;
        }
        var registration = new Registration(ws, name, fingerprint, voicePort);
        if (metadata) {
            registration.vip = din.readUTF().strip();
            registration.networkName = din.readUTF().strip();
            registration.networkPassword = din.readUTF();
            int virtualPort = din.readInt();
            if (virtualPort >= 1 && virtualPort <= 65535) registration.virtualPort = virtualPort;
        }
        synchronized (lock) {
            fingerprints.put(fingerprint, registration);
            updateKeys(registration, player, admin);
        }
        try {
            while (true) {
                int type = din.readUnsignedByte();
                if (type == ROLE_UPDATE || type == ROLE_UPDATE_V2) {
                    String nextPlayer = normalize(din.readUTF());
                    String nextAdmin = normalize(din.readUTF());
                    String nextVip = null;
                    if (type == ROLE_UPDATE_V2) nextVip = din.readUTF().strip();
                    synchronized (lock) {
                        if (fingerprints.get(fingerprint) == registration) {
                            updateKeys(registration, nextPlayer, nextAdmin);
                            if (nextVip != null) registration.vip = nextVip;
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Control connection ended.
        } finally {
            synchronized (lock) {
                if (fingerprints.get(fingerprint) == registration) fingerprints.remove(fingerprint);
                for (String key : registration.keys) {
                    if (keys.get(key) == registration) keys.remove(key);
                }
                registration.keys.clear();
            }
            Link.close(ws);
        }
    }

    private void updateKeys(Registration registration, String player, String admin) {
        var next = new HashSet<String>();
        if (player.matches("[0-9]{4}")) next.add(player);
        if (admin.matches("[a-f0-9]{24}")) next.add(admin);
        for (String key : registration.keys) {
            if (!next.contains(key) && keys.get(key) == registration) keys.remove(key);
        }
        for (String key : next) {
            keys.putIfAbsent(key, registration);
        }
        registration.keys.clear();
        registration.keys.addAll(next);
    }

    private void client(WebSocketChannel ws, DataInputStream din) throws IOException {
        String key = normalize(din.readUTF());
        Registration registration;
        synchronized (lock) {
            registration = keys.get(key);
            if (registration == null) registration = fingerprints.get(key);
        }
        if (registration == null) {
            error(ws, "No DABOIS server is online with that code.");
            Link.close(ws);
            return;
        }
        final Registration session = registration;
        String id = Link.secret().substring(0, 32);
        var pendingEntry = new Pending(session, new CompletableFuture<>());
        pending.put(id, pendingEntry);
        try {
            send(session.control, output -> {
                output.writeByte(JOIN_REQUEST);
                output.writeUTF(id);
            });
            WebSocketChannel host = pendingEntry.host.get(10, TimeUnit.SECONDS);
            if (host == null) {
                error(ws, "The server did not answer the relay.");
                Link.close(ws);
                return;
            }
            send(ws, output -> {
                output.writeByte(META);
                output.writeUTF(session.fingerprint);
                output.writeInt(session.voicePort);
                output.writeUTF(session.name);
            });
            bridge(ws, host);
        } catch (java.util.concurrent.TimeoutException e) {
            error(ws, "The server did not answer the relay.");
            Link.close(ws);
        } catch (Exception e) {
            error(ws, "Relay connection failed.");
            Link.close(ws);
        } finally {
            pending.remove(id);
        }
    }

    private void lookup(WebSocketChannel ws, DataInputStream din) throws IOException {
        String key = normalize(din.readUTF());
        Registration registration;
        synchronized (lock) {
            registration = keys.get(key);
            if (registration == null) registration = fingerprints.get(key);
        }
        if (registration == null) {
            error(ws, "No DABOIS server is online with that code.");
            Link.close(ws);
            return;
        }
        if (registration.vip.isEmpty()) {
            error(ws, "The server is still starting its OpenRad connection. Try again in a few seconds.");
            Link.close(ws);
            return;
        }
        final Registration target = registration;
        send(ws, output -> {
            output.writeByte(META_V2);
            output.writeUTF(target.fingerprint);
            output.writeInt(target.voicePort);
            output.writeUTF(target.name);
            output.writeUTF(target.vip);
            output.writeUTF(target.networkName);
            output.writeUTF(target.networkPassword);
            output.writeInt(target.virtualPort);
        });
        Link.close(ws);
    }

    private boolean attach(WebSocketChannel ws, DataInputStream din) throws IOException {
        String id = din.readUTF();
        Pending entry = pending.remove(id);
        if (entry == null) {
            error(ws, "Unknown relay session.");
            Link.close(ws);
            return false;
        }
        return entry.host.complete(ws);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.strip().toLowerCase(java.util.Locale.ROOT);
    }

    static void error(WebSocketChannel ws, String message) {
        try {
            send(ws, output -> {
                output.writeByte(ERROR);
                output.writeUTF(message);
            });
        } catch (IOException ignored) {
            // The peer already disconnected.
        }
    }

    interface Writer {
        void write(DataOutputStream output) throws IOException;
    }

    static void send(WebSocketChannel ws, Writer writer) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            writer.write(output);
        }
        synchronized (ws.output()) {
            ws.output().write(bytes.toByteArray());
            ws.output().flush();
        }
    }

    static void bridge(WebSocketChannel first, WebSocketChannel second) {
        Thread thread = Thread.startVirtualThread(() -> pipe(first, second));
        pipe(second, first);
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            Link.close(first);
            Link.close(second);
        }
    }

    private static void pipe(WebSocketChannel from, WebSocketChannel to) {
        try {
            from.input().transferTo(to.output());
        } catch (IOException ignored) {
            // The tunnel ended.
        } finally {
            Link.close(from);
            Link.close(to);
        }
    }
}
