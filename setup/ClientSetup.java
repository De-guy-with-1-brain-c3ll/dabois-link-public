import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.swing.*;
import javax.swing.filechooser.FileSystemView;
import java.awt.BorderLayout;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.jar.JarFile;

public final class ClientSetup {
    private static final String MOD = "dabois-link.jar";
    private static final Set<String> SKIP = Set.of(".git", "assets", "libraries", "saves", "logs", "mods",
            "node_modules", "cache", "caches", "temp", "runtime", "windows", "$recycle.bin", "system volume information");
    enum Kind { READY, LAUNCHER, PRISM, MODRINTH, CURSEFORGE, MANUAL }

    record Profile(String name, Path root, Path game, Kind kind) {
        @Override public String toString() {
            return name + " · " + (kind == Kind.READY ? "Fabric ready" : kind == Kind.MANUAL ? "Check in launcher"
                    : "Set up Fabric") + " · " + game;
        }
    }

    record Outcome(Path file, String message) {}

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--verify")) {
            if (ClientSetup.class.getResource("/payload/server-mod.jar") == null)
                throw new IllegalStateException("Missing DABOIS Link payload");
            return;
        }
        SwingUtilities.invokeLater(() -> {
            Setup.applyTheme();
            new ClientSetup().start();
        });
    }

    private final JFrame window = new JFrame("DABOIS Link");
    private final JLabel status = new JLabel("Looking for Minecraft profiles…");
    private final JComboBox<Profile> choices = new JComboBox<>();
    private final JButton install = new JButton("Continue");
    private final JButton browse = new JButton("Choose folder");
    private final JButton manual = new JButton("Save mod to Desktop");

    private void start() {
        var panel = new JPanel(new BorderLayout(8, 12));
        panel.setBorder(BorderFactory.createEmptyBorder(18, 18, 18, 18));
        panel.add(status, BorderLayout.NORTH);
        panel.add(choices, BorderLayout.CENTER);
        var buttons = new JPanel();
        for (JButton button : List.of(install, browse, manual)) buttons.add(button);
        panel.add(buttons, BorderLayout.SOUTH);
        install.addActionListener(event -> run((Profile) choices.getSelectedItem()));
        manual.addActionListener(event -> run(null));
        browse.addActionListener(event -> {
            var picker = new JFileChooser();
            picker.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            picker.setFileHidingEnabled(false);
            if (picker.showOpenDialog(window) == JFileChooser.APPROVE_OPTION)
                search(picker.getSelectedFile().toPath());
        });
        window.setContentPane(panel);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        window.setSize(780, 170);
        window.setLocationRelativeTo(null);
        window.setVisible(true);
        search(null);
    }

    private void busy(boolean busy) {
        choices.setEnabled(!busy);
        install.setEnabled(!busy && choices.getItemCount() > 0);
        browse.setEnabled(!busy);
        manual.setEnabled(!busy);
    }

    private void search(Path chosen) {
        busy(true);
        status.setText("Looking for Minecraft profiles…");
        new SwingWorker<List<Profile>, Void>() {
            @Override protected List<Profile> doInBackground() {
                if (chosen == null) return discover(Path.of(System.getProperty("user.home")));
                var matches = new LinkedHashMap<Path, Profile>();
                scan(chosen, 5, 4000, matches);
                return sorted(matches);
            }

            @Override protected void done() {
                try {
                    var found = get();
                    if (found.isEmpty() && chosen == null) {
                        ClientSetup.this.run(null);
                        return;
                    }
                    if (!found.isEmpty()) {
                        choices.removeAllItems();
                        found.forEach(choices::addItem);
                    }
                    status.setText(found.isEmpty() ? "No profile found there. Choose the folder opened by your launcher."
                            : "Select your Minecraft profile. Close Minecraft and its launcher before continuing.");
                    busy(false);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    busy(false);
                } catch (ExecutionException error) {
                    busy(false);
                    status.setText("The search could not finish. Choose a folder or save the mod to your Desktop.");
                }
            }
        }.execute();
    }

    private void run(Profile profile) {
        busy(true);
        status.setText(profile == null ? "Saving dabois-link.jar to your Desktop…" : "Preparing the selected profile…");
        new SwingWorker<Outcome, Void>() {
            @Override protected Outcome doInBackground() throws Exception { return prepare(profile); }
            @Override protected void done() {
                busy(false);
                try {
                    var outcome = get();
                    JOptionPane.showMessageDialog(window, outcome.message + "\n\n" + outcome.file, "DABOIS Link",
                            JOptionPane.INFORMATION_MESSAGE);
                    status.setText("Ready.");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException error) {
                    JOptionPane.showMessageDialog(window, error.getCause().getMessage(), "Setup could not finish",
                            JOptionPane.ERROR_MESSAGE);
                    status.setText("Choose another profile or save the mod to your Desktop.");
                }
            }
        }.execute();
    }

    static List<Profile> discover(Path home) {
        var matches = new LinkedHashMap<Path, Profile>();
        var appData = new LinkedHashSet<Path>();
        appData.add(home);
        appData.add(home.resolve(".local/share"));
        appData.add(home.resolve("Library/Application Support"));
        for (String variable : List.of("APPDATA", "LOCALAPPDATA", "XDG_DATA_HOME")) {
            String value = System.getenv(variable);
            if (value != null && !value.isBlank()) appData.add(Path.of(value));
        }
        appData.add(home.resolve(".var/app/org.prismlauncher.PrismLauncher/data"));
        appData.add(home.resolve(".var/app/com.modrinth.ModrinthApp/data"));
        for (Path base : appData) {
            for (String child : List.of(".minecraft", "minecraft", "PrismLauncher", "MultiMC", "ModrinthApp",
                    "com.modrinth.theseus", "curseforge/minecraft", "CurseForge/Minecraft", "ATLauncher", "HMCL")) {
                Path root = base.resolve(child);
                scan(root, 3, 2500, matches);
                for (String config : List.of("prismlauncher.cfg", "multimc.cfg")) {
                    String custom = configValue(root.resolve(config), "InstanceDir");
                    if (!custom.isBlank()) {
                        try { scan(root.resolve(custom).normalize(), 2, 2500, matches); }
                        catch (InvalidPathException ignored) { }
                    }
                }
            }
        }

        String modrinthDirectory = System.getenv("THESEUS_CONFIG_DIR");
        if (modrinthDirectory != null && !modrinthDirectory.isBlank())
            scan(Path.of(modrinthDirectory), 3, 2500, matches);

        try (var processes = ProcessHandle.allProcesses()) {
            processes.forEach(process -> {
                var info = process.info();
                String[] args = info.arguments().orElseGet(() -> new String[0]);
                for (int i = 0; i + 1 < args.length; i++) {
                    if (args[i].equals("--gameDir")) {
                        try {
                            Path game = Path.of(args[i + 1]);
                            if (game.isAbsolute()) {
                                inspect(game, matches);
                                if (game.getParent() != null) inspect(game.getParent(), matches);
                                if (Arrays.stream(args).anyMatch(arg -> arg.contains("net.fabricmc.loader"))
                                        || Arrays.stream(args).anyMatch(arg -> arg.startsWith("fabric-loader-"))) {
                                    if (Arrays.stream(args).anyMatch(ClientSetup::compatibleId))
                                        add(matches, new Profile(game.getFileName().toString(), game, game, Kind.READY));
                                }
                            }
                        } catch (InvalidPathException ignored) { }
                    }
                }
                info.command().filter(command -> command.toLowerCase(Locale.ROOT)
                        .matches(".*(prism|multimc|hmcl|minecraftlauncher|curseforge|modrinth).*"))
                        .map(Path::of).map(Path::getParent).ifPresent(root -> scan(root, 4, 2000, matches));
            });
        }
        scan(desktop(home), 7, 4500, matches);
        for (String folder : List.of("Downloads", "Downloads", "Documents", "Games", "Applications"))
            scan(home.resolve(folder), 7, 4500, matches);
        scan(home, 5, 8500, matches);
        for (var drive : FileSystems.getDefault().getRootDirectories()) {
            if (System.getProperty("os.name").startsWith("Windows"))
                scan(drive, 4, 3500, matches);
        }
        return sorted(matches);
    }

    private static List<Profile> sorted(Map<Path, Profile> matches) {
        return matches.values().stream().sorted(Comparator.comparing(Profile::kind)
                .thenComparing(Profile::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Profile::game)).toList();
    }

    private static void scan(Path root, int depth, int limit, Map<Path, Profile> matches) {
        try {
            root = root.toRealPath();
        } catch (IOException | SecurityException error) {
            return;
        }
        record Candidate(Path path, int level) {}
        var queue = new ArrayDeque<Candidate>();
        queue.add(new Candidate(root, 0));
        for (int visited = 0; !queue.isEmpty() && visited < limit; visited++) {
            var next = queue.removeFirst();
            inspect(next.path, matches);
            if (next.level == depth || next.path.endsWith("versions")) continue;
            try (var folders = Files.list(next.path)) {
                folders.filter(path -> !SKIP.contains(path.getFileName().toString().toLowerCase(Locale.ROOT)))
                        .filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                        .limit(limit - queue.size()).forEach(path -> queue.addLast(new Candidate(path, next.level + 1)));
            } catch (IOException | SecurityException | java.io.UncheckedIOException ignored) { }
        }
    }

    static void inspect(Path root, Map<Path, Profile> matches) {
        Path label = root.getFileName();
        if (label == null || !Files.isDirectory(root)) return;
        String name = label.toString();
        boolean official = false;
        for (String file : List.of("launcher_profiles.json", "launcher_profiles_microsoft_store.json")) {
            var config = object(root.resolve(file));
            var profiles = object(config.get("profiles"));
            if (profiles == null) continue;
            official = true;
            for (var entry : profiles.entrySet()) {
                var profile = object(entry.getValue());
                if (profile == null) continue;
                String id = string(profile, "lastVersionId");
                if (!readyVersion(root, id)) continue;
                try {
                    String custom = string(profile, "gameDir");
                    Path game = custom.isBlank() ? root : root.resolve(custom).normalize();
                    String profileName = string(profile, "name");
                    add(matches, new Profile(profileName.isBlank() ? id : profileName, root, game, Kind.READY));
                } catch (InvalidPathException ignored) { }
            }
        }
        if (official || (Files.isDirectory(root.resolve("versions")) && (name.equalsIgnoreCase(".minecraft")
                || Files.isDirectory(root.resolve("libraries")) || Files.isDirectory(root.resolve(".hmcl"))))) {
            if (!official) inspectHmcl(root, matches);
            add(matches, new Profile("New DABOIS profile", root, root.resolve("versions/" + Setup.PROFILE), Kind.LAUNCHER));
        }

        var mmc = object(root.resolve("mmc-pack.json"));
        if (mmc.has("components") && mmc.get("components").isJsonArray()) {
            String gameVersion = "", fabric = "";
            for (JsonElement element : mmc.getAsJsonArray("components")) {
                var component = object(element);
                if (component == null || (component.has("disabled") && component.get("disabled").isJsonPrimitive()
                        && component.get("disabled").getAsBoolean())) continue;
                String uid = string(component, "uid");
                if (uid.equals("net.minecraft")) gameVersion = string(component, "version");
                if (uid.equals("net.fabricmc.fabric-loader")) fabric = string(component, "version");
            }
            Path game = Files.isDirectory(root.resolve("minecraft")) ? root.resolve("minecraft") : root.resolve(".minecraft");
            if (Setup.GAME.equals(gameVersion) && compatibleLoader(fabric))
                add(matches, new Profile(name, root, game, Kind.READY));
            else add(matches, new Profile(name + " (Prism / MultiMC)", root, game, Kind.PRISM));
        }

        var curse = object(root.resolve("minecraftinstance.json"));
        if (!curse.isEmpty()) {
            var loader = object(curse.get("baseModLoader"));
            String version = loader == null ? "" : string(loader, "name").replaceFirst("^fabric-", "");
            String gameVersion = string(curse, "gameVersion");
            if (gameVersion.isEmpty() && loader != null) gameVersion = string(loader, "minecraftVersion");
            Kind kind = Setup.GAME.equals(gameVersion) && loader != null
                    && string(loader, "name").startsWith("fabric-") && compatibleLoader(version) ? Kind.READY : Kind.CURSEFORGE;
            add(matches, new Profile(name + " (CurseForge)", root, root, kind));
        }

        var modrinth = object(root.resolve("profile.json"));
        if (!modrinth.isEmpty() && (modrinth.has("loader") || modrinth.has("game_version"))) {
            var loader = object(modrinth.get("loader_version"));
            String version = loader == null ? string(modrinth, "loader_version") : string(loader, "version");
            Kind kind = Setup.GAME.equals(string(modrinth, "game_version"))
                    && "fabric".equalsIgnoreCase(string(modrinth, "loader")) && compatibleLoader(version)
                    ? Kind.READY : Kind.MODRINTH;
            add(matches, new Profile(name + " (Modrinth)", root, root, kind));
        } else if (root.getParent() != null && root.getParent().endsWith("profiles")
                && root.getParent().getParent() != null
                && Files.isRegularFile(root.getParent().getParent().resolve("app.db"))) {
            add(matches, new Profile(name + " (Modrinth)", root, root, Kind.MODRINTH));
        }
    }

    private static void inspectHmcl(Path root, Map<Path, Profile> matches) {
        try (var folders = Files.list(root.resolve("versions"))) {
            folders.filter(Files::isDirectory).forEach(version -> {
                String name = version.getFileName().toString();
                if (readyVersion(root, name)) {
                    var settings = object(version.resolve(".hmcl/config/instance-game-settings.json"));
                    if (settings.has("overrideProperties") && settings.get("overrideProperties").isJsonArray()
                            && settings.getAsJsonArray("overrideProperties").contains(new com.google.gson.JsonPrimitive("runningDirectory"))
                            && !settings.has("runningDirectory")) {
                        add(matches, new Profile(name + " (HMCL isolated)", root, version, Kind.READY));
                    }
                }
            });
        } catch (IOException | java.io.UncheckedIOException ignored) { }
    }

    private static void add(Map<Path, Profile> matches, Profile profile) {
        Path key = profile.game.toAbsolutePath().normalize();
        try { key = key.toRealPath(); } catch (IOException ignored) { }
        matches.merge(key, profile, (existing, incoming) -> existing.kind.compareTo(incoming.kind) <= 0 ? existing : incoming);
    }

    static boolean compatibleId(String id) {
        String prefix = "fabric-loader-", suffix = "-" + Setup.GAME;
        return id.startsWith(prefix) && id.endsWith(suffix) && id.length() > prefix.length() + suffix.length()
                && compatibleLoader(id.substring(prefix.length(), id.length() - suffix.length()));
    }

    private static boolean compatibleLoader(String version) {
        if (!version.matches("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")) return false;
        String[] parts = version.split("\\.");
        int major = Integer.parseInt(parts[0]), minor = Integer.parseInt(parts[1]), patch = Integer.parseInt(parts[2]);
        return major > 0 || minor > 20 || (minor == 20 && patch >= 1);
    }

    private static boolean readyVersion(Path root, String id) {
        if (!id.matches("[A-Za-z0-9._+ -]{1,120}") || id.equals(".") || id.equals("..")) return false;
        var meta = object(root.resolve("versions").resolve(id).resolve(id + ".json"));
        if (meta.isEmpty()) return false;
        if (!Setup.GAME.equals(string(meta, "inheritsFrom")) || !string(meta, "mainClass").contains("fabricmc")) return false;
        if (meta.has("libraries") && meta.get("libraries").isJsonArray()) {
            for (var lib : meta.getAsJsonArray("libraries")) {
                var library = object(lib);
                if (library == null) continue;
                String maven = string(library, "name");
                if (maven.startsWith("net.fabricmc:fabric-loader:"))
                    return compatibleLoader(maven.substring("net.fabricmc:fabric-loader:".length()));
            }
        }
        return compatibleId(id);
    }

    private static String configValue(Path file, String key) {
        try {
            if (Files.size(file) > 256_000) return "";
            try (var lines = Files.lines(file)) {
                return lines.filter(line -> line.startsWith(key + "=")).map(line -> line.substring(key.length() + 1))
                        .filter(line -> !line.startsWith("@")).map(line -> line.replace("\\\\", "\\")).findFirst().orElse("");
            }
        } catch (IOException | java.io.UncheckedIOException error) { return ""; }
    }

    private static JsonObject object(Path file) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > 8_000_000) return new JsonObject();
            var parsed = object(JsonParser.parseString(Files.readString(file)));
            return parsed == null ? new JsonObject() : parsed;
        } catch (IOException | RuntimeException error) { return new JsonObject(); }
    }

    private static JsonObject object(JsonElement value) {
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    private static String string(JsonObject object, String key) {
        var value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    static Outcome prepare(Profile profile) throws Exception {
        Path source = Files.createTempFile("dabois-play-", ".jar");
        try {
            Setup.payload("server-mod.jar", source);
            if (profile == null || profile.kind == Kind.MANUAL) {
                Path file = writeDesktop(source, desktop(Path.of(System.getProperty("user.home"))), MOD);
                return new Outcome(file, "The mod is on your Desktop. Install Fabric 26.3 in your launcher, then drag the JAR into that profile’s mods folder.");
            }
            return switch (profile.kind) {
                case READY -> new Outcome(installInto(source, profile.game), "DABOIS Link is ready. Open your launcher and play the Fabric profile you selected.");
                case LAUNCHER -> new Outcome(Setup.installClient(profile.root, source, true),
                        "Fabric and DABOIS Link are ready. Open your launcher and select " + Setup.PROFILE + ".");
                case PRISM -> new Outcome(createPrism(source, profile.root.getParent()),
                        "Open Prism or MultiMC and select the new DABOIS Link instance.");
                case CURSEFORGE, MODRINTH -> {
                    boolean modrinth = profile.kind == Kind.MODRINTH;
                    Path output = nextFile(desktop(Path.of(System.getProperty("user.home"))),
                            modrinth ? "DABOIS-Link.mrpack" : "DABOIS-Link.zip");
                    try (var mod = Files.newInputStream(source)) { Setup.writeProfile(output, modrinth, mod, null); }
                    yield new Outcome(output, "Import this file from your Desktop in "
                            + (modrinth ? "Modrinth" : "CurseForge") + " to create a fresh Fabric profile with DABOIS Link.");
                }
                default -> throw new IllegalStateException("Unknown profile type");
            };
        } finally { Files.deleteIfExists(source); }
    }

    static Path installInto(Path source, Path game) throws IOException {
        Path mods = Files.createDirectories(game.resolve("mods"));
        var existing = new ArrayList<Path>();
        try (var files = Files.list(mods)) {
            for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).toList()) {
                try (var jar = new JarFile(file.toFile())) {
                    var entry = jar.getJarEntry("fabric.mod.json");
                    if (entry == null || entry.getSize() < 0 || entry.getSize() > 65_536) continue;
                    try (var input = new InputStreamReader(jar.getInputStream(entry), StandardCharsets.UTF_8)) {
                        var manifest = object(JsonParser.parseReader(input));
                        if (manifest != null && "dabois_link".equals(string(manifest, "id"))) existing.add(file);
                    }
                } catch (IOException | RuntimeException ignored) { }
            }
        }
        if (existing.size() > 1) throw new IOException("This profile already contains more than one DABOIS Link JAR. Keep one copy in " + mods + " and try again.");
        Path destination = existing.isEmpty() ? mods.resolve(MOD) : existing.getFirst();
        if (existing.isEmpty() && Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("A different file already uses that name in " + mods + ".");
        }
        Setup.installMod(source, destination);
        return destination;
    }

    static Path createPrism(Path source, Path instances) throws IOException {
        Path stage = Files.createTempDirectory(instances.getParent(), ".dabois-prism-");
        try {
            Files.writeString(stage.resolve("instance.cfg"), "InstanceType=OneSix\nname=DABOIS Link\n");
            Files.writeString(stage.resolve("mmc-pack.json"), """
                    {"formatVersion":1,"components":[
                    {"uid":"net.minecraft","version":"%s","important":true},
                    {"uid":"net.fabricmc.fabric-loader","version":"%s"}
                    ]}
                    """.formatted(Setup.GAME, Setup.LOADER));
            installInto(source, stage.resolve(".minecraft"));
            return Files.move(stage, nextFile(instances, "DABOIS Link"));
        } finally {
            if (Files.exists(stage)) try (var paths = Files.walk(stage)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    static Path desktop(Path home) {
        if (System.getProperty("os.name").startsWith("Windows")) {
            try {
                Path shell = FileSystemView.getFileSystemView().getHomeDirectory().toPath();
                if (!shell.equals(home) && Files.isDirectory(shell)) return shell;
            } catch (RuntimeException ignored) { }
            for (String variable : List.of("OneDrive", "OneDriveConsumer", "OneDriveCommercial")) {
                String value = System.getenv(variable);
                if (value != null && Files.isDirectory(Path.of(value, "Desktop")) && !Files.isDirectory(home.resolve("Desktop")))
                    return Path.of(value, "Desktop");
            }
        } else {
            String xdg = System.getenv("XDG_CONFIG_HOME");
            Path config = xdg == null || xdg.isBlank() ? home.resolve(".config") : Path.of(xdg);
            String directory = configValue(config.resolve("user-dirs.dirs"), "XDG_DESKTOP_DIR");
            if (directory.startsWith("\"") && directory.endsWith("\"")) {
                try {
                    Path value = Path.of(directory.substring(1, directory.length() - 1).replace("$HOME", home.toString()));
                    if (value.isAbsolute() && !value.equals(home)) return value;
                } catch (InvalidPathException ignored) { }
            }
        }
        return home.resolve("Desktop");
    }

    static Path writeDesktop(Path source, Path desktop, String name) throws IOException {
        Files.createDirectories(desktop);
        Path file = desktop.resolve(name);
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.mismatch(source, file) == -1) return file;
        return Files.copy(source, nextFile(desktop, name));
    }

    private static Path nextFile(Path parent, String name) {
        int dot = name.lastIndexOf('.');
        String prefix = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        Path file = parent.resolve(name);
        for (int i = 2; Files.exists(file, LinkOption.NOFOLLOW_LINKS); i++)
            file = parent.resolve(prefix + " (" + i + ")" + extension);
        return file;
    }
}
