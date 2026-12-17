package link.dabois;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.Socket;

final class RelayHost implements Closeable {
    interface Codes {
        String player() throws IOException;
        String admin();
    }

    private final String url;
    private final String name;
    private final String fingerprint;
    private final int voicePort;
    private final String targetHost;
    private final int targetPort;
    private final Codes codes;
    private final String networkName;
    private final String networkPassword;
    private final int virtualPort;
    private final java.util.function.Supplier<String> vip;
    private volatile boolean closed;
    private volatile WebSocketChannel control;

    RelayHost(String url, String name, String fingerprint, int voicePort, String targetHost, int targetPort, Codes codes) {
        this(url, name, fingerprint, voicePort, targetHost, targetPort, codes, "", "", 0, null);
    }

    RelayHost(String url, String name, String fingerprint, int voicePort, String targetHost, int targetPort,
              Codes codes, String networkName, String networkPassword, int virtualPort,
              java.util.function.Supplier<String> vip) {
        this.url = url;
        this.name = name;
        this.fingerprint = fingerprint;
        this.voicePort = voicePort;
        this.targetHost = targetHost;
        this.targetPort = targetPort;
        this.codes = codes;
        this.networkName = networkName == null ? "" : networkName;
        this.networkPassword = networkPassword == null ? "" : networkPassword;
        this.virtualPort = virtualPort;
        this.vip = vip;
    }

    void start() {
        Thread.startVirtualThread(this::run);
    }

    private void run() {
        while (!closed) {
            WebSocketChannel ws = null;
            try {
                ws = WebSocketChannel.connect(url);
                control = ws;
                register(ws, Relay.ROLE_HOST_V2);
                startUpdates(ws);
                var in = new DataInputStream(ws.input());
                while (!closed) {
                    int type = in.readUnsignedByte();
                    if (type == Relay.JOIN_REQUEST) {
                        String id = in.readUTF();
                        Thread.startVirtualThread(() -> attach(id));
                    } else if (type == Relay.ERROR) {
                        System.err.println("DABOIS relay: " + in.readUTF());
                    }
                }
            } catch (IOException | RuntimeException e) {
                if (!closed && ws == null) System.err.println("DABOIS relay unavailable: " + e.getMessage());
            } finally {
                control = null;
                if (ws != null) Link.close(ws);
            }
            if (!closed) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void startUpdates(WebSocketChannel ws) {
        Thread.startVirtualThread(() -> {
            while (!closed && !ws.isClosed()) {
                try {
                    Thread.sleep(5_000);
                    if (closed || ws.isClosed()) return;
                    register(ws, Relay.ROLE_UPDATE_V2);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException e) {
                    Link.close(ws);
                    return;
                }
            }
        });
    }

    private void register(WebSocketChannel ws, int role) throws IOException {
        String player = codes.player();
        String admin = codes.admin();
        String currentVip = vip == null ? "" : vip.get();
        if (currentVip == null) currentVip = "";
        final String hostVip = currentVip.strip();
        Relay.send(ws, out -> {
            out.writeByte(role);
            if (role == Relay.ROLE_HOST_V2) {
                out.writeUTF(name == null ? "DABOIS" : name);
                out.writeUTF(fingerprint);
                out.writeInt(voicePort);
            }
            out.writeUTF(player == null ? "" : player);
            out.writeUTF(admin == null ? "" : admin);
            if (role == Relay.ROLE_HOST_V2) {
                out.writeUTF(hostVip);
                out.writeUTF(networkName);
                out.writeUTF(networkPassword);
                out.writeInt(virtualPort);
            } else if (role == Relay.ROLE_UPDATE_V2) {
                out.writeUTF(hostVip);
            }
        });
    }

    private void attach(String id) {
        try (WebSocketChannel ws = WebSocketChannel.connect(url);
             Socket tcp = Link.connect(targetHost, targetPort)) {
            Relay.send(ws, out -> {
                out.writeByte(Relay.JOIN_ATTACH);
                out.writeUTF(id);
            });
            Thread downstream = Thread.startVirtualThread(() -> pipe(ws, tcp));
            pipe(tcp, ws);
            try {
                downstream.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } catch (IOException | RuntimeException ignored) {
            // The requesting player sees the connection close.
        }
    }

    private static void pipe(WebSocketChannel ws, Socket tcp) {
        try {
            ws.input().transferTo(tcp.getOutputStream());
        } catch (IOException ignored) {
            // The tunnel ended.
        } finally {
            Link.close(ws);
            Link.close(tcp);
        }
    }

    private static void pipe(Socket tcp, WebSocketChannel ws) {
        try {
            tcp.getInputStream().transferTo(ws.output());
        } catch (IOException ignored) {
            // The tunnel ended.
        } finally {
            Link.close(ws);
            Link.close(tcp);
        }
    }

    @Override
    public void close() {
        closed = true;
        WebSocketChannel ws = control;
        if (ws != null) Link.close(ws);
    }
}
