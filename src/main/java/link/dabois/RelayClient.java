package link.dabois;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketOption;
import java.util.Set;

final class RelayClient {
    record Resolved(String fingerprint, int voicePort, String name, String vip, String networkName,
                    String networkPassword, int virtualPort) {}

    private RelayClient() {}

    static Resolved resolve(String relayUrl, String code) throws IOException {
        WebSocketChannel ws = WebSocketChannel.connect(relayUrl);
        try {
            Relay.send(ws, out -> {
                out.writeByte(Relay.ROLE_LOOKUP);
                out.writeUTF(code == null ? "" : code.strip().toLowerCase(java.util.Locale.ROOT));
            });
            var in = new DataInputStream(ws.input());
            int type = in.readUnsignedByte();
            if (type == Relay.ERROR) throw new IOException(in.readUTF());
            if (type != Relay.META_V2) throw new IOException("Unexpected relay response.");
            return new Resolved(in.readUTF(), in.readInt(), in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF(), in.readInt());
        } finally {
            ws.close();
        }
    }

    static Socket connectFingerprint(String relayUrl, String fingerprint) throws IOException {
        WebSocketChannel ws = WebSocketChannel.connect(relayUrl);
        try {
            open(ws, fingerprint);
            return new TunnelSocket(ws);
        } catch (IOException e) {
            ws.close();
            throw e;
        }
    }

    private static Resolved open(WebSocketChannel ws, String key) throws IOException {
        Relay.send(ws, out -> {
            out.writeByte(Relay.ROLE_CLIENT);
            out.writeUTF(key == null ? "" : key.strip().toLowerCase(java.util.Locale.ROOT));
        });
        var in = new DataInputStream(ws.input());
        int type = in.readUnsignedByte();
        if (type == Relay.ERROR) throw new IOException(in.readUTF());
        if (type != Relay.META) throw new IOException("Unexpected relay response.");
        String fingerprint = in.readUTF();
        int voicePort = in.readInt();
        String name = in.readUTF();
        return new Resolved(fingerprint, voicePort, name, "", "", "", 0);
    }

    private static final class TunnelSocket extends Socket {
        private final WebSocketChannel ws;
        private volatile int soTimeout;

        TunnelSocket(WebSocketChannel ws) {
            this.ws = ws;
        }

        @Override public InputStream getInputStream() {
            return ws.input();
        }

        @Override public OutputStream getOutputStream() {
            return ws.output();
        }

        @Override public void close() {
            ws.close();
        }

        @Override public boolean isClosed() {
            return ws.isClosed();
        }

        @Override public boolean isConnected() {
            return !ws.isClosed();
        }

        @Override public boolean isBound() {
            return true;
        }

        @Override public void setSoTimeout(int timeout) {
            soTimeout = timeout;
        }

        @Override public int getSoTimeout() {
            return soTimeout;
        }

        @Override public void setTcpNoDelay(boolean on) { }

        @Override public boolean getTcpNoDelay() {
            return true;
        }

        @Override public void setKeepAlive(boolean on) { }

        @Override public boolean getKeepAlive() {
            return true;
        }

        @Override public void shutdownInput() { }

        @Override public void shutdownOutput() { }

        @Override public InetAddress getInetAddress() {
            try { return InetAddress.getLoopbackAddress(); } catch (Exception e) { return null; }
        }

        @Override public InetAddress getLocalAddress() {
            try { return InetAddress.getLoopbackAddress(); } catch (Exception e) { return null; }
        }

        @Override public int getPort() {
            return 443;
        }

        @Override public SocketAddress getRemoteSocketAddress() {
            return new java.net.InetSocketAddress(getInetAddress(), 443);
        }

        @Override public <T> Socket setOption(SocketOption<T> name, T value) {
            return this;
        }

        @Override public <T> T getOption(SocketOption<T> name) {
            return null;
        }

        @Override public Set<SocketOption<?>> supportedOptions() {
            return Set.of();
        }
    }
}
