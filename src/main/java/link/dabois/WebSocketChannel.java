package link.dabois;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

final class WebSocketChannel implements Closeable {
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_FRAME = 1 << 20;
    private static final int WRITE_CHUNK = 16 * 1024;

    private final Socket socket;
    private final InputStream rawIn;
    private final OutputStream rawOut;
    private final boolean maskWrites;
    private final Object writeLock = new Object();
    private final InputStream input = new MessageInput();
    private final OutputStream output = new MessageOutput();
    private volatile boolean closed;
    private byte[] pending;
    private int pendingOffset;

    private WebSocketChannel(Socket socket, InputStream rawIn, OutputStream rawOut, boolean maskWrites) {
        this.socket = socket;
        this.rawIn = rawIn;
        this.rawOut = rawOut;
        this.maskWrites = maskWrites;
    }

    static WebSocketChannel connect(String url) throws IOException {
        URI uri = URI.create(url);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean secure = scheme.equals("wss");
        if (!secure && !scheme.equals("ws")) throw new IOException("Relay URL must start with wss:// or ws://.");
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new IOException("Relay URL has no host.");
        int port = uri.getPort() > 0 ? uri.getPort() : secure ? 443 : 80;
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 10_000);
            socket.setTcpNoDelay(true);
            if (secure) {
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                        .createSocket(socket, host, port, true);
                ssl.setEnabledProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
                ssl.startHandshake();
                socket = ssl;
            }
            socket.setSoTimeout(0);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String key = Base64.getEncoder().encodeToString(randomBytes(16));
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) path = "/";
            if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
            String request = "GET " + path + " HTTP/1.1\r\nHost: " + host
                    + (uri.getPort() > 0 ? ":" + uri.getPort() : "") + "\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\n\r\n";
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String headers = readHeaders(in);
            String[] lines = headers.split("\r\n");
            if (lines.length == 0 || !lines[0].contains(" 101 ")) {
                throw new IOException("Relay refused the WebSocket connection.");
            }
            String accept = null;
            for (String line : lines) {
                int colon = line.indexOf(':');
                if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase("Sec-WebSocket-Accept")) {
                    accept = line.substring(colon + 1).trim();
                }
            }
            String expected = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
            if (!expected.equals(accept)) throw new IOException("Relay WebSocket handshake failed.");
            WebSocketChannel channel = new WebSocketChannel(socket, in, out, true);
            channel.keepAlive();
            return channel;
        } catch (IOException | RuntimeException e) {
            Link.close(socket);
            if (e instanceof IOException io) throw io;
            throw new IOException("Could not connect to the relay: " + e.getMessage(), e);
        } catch (Exception e) {
            Link.close(socket);
            throw new IOException("Could not connect to the relay.", e);
        }
    }

    static String readRawHeaders(InputStream in) throws IOException {
        return readHeaders(in);
    }

    static Map<String, String> readRequestHeaders(InputStream in) throws IOException {
        String headers = readHeaders(in);
        String[] lines = headers.split("\r\n");
        if (lines.length == 0) throw new IOException("Empty HTTP request.");
        var result = new LinkedHashMap<String, String>();
        result.put(":request", lines[0]);
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) result.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                    lines[i].substring(colon + 1).trim());
        }
        return result;
    }

    static WebSocketChannel accept(Socket socket, InputStream in, OutputStream out, String headers) throws IOException {
        String key = null;
        boolean upgrade = false;
        for (String line : headers.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            if (name.equals("sec-websocket-key")) key = value;
            if (name.equals("upgrade") && value.equalsIgnoreCase("websocket")) upgrade = true;
        }
        if (!upgrade || key == null) throw new IOException("Expected a WebSocket upgrade request.");
        String accept;
        try {
            accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        String response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(response.getBytes(StandardCharsets.US_ASCII));
        out.flush();
        WebSocketChannel channel = new WebSocketChannel(socket, in, out, false);
        channel.keepAlive();
        return channel;
    }

    private static String readHeaders(InputStream in) throws IOException {
        var bytes = new ByteArrayOutputStream();
        int matched = 0;
        while (bytes.size() < 32_768) {
            int b = in.read();
            if (b < 0) throw new EOFException("Connection closed during the WebSocket handshake.");
            bytes.write(b);
            if ((matched == 0 || matched == 2) && b == '\r') matched++;
            else if ((matched == 1 || matched == 3) && b == '\n') matched++;
            else matched = b == '\r' ? 1 : 0;
            if (matched == 4) break;
        }
        return bytes.toString(StandardCharsets.ISO_8859_1);
    }

    private void keepAlive() {
        Thread.startVirtualThread(() -> {
            while (!closed) {
                try {
                    Thread.sleep(20_000);
                    if (!closed) writeFrame(0x9, new byte[0], 0, 0);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    InputStream input() {
        return input;
    }

    OutputStream output() {
        return output;
    }

    boolean isClosed() {
        return closed;
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private synchronized void writeFrame(int opcode, byte[] data, int offset, int length) throws IOException {
        if (closed) throw new IOException("The relay connection is closed.");
        synchronized (writeLock) {
            int first = 0x80 | opcode;
            rawOut.write(first);
            int maskBit = maskWrites ? 0x80 : 0;
            if (length <= 125) {
                rawOut.write(maskBit | length);
            } else if (length <= 65_535) {
                rawOut.write(maskBit | 126);
                rawOut.write((length >>> 8) & 0xff);
                rawOut.write(length & 0xff);
            } else {
                rawOut.write(maskBit | 127);
                long size = length;
                for (int shift = 56; shift >= 0; shift -= 8) rawOut.write((int) ((size >>> shift) & 0xff));
            }
            if (maskWrites) {
                byte[] mask = randomBytes(4);
                rawOut.write(mask);
                writeMasked(data, offset, length, mask);
            } else {
                rawOut.write(data, offset, length);
            }
            rawOut.flush();
        }
    }

    private void writeMasked(byte[] data, int offset, int length, byte[] mask) throws IOException {
        byte[] buffer = new byte[Math.min(length, 4096)];
        for (int done = 0; done < length; ) {
            int count = Math.min(buffer.length, length - done);
            for (int i = 0; i < count; i++) {
                buffer[i] = (byte) (data[offset + done + i] ^ mask[(done + i) & 3]);
            }
            rawOut.write(buffer, 0, count);
            done += count;
        }
    }

    private byte[] readFrame() throws IOException {
        int first = rawIn.read();
        if (first < 0) return null;
        int opcode = first & 0x0f;
        int second = rawIn.read();
        if (second < 0) return null;
        boolean masked = (second & 0x80) != 0;
        long length = second & 0x7f;
        if (length == 126) {
            length = ((long) readByte() << 8) | readByte();
        } else if (length == 127) {
            length = 0;
            for (int i = 0; i < 8; i++) length = (length << 8) | readByte();
        }
        if (length < 0 || length > MAX_FRAME) throw new IOException("Relay frame too large.");
        byte[] mask = masked ? readBytes(4) : null;
        byte[] payload = readBytes((int) length);
        if (masked) {
            for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
        }
        return readNext(opcode, payload);
    }

    private byte[] readNext(int opcode, byte[] payload) throws IOException {
        while (true) {
            if (opcode == 0x8) {
                closeQuietly();
                return null;
            }
            if (opcode == 0x9) {
                try { writeFrame(0xA, payload, 0, payload.length); } catch (IOException ignored) { }
                int next = rawIn.read();
                if (next < 0) return null;
                int nextOpcode = next & 0x0f;
                payload = readPayload(next);
                opcode = nextOpcode;
                continue;
            }
            if (opcode == 0xA) {
                int next = rawIn.read();
                if (next < 0) return null;
                int nextOpcode = next & 0x0f;
                payload = readPayload(next);
                opcode = nextOpcode;
                continue;
            }
            return payload;
        }
    }

    private byte[] readPayload(int first) throws IOException {
        int second = rawIn.read();
        if (second < 0) throw new EOFException();
        boolean masked = (second & 0x80) != 0;
        long length = second & 0x7f;
        if (length == 126) length = ((long) readByte() << 8) | readByte();
        else if (length == 127) {
            length = 0;
            for (int i = 0; i < 8; i++) length = (length << 8) | readByte();
        }
        byte[] mask = masked ? readBytes(4) : null;
        byte[] payload = readBytes((int) Math.min(length, MAX_FRAME));
        if (masked) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
        return payload;
    }

    private byte[] readBytes(int length) throws IOException {
        byte[] bytes = new byte[length];
        int read = 0;
        while (read < length) {
            int count = rawIn.read(bytes, read, length - read);
            if (count < 0) {
                closeQuietly();
                throw new EOFException("Relay connection closed.");
            }
            read += count;
        }
        return bytes;
    }

    private int readByte() throws IOException {
        int value = rawIn.read();
        if (value < 0) throw new EOFException();
        return value;
    }

    private void closeQuietly() {
        if (closed) return;
        closed = true;
        Link.close(socket);
    }

    @Override
    public void close() {
        if (!closed) {
            try { writeFrame(0x8, new byte[0], 0, 0); } catch (IOException ignored) { }
        }
        closeQuietly();
    }

    private final class MessageInput extends InputStream {
        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int count = read(one, 0, 1);
            return count < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) return 0;
            while (pending == null || pendingOffset >= pending.length) {
                pending = readFrame();
                pendingOffset = 0;
                if (pending == null) return -1;
            }
            int count = Math.min(length, pending.length - pendingOffset);
            System.arraycopy(pending, pendingOffset, buffer, offset, count);
            pendingOffset += count;
            return count;
        }
    }

    private final class MessageOutput extends OutputStream {
        @Override
        public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] buffer, int offset, int length) throws IOException {
            for (int done = 0; done < length; ) {
                int count = Math.min(WRITE_CHUNK, length - done);
                writeFrame(0x2, buffer, offset + done, count);
                done += count;
            }
        }

        @Override
        public void flush() {
            // Each write is flushed as its own WebSocket frame.
        }
    }
}
