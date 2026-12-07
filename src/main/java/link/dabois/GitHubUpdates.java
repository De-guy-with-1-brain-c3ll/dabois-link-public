package link.dabois;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

final class GitHubUpdates {
    private static final String REPOSITORY = "De-guy-with-1-brain-c3ll/dabois-link-public";
    private static final URI RELEASES = URI.create("https://api.github.com/repos/" + REPOSITORY + "/releases?per_page=15");
    private static final URI RELEASE_FEED = URI.create("https://github.com/" + REPOSITORY + "/releases.atom");
    private static final String TAG_PREFIX = "https://github.com/" + REPOSITORY + "/releases/tag/";
    private static final long MAX_JAR = 64L * 1024 * 1024;
    private static final long CHECK_INTERVAL = Duration.ofMinutes(30).toNanos();
    private static final Set<String> DOWNLOAD_HOSTS = Set.of("github.com", "release-assets.githubusercontent.com",
            "objects.githubusercontent.com");

    enum Kind {
        FABRIC("dabois-link.jar"), PAPER("dabois-link-paper.jar");
        final String asset;

        Kind(String asset) {
            this.asset = asset;
        }
    }

    record Release(String version, URI download, long size, String digest, boolean preview) {}
    record State(String status, boolean available, boolean busy, boolean restartRequired) {}

    private static final class HttpFailure extends IOException {
        private final int status;

        HttpFailure(int status) {
            super("GitHub returned HTTP " + status + ". Try again later.");
            this.status = status;
        }
    }

    private final Path installed;
    private final Path data;
    private final Kind kind;
    private final String restartTarget;
    private Release release;
    private long lastCheck;
    private State state = new State("Ready to check GitHub releases.", false, false, false);
    private Process installer;

    GitHubUpdates(Path installed, Path data, Kind kind, String restartTarget) {
        this.installed = installed;
        this.data = data;
        this.kind = kind;
        this.restartTarget = restartTarget;
    }

    synchronized State state() {
        if (installer != null && !installer.isAlive()) {
            installer = null;
            state = new State("The installer stopped before applying the update. Check the installer log.",
                    release != null, false, false);
        }
        return state;
    }

    synchronized State check(boolean refresh) {
        State current = state();
        long now = System.nanoTime();
        if (current.busy || current.restartRequired || (!refresh && lastCheck != 0 && now - lastCheck < CHECK_INTERVAL)) {
            return current;
        }
        lastCheck = now;
        state = new State("Checking GitHub for updates…", false, true, false);
        Thread.startVirtualThread(() -> {
            try {
                String version = version(installed, kind);
                Release newest;
                try {
                    newest = select(readText(RELEASES, Set.of("api.github.com"), 1_048_576), version, kind);
                } catch (IOException | RuntimeException apiError) {
                    newest = fromReleaseFeed(version, kind);
                }
                completeCheck(version, newest);
            } catch (IOException | RuntimeException e) {
                fail(e);
            }
        });
        return state;
    }

    private synchronized void completeCheck(String installedVersion, Release newest) {
        release = newest;
        state = newest == null
                ? new State("DABOIS Link " + installedVersion + " is up to date.", false, false, false)
                : new State((newest.preview ? "Preview " : "Version ") + newest.version + " is available.", true, false, false);
    }

    synchronized State stage() {
        State current = state();
        if (!current.available || current.busy || current.restartRequired || release == null) return current;
        Release selected = release;
        state = new State("Downloading and verifying " + selected.version + "…", false, true, false);
        Thread.startVirtualThread(() -> {
            try {
                var worker = prepare(selected);
                synchronized (this) {
                    installer = worker;
                    state = new State("Update ready. Quit and restart " + restartTarget + ".",
                            false, false, true);
                }
            } catch (IOException | RuntimeException e) {
                fail(e);
            }
        });
        return state;
    }

    private synchronized void fail(Exception e) {
        state = new State(Objects.toString(e.getMessage(), "GitHub update failed."), release != null, false, false);
    }

    private Process prepare(Release selected) throws IOException {
        String oldHash = ReleaseInstaller.sha256(installed);
        if (compare(selected.version, version(installed, kind)) <= 0) throw new IOException("This update is already installed.");
        Link.secureDirectory(data);
        Path work = Files.createTempDirectory(data, "github-release-");
        Path download = work.resolve("release.bin");
        Path staged = Files.createTempFile(installed.getParent(), ".dabois-link-", ".pending");
        boolean pending = false;
        try {
            var response = connect(selected.download, DOWNLOAD_HOSTS);
            try (var input = response.getInputStream(); var output = Files.newOutputStream(download)) {
                byte[] buffer = new byte[64 * 1024];
                long bytes = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    bytes += count;
                    if (bytes > (selected.size > 0 ? selected.size : MAX_JAR)) throw new IOException("The GitHub asset exceeded the permitted size.");
                    output.write(buffer, 0, count);
                }
                if (bytes == 0 || (selected.size > 0 && bytes != selected.size)) throw new IOException("The GitHub download was incomplete.");
            } finally {
                response.disconnect();
            }
            if (!selected.digest.equals(ReleaseInstaller.sha256(download))) {
                throw new IOException("The download does not match the GitHub SHA-256 digest.");
            }
            if (!selected.version.equals(version(download, kind))) {
                throw new IOException("The download contains an incompatible DABOIS Link version.");
            }
            preserveInvite(installed, download, staged);
            Process worker = launch(work, staged, oldHash);
            pending = true;
            return worker;
        } finally {
            Files.deleteIfExists(download);
            if (!pending) Files.deleteIfExists(staged);
        }
    }

    private Process launch(Path work, Path staged, String previousDigest) throws IOException {
        String helper = "link/dabois/ReleaseInstaller.class";
        Path executable = work.resolve(helper);
        Files.createDirectories(executable.getParent());
        try (var script = ReleaseInstaller.class.getResourceAsStream("/" + helper)) {
            if (script == null) throw new IOException("The release installer is missing.");
            Files.copy(script, executable);
        }
        var process = ProcessHandle.current();
        String start = process.info().startInstant().orElseThrow(() ->
                new IOException("Could not identify the running JVM.")).toString();
        Path java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "javaw.exe" : "java");
        return new ProcessBuilder(java.toString(), "-cp", work.toString(), ReleaseInstaller.class.getName(),
                Long.toString(process.pid()), start, installed.toString(), staged.toString(), previousDigest,
                ReleaseInstaller.sha256(staged)).redirectErrorStream(true)
                .redirectOutput(work.resolve("result.log").toFile()).start();
    }

    static Release select(String json, String installed, Kind kind) {
        Release newest = null;
        for (JsonElement entry : JsonParser.parseString(json).getAsJsonArray()) {
            JsonObject item = entry.getAsJsonObject();
            if (item.get("draft").getAsBoolean()) continue;
            String tag = item.get("tag_name").getAsString();
            if (!tag.matches("v[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}") || compare(tag.substring(1), installed) <= 0) continue;
            String candidate = tag.substring(1);
            if (newest != null && compare(candidate, newest.version) <= 0) continue;
            for (JsonElement assetEntry : item.getAsJsonArray("assets")) {
                var asset = assetEntry.getAsJsonObject();
                if (!kind.asset.equals(asset.get("name").getAsString()) || !asset.has("digest") || asset.get("digest").isJsonNull()) continue;
                String digest = asset.get("digest").getAsString();
                long size = asset.get("size").getAsLong();
                URI expected = asset(tag, kind.asset);
                if (size > 0 && size <= MAX_JAR && digest.matches("sha256:[a-f0-9]{64}")
                        && expected.toString().equals(asset.get("browser_download_url").getAsString())) {
                    newest = new Release(candidate, expected, size, digest.substring(7), item.get("prerelease").getAsBoolean());
                }
            }
        }
        return newest;
    }

    private static URI asset(String tag, String filename) {
        return URI.create("https://github.com/" + REPOSITORY + "/releases/download/" + tag + "/" + filename);
    }

    private static Release fromReleaseFeed(String installed, Kind kind) throws IOException {
        String feed = readText(RELEASE_FEED, Set.of("github.com"), 1_048_576);
        for (String tag : releaseTags(feed, installed)) {
            try {
                String checksums = readText(asset(tag, "SHA256SUMS.txt"), DOWNLOAD_HOSTS, 16384);
                String digest = assetDigest(checksums, kind);
                if (digest != null) return new Release(tag.substring(1), asset(tag, kind.asset), 0, digest, false);
            } catch (HttpFailure error) {
                if (error.status != 404) throw error;
            }
        }
        return null;
    }

    static List<String> releaseTags(String feed, String installed) throws IOException {
        var factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        var versions = new ArrayList<String>();
        try {
            var input = factory.createXMLStreamReader(new java.io.StringReader(feed));
            try {
                while (input.hasNext()) {
                    if (input.next() != XMLStreamConstants.START_ELEMENT || !input.getLocalName().equals("link")) continue;
                    String href = input.getAttributeValue(null, "href");
                    if (href == null || !href.startsWith(TAG_PREFIX)) continue;
                    String tag = href.substring(TAG_PREFIX.length());
                    if (tag.matches("v[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}") && compare(tag.substring(1), installed) > 0) {
                        versions.add(tag);
                    }
                }
            } finally { input.close(); }
        } catch (XMLStreamException e) {
            throw new IOException("Could not read the GitHub release feed.", e);
        }
        return versions.stream().distinct().sorted((a, b) -> compare(b.substring(1), a.substring(1))).toList();
    }

    static String assetDigest(String checksums, Kind kind) {
        for (String line : checksums.split("\\R")) {
            String[] items = line.strip().split("\\s+", 2);
            if (items.length == 2 && items[0].matches("[a-f0-9]{64}") && items[1].equals(kind.asset)) return items[0];
        }
        return null;
    }

    private static String readText(URI address, Set<String> hosts, int limit) throws IOException {
        var response = connect(address, hosts);
        try (var input = response.getInputStream()) {
            return new String(readLimit(input, limit), StandardCharsets.UTF_8);
        } finally {
            response.disconnect();
        }
    }

    private static int compare(String first, String second) {
        var a = first.split("\\.");
        var b = second.split("\\.");
        for (int i = 0; i < 3; i++) {
            int value = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
            if (value != 0) return value;
        }
        return 0;
    }

    static String version(Path file, Kind kind) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("DABOIS Link is not installed as a replaceable JAR.");
        try (var jar = new ZipFile(file.toFile())) {
            String version;
            if (kind == Kind.PAPER) {
                String metadata = metadata(jar, "plugin.yml");
                if (!metadata.lines().anyMatch("name: DABOISLink"::equals)
                        || !metadata.lines().anyMatch("api-version: '26.3'"::equals)) throw new IOException("Expected the DABOIS Link Paper 26.3 plugin.");
                version = metadata.lines().filter(line -> line.startsWith("version: ")).findFirst().orElse("")
                        .replaceFirst("^version: ", "").strip();
            } else {
                var metadata = JsonParser.parseString(metadata(jar, "fabric.mod.json")).getAsJsonObject();
                if (!"dabois_link".equals(metadata.get("id").getAsString())
                        || !"26.3".equals(metadata.getAsJsonObject("depends").get("minecraft").getAsString())) {
                    throw new IOException("Expected the DABOIS Link Fabric mod for Minecraft 26.3.");
                }
                version = metadata.get("version").getAsString();
            }
            if (!version.matches("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")) throw new IOException("Unsupported DABOIS Link release version.");
            return version;
        }
    }

    private static String metadata(ZipFile jar, String name) throws IOException {
        ZipEntry entry = jar.getEntry(name);
        if (entry == null) throw new IOException("The update is missing " + name + ".");
        try (var input = jar.getInputStream(entry)) {
            return new String(readLimit(input, 8192), StandardCharsets.UTF_8);
        }
    }

    static void preserveInvite(Path installed, Path download, Path staged) throws IOException {
        byte[] invite = null;
        try (var current = new ZipFile(installed.toFile())) {
            var entry = current.getEntry(HostSetup.INVITE);
            if (entry != null) {
                try (var input = current.getInputStream(entry)) { invite = readLimit(input, 8192); }
            }
        }
        try (var offered = new ZipFile(download.toFile())) {
            if (offered.getEntry(HostSetup.INVITE) != null) throw new IOException("GitHub updates must be generic JARs.");
            if (invite == null) {
                Files.copy(download, staged, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return;
            }
            try (var output = new ZipOutputStream(Files.newOutputStream(staged))) {
                for (var entries = offered.entries(); entries.hasMoreElements();) {
                    var entry = entries.nextElement();
                    output.putNextEntry(new ZipEntry(entry.getName()));
                    try (var input = offered.getInputStream(entry)) { input.transferTo(output); }
                    output.closeEntry();
                }
                output.putNextEntry(new ZipEntry(HostSetup.INVITE));
                output.write(invite);
                output.closeEntry();
            }
        }
    }

    private static byte[] readLimit(InputStream input, int limit) throws IOException {
        byte[] bytes = input.readNBytes(limit + 1);
        if (bytes.length > limit) throw new IOException("The update metadata is too large.");
        return bytes;
    }

    private static HttpURLConnection connect(URI address, Set<String> hosts) throws IOException {
        for (int attempt = 0; attempt < 5; attempt++) {
            if (!"https".equals(address.getScheme()) || !hosts.contains(address.getHost()) || address.getUserInfo() != null
                    || (address.getPort() != -1 && address.getPort() != 443)) throw new IOException("Unexpected update download address.");
            var connection = (HttpURLConnection) address.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(12000);
            connection.setRequestProperty("User-Agent", "DABOIS-Link (github.com/" + REPOSITORY + ")");
            int status = connection.getResponseCode();
            if (status == 200) return connection;
            String next = connection.getHeaderField("Location");
            connection.disconnect();
            if (status < 300 || status >= 400 || next == null) throw new HttpFailure(status);
            address = address.resolve(next);
        }
        throw new IOException("Too many redirects from GitHub.");
    }
}
