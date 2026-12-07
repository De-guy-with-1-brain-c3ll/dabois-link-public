package link.dabois;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class GitHubUpdatesTest {
    private static final String PREFIX = "https://github.com/De-guy-with-1-brain-c3ll/dabois-link-public/releases/download/";

    public static void main(String[] args) throws Exception {
        String releases = "[" + release("v0.7.2", "dabois-link.jar", PREFIX, false) + ","
                + release("v0.7.9", "dabois-link.jar", "https://example.com/", false) + ","
                + release("v0.8.0", "dabois-link-paper.jar", PREFIX, false) + ","
                + release("v0.9.0", "dabois-link.jar", PREFIX, true) + "]";
        var client = GitHubUpdates.select(releases, "0.7.0", GitHubUpdates.Kind.FABRIC);
        var server = GitHubUpdates.select(releases, "0.7.0", GitHubUpdates.Kind.PAPER);
        check(client != null && client.version().equals("0.7.2"), "Wrong Fabric release selected");
        check(server != null && server.version().equals("0.8.0"), "Wrong Paper release selected");
        check(GitHubUpdates.select(releases, "0.8.0", GitHubUpdates.Kind.FABRIC) == null, "Downgrade accepted");
        String tags = PREFIX.replace("/download/", "/tag/");
        String feed = "<feed><entry><link href=\"" + tags + "v0.7.10\"/></entry><entry><link href=\""
                + tags + "v0.7.2\"/></entry><entry><link href=\"https://other.example/releases/tag/v9.9.9\"/></entry></feed>";
        check(GitHubUpdates.releaseTags(feed, "0.7.0").equals(java.util.List.of("v0.7.10", "v0.7.2")),
                "The public release feed accepted a wrong repository or ordered tags incorrectly");
        check("a".repeat(64).equals(GitHubUpdates.assetDigest("a".repeat(64) + "  dabois-link.jar\n"
                + "b".repeat(64) + "  dabois-link-paper.jar", GitHubUpdates.Kind.FABRIC)), "Wrong fallback checksum selected");

        Path temp = Files.createTempDirectory(Path.of("."), "github-update-test-");
        Path installed = temp.resolve("installed.jar");
        Path release = temp.resolve("release.jar");
        Path staged = temp.resolve("staged.pending");
        writeFabric(installed, "0.7.0", "test-invite");
        writeFabric(release, "0.7.2", null);
        GitHubUpdates.preserveInvite(installed, release, staged);
        check(GitHubUpdates.version(staged, GitHubUpdates.Kind.FABRIC).equals("0.7.2"), "Staged version is wrong");
        try (var jar = new ZipFile(staged.toFile()); var input = jar.getInputStream(jar.getEntry(HostSetup.INVITE))) {
            check(new String(input.readAllBytes(), StandardCharsets.UTF_8).equals("test-invite"), "Invite was lost or changed");
        }

        String stale = ReleaseInstaller.sha256(release);
        String original = ReleaseInstaller.sha256(installed);
        String updated = ReleaseInstaller.sha256(staged);
        try {
            ReleaseInstaller.main(arguments(installed, staged, stale, updated));
            throw new AssertionError("The installer accepted a stale installed JAR digest");
        } catch (java.io.IOException expected) {
            check(original.equals(ReleaseInstaller.sha256(installed)), "Failed update changed the live JAR");
        }
        GitHubUpdates.preserveInvite(installed, release, staged);
        String stagedDigest = ReleaseInstaller.sha256(staged);
        ReleaseInstaller.main(arguments(installed, staged, original, stagedDigest));
        check(stagedDigest.equals(ReleaseInstaller.sha256(installed)), "Verified update was not installed");
        System.out.println("PASS: GitHub asset selection, digest safeguards, invite preservation and atomic replacement.");
    }

    private static String[] arguments(Path installed, Path staged, String previous, String next) {
        return new String[]{Long.toString(ProcessHandle.current().pid()), Instant.EPOCH.toString(), installed.toString(),
                staged.toString(), previous, next};
    }

    private static String release(String tag, String asset, String host, boolean draft) {
        return """
                {"tag_name":"%s","draft":%b,"prerelease":false,"assets":[{"name":"%s","size":120,
                 "digest":"sha256:%s","browser_download_url":"%s%s/%s"}]}
                """.formatted(tag, draft, asset, "a".repeat(64), host, tag, asset);
    }

    private static void writeFabric(Path file, String version, String invite) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            zip.write("""
                    {"id":"dabois_link","version":"%s","depends":{"minecraft":"26.3"}}
                    """.formatted(version).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            if (invite != null) {
                zip.putNextEntry(new ZipEntry(HostSetup.INVITE));
                zip.write(invite.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
