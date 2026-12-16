package link.dabois;

import java.net.DatagramPacket;
import java.net.InetAddress;

public final class DiscoveryTest {
    public static void main(String[] args) throws Exception {
        String fingerprint = "a".repeat(64);
        byte[] payload = Discovery.encode("Test world", 25576, 24454, fingerprint);
        var packet = new DatagramPacket(payload, payload.length, InetAddress.getByName("127.0.0.1"), Discovery.PORT);
        var server = Discovery.receive(packet);
        check(server != null, "valid beacon rejected");
        check(server.name().equals("Test world") && server.port() == 25576 && server.voicePort() == 24454
                && server.fingerprint().equals(fingerprint) && server.host().equals("127.0.0.1"), "beacon fields lost");

        byte[] bad = payload.clone();
        bad[0] ^= 1;
        check(Discovery.receive(new DatagramPacket(bad, bad.length, InetAddress.getByName("127.0.0.1"), Discovery.PORT)) == null,
                "wrong magic accepted");
        byte[] trailing = java.util.Arrays.copyOf(payload, payload.length + 1);
        check(Discovery.receive(new DatagramPacket(trailing, trailing.length, InetAddress.getByName("127.0.0.1"), Discovery.PORT)) == null,
                "trailing data accepted");

        try (Discovery.Listener listener = new Discovery.Listener();
             var beacon = Discovery.announce("Loopback", 25576, 0, fingerprint, null)) {
            Discovery.Server found = null;
            long deadline = System.currentTimeMillis() + 5000;
            while (found == null && System.currentTimeMillis() < deadline) {
                found = listener.next();
            }
            check(found != null && found.name().equals("Loopback") && found.port() == 25576, "announced beacon not received");
        }
        System.out.println("Discovery test passed.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
