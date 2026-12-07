package link.dabois;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

public final class PaperPairingTest {
    public static void main(String[] args) throws IOException {
        var invite = Guest.Invite.packaged();
        String player = Link.secret();
        String owner = Link.secret();
        String playerName = "Player" + player.substring(0, 6);
        String ownerName = "Owner" + owner.substring(0, 6);
        Guest.request(invite, playerName, args[0], player);
        if (admin(invite, player, "{\"action\":\"pairing-codes\"}").ok()) {
            throw new AssertionError("A normal player could read pairing codes.");
        }
        Guest.request(invite, ownerName, args[1], owner);
        Result codes = admin(invite, owner, "{\"action\":\"pairing-codes\"}");
        if (!codes.ok() || !codes.body().contains(args[0]) || codes.body().contains(args[1])) {
            throw new AssertionError("Paper failed to return the current player and rotated administrator codes.");
        }
        Result difficulty = admin(invite, owner, "{\"action\":\"difficulty\",\"difficulty\":\"hard\"}");
        if (!difficulty.ok() || !difficulty.body().contains("\"difficulty\":\"hard\"")) {
            throw new AssertionError("The paired administrator could not change Paper difficulty.");
        }
        requireAdmin(invite, owner, "{\"action\":\"role\",\"player\":\"" + playerName + "\",\"role\":\"2\"}");
        requireAdmin(invite, owner, "{\"action\":\"role\",\"player\":\"" + playerName + "\",\"role\":\"0\"}");
        requireAdmin(invite, owner, "{\"action\":\"ban\",\"player\":\"" + playerName + "\",\"reason\":\"Paper test\"}");
        requireAdmin(invite, owner, "{\"action\":\"pardon\",\"player\":\"" + playerName + "\"}");
        requireAdmin(invite, owner, "{\"action\":\"settings\",\"settings\":{\"motd\":\"Paper test\"}}");
        requireAdmin(invite, owner, "{\"action\":\"discard\"}");
        System.out.println("PASS: Paper pairing, code access, difficulty, operator levels, bans and settings.");
    }

    private static void requireAdmin(Guest.Invite invite, String token, String payload) throws IOException {
        Result result = admin(invite, token, payload);
        if (!result.ok()) throw new AssertionError("Paper rejected " + payload + ": " + result.body());
    }

    private static Result admin(Guest.Invite invite, String token, String payload) throws IOException {
        try (var socket = Guest.tls(invite)) {
            var out = new DataOutputStream(socket.getOutputStream());
            out.writeInt(Link.MAGIC);
            out.writeByte(Link.ADMIN);
            out.writeUTF(token);
            out.writeUTF(payload);
            var in = new DataInputStream(socket.getInputStream());
            return new Result(in.readBoolean(), in.readUTF());
        }
    }

    private record Result(boolean ok, String body) {}
}
