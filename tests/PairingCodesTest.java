package link.dabois;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class PairingCodesTest {
    public static void main(String[] args) throws IOException {
        Path config = Files.createTempDirectory(Path.of("."), "pairing-codes-");
        Path pairs = config.resolve("players.properties");
        Path administrators = config.resolve("superoperators.properties");
        var invitations = new Invitations(pairs);
        String playerCode = invitations.code();
        String adminCode = invitations.administratorCode();
        String player = Link.secret();
        String impersonator = Link.secret();
        String direct = DirectCode.encode("26.134.82.17", playerCode);
        String wrong = playerCode.equals("0000") ? "0001" : "0000";
        rejects(() -> invitations.pair("TestPlayer", wrong, player, false));
        invitations.pair("TestPlayer", DirectCode.decode(direct).pin(), player, false);
        rejects(() -> invitations.claimAdministrator("TestPlayer", playerCode, player));
        rejects(() -> invitations.claimAdministrator("TestPlayer", adminCode, impersonator));
        if (Files.exists(administrators)) throw new AssertionError("A denied claim granted administrator access.");
        invitations.claimAdministrator("TestPlayer", adminCode, player);
        if (!"TestPlayer".equals(Link.read(administrators).getProperty(Invitations.fingerprint(player)))) {
            throw new AssertionError("The legitimate pairing did not get administrator access.");
        }
        rejects(() -> invitations.claimAdministrator("OtherPlayer", adminCode, impersonator));
        String next = invitations.administratorCode();
        if (next.equals(adminCode)) throw new AssertionError("The used code was not replaced.");
        invitations.claimAdministrator("OtherPlayer", next, impersonator);
        if (!"OtherPlayer".equals(new Invitations(pairs).authenticate(impersonator))) {
            throw new AssertionError("A first-time administrator could not reconnect as a player.");
        }
        System.out.println("PASS: separate codes, paired identity, one-time administrator redemption and reconnect.");
    }

    private static void rejects(Attempt attempt) throws IOException {
        try {
            attempt.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Unexpected administrator access.");
    }

    @FunctionalInterface
    private interface Attempt {
        void run() throws IOException;
    }
}
