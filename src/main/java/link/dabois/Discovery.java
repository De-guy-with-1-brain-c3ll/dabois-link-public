package link.dabois;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.LinkedHashSet;
import java.util.Set;

final class Discovery {
    static final int PORT = 25577;
    private static final int MAGIC = 0x44414244;
    private static final byte VERSION = 1;
    private static final int INTERVAL = 1000;

    record Server(String name, String host, int port, String fingerprint, int voicePort) {}

    private Discovery() {}

    static byte[] encode(String name, int port, int voicePort, String fingerprint) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeShort(port);
            out.writeShort(voicePort);
            out.writeUTF(fingerprint);
            out.writeUTF(name);
        }
        return bytes.toByteArray();
    }

    static Server receive(DatagramPacket packet) {
        try (var in = new DataInputStream(new ByteArrayInputStream(packet.getData(), packet.getOffset(), packet.getLength()))) {
            if (in.readInt() != MAGIC || in.readByte() != VERSION) return null;
            int port = in.readUnsignedShort();
            int voicePort = in.readUnsignedShort();
            String fingerprint = in.readUTF();
            String name = in.readUTF();
            if (port < 1 || !fingerprint.matches("[a-f0-9]{64}") || name.isBlank() || name.length() > 64
                    || in.read() != -1) return null;
            InetAddress source = packet.getAddress();
            if (source == null) return null;
            return new Server(name, source.getHostAddress(), port, fingerprint, voicePort);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static Closeable announce(String name, int port, int voicePort, String fingerprint, InetAddress listen)
            throws IOException {
        byte[] payload = encode(name.length() > 64 ? name.substring(0, 64) : name, port, voicePort, fingerprint);
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.setBroadcast(true);
        } catch (SocketException e) {
            socket.close();
            throw e;
        }
        Thread thread = Thread.startVirtualThread(() -> {
            try (socket) {
                while (!socket.isClosed()) {
                    for (InetAddress target : targets(listen)) {
                        try {
                            socket.send(new DatagramPacket(payload, payload.length, target, PORT));
                        } catch (IOException ignored) {
                            // A network without broadcast support still uses the other interfaces.
                        }
                    }
                    try {
                        Thread.sleep(INTERVAL);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        });
        return () -> {
            socket.close();
            thread.interrupt();
        };
    }

    private static Set<InetAddress> targets(InetAddress listen) {
        var targets = new LinkedHashSet<InetAddress>();
        boolean any = listen == null || listen.isAnyLocalAddress();
        boolean loopback = any || listen.isLoopbackAddress();
        try {
            if (loopback) targets.add(InetAddress.getLoopbackAddress());
            var interfaces = NetworkInterface.networkInterfaces();
            for (var network : (Iterable<NetworkInterface>) interfaces::iterator) {
                try {
                    if (!network.isUp() || network.isPointToPoint()) continue;
                    for (InterfaceAddress address : network.getInterfaceAddresses()) {
                        if (!any && !address.getAddress().equals(listen)) continue;
                        if (address.getBroadcast() != null) targets.add(address.getBroadcast());
                    }
                } catch (SocketException ignored) {
                    // Skip interfaces that disappear while announcing.
                }
            }
        } catch (SocketException ignored) {
            // Keep loopback when interface enumeration fails.
        }
        return targets;
    }

    static final class Listener implements Closeable {
        private final DatagramSocket socket;

        Listener() throws IOException {
            socket = new DatagramSocket(null);
            try {
                socket.setReuseAddress(true);
                socket.bind(new java.net.InetSocketAddress(PORT));
                socket.setSoTimeout(1000);
                socket.setBroadcast(true);
            } catch (IOException | RuntimeException e) {
                socket.close();
                throw e instanceof IOException io ? io : new IOException(e);
            }
        }

        Server next() throws IOException {
            byte[] buffer = new byte[512];
            var packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
            } catch (SocketTimeoutException e) {
                return null;
            }
            return receive(packet);
        }

        @Override
        public void close() {
            socket.close();
        }
    }
}
