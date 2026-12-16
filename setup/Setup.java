import com.google.gson.*;
import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class Setup {
    static final String GAME = "26.3";
    static final String LOADER = "0.20.1";
    static final String PROFILE = "DABOIS-26.3-Fabric";
    private static final String FABRIC = "https://meta.fabricmc.net/v2/versions/";
    private static final String INVITE = "dabois-link-invite.properties";
    private static final String PAPER_SHA256 = "2279e4e07120679c8847eee24565b37494b8189b7fd9f33767a3757f2f041364";
    private static final String PAPER_URL = "https://fill-data.papermc.io/v1/objects/" + PAPER_SHA256
            + "/paper-26.3-273.jar";
    private static final String PAPER_VOICE_URL = "https://cdn.modrinth.com/data/9eGKb6K1/versions/3Br8wxJY/voicechat-bukkit-2.6.27.jar";
    private static final String PAPER_VOICE_SHA512 = "9d55c64e79289da87b6c51295124477b4061f5820bd68370c1f6b82137c7ca19d5db7bc05828f12091f23c6ddf1b328b8c5018d4df85fa7c3ddacc6f8f114abe";
    private static final String MAC_RADMIN = "https://github.com/islamyus/radmin-vpn-mac/releases/download/v0.3.3/Radmin-VPN-Mac-0.3.3-arm64.dmg";
    private static final String MAC_RADMIN_SHA256 = "9b2769c9826f98bc0eeecd70a118f697d89f403ce372e21b1f931cc7f4b147b1";
    private static final String LINUX_RADMIN = "https://github.com/gringoestrangeiro/openrad/releases/download/v2.4.5/openrad-v2.4.5-linux-x86_64.tar.gz";
    private static final String LINUX_RADMIN_SHA256 = "d91a1f4ec2d3c6c41fb25dec648410343b599cabdec8a323eee2724390e3c232";
    private static final String WINDOWS_RADMIN = "https://download.radmin-vpn.com/download/files/Radmin_VPN_2.1.4951.1.exe";
    private static final String WINDOWS_RADMIN_SHA256 = "e16711e2e3e59f6603f51f437197215b1914a3d8316e1f633260178b959921f7";
    private static final Path ADMIN_CONFIG = Path.of("config", "dabois-link");
    private static final Path APPLY_REQUEST = ADMIN_CONFIG.resolve("apply-request.properties");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private final JFrame frame = new JFrame("DABOIS Setup");
    private final JLabel progress = new JLabel(" ");
    private final JButton install = new JButton("Install");
    private final JButton open = new JButton("Open folder");
    private final JButton start = new JButton("Start server");
    private final JButton launch = new JButton("Open HMCL");
    private final JTextField location = new JTextField(30);
    private final JTextField connection = new JTextField(30);
    private final JTextField port = new JTextField("25576", 6);
    private final JCheckBox agreement = new JCheckBox("I accept the Minecraft server EULA.");
    private final JComboBox<String> clientMode = new JComboBox<>(new String[]{
            "Use my existing launcher", "Install a fresh copy of HMCL"});
    private final boolean server;
    private Path installed;

    private Setup(boolean server) {
        this(server, false);
    }

    private Setup(boolean server, boolean quick) {
        this.server = server;
        if (quick) return;
        Path home = Path.of(System.getProperty("user.home"));
        location.setText((server ? defaultServerFolder(home) : defaultGame(home)).toString());
        connection.setText(server ? (paperOnly() ? paperAddress() : includesPaper() ? radminAddress() : "localhost") : "");
        var form = new JPanel();
        form.setBorder(BorderFactory.createEmptyBorder(20, 22, 20, 22));
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        var title = new JLabel(server ? "Host a DABOIS server" : "Play on a DABOIS server");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 22f));
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(title);
        form.add(Box.createVerticalStrut(10));
        addText(form, server
                ? (includesPaper() ? "Create a new Minecraft 26.3 server with Paper and DABOIS Link."
                    : "Create a new Minecraft 26.3 server with Fabric, DABOIS Link and voice chat.")
                : "Set up Minecraft 26.3 with Fabric, DABOIS Link and voice chat.");
        if (!server) {
            var existing = defaultGame(home);
            if (gameFolder(existing) == null) {
                clientMode.setSelectedIndex(1);
                location.setText(home.resolve("DABOIS Launcher").toString());
            }
            clientMode.setAlignmentX(Component.LEFT_ALIGNMENT);
            clientMode.setMaximumSize(new Dimension(Integer.MAX_VALUE, clientMode.getPreferredSize().height));
            form.add(clientMode);
            clientMode.addActionListener(e -> location.setText((clientMode.getSelectedIndex() == 1
                    ? home.resolve("DABOIS Launcher") : existing).toString()));
        }
        addField(form, server ? "Server folder (existing server is upgraded)" : "Launcher or game folder", location, () -> choose(location, true));
        addField(form, server ? (includesPaper() ? "Local or Radmin address" : "Address players can reach")
                        : "Dedicated server invite JAR (optional)",
                connection, server ? (includesPaper() ? () -> connection.setText(paperOnly() ? paperAddress() : radminAddress()) : null)
                        : () -> choose(connection, false));
        if (server) {
            addField(form, "Public connection port", port, null);
            addText(form, includesPaper() ? "Radmin VPN is installed automatically during setup. Use your local address for LAN play, or join your private Radmin network."
                    : "Use localhost for a test on this computer. For remote players, enter your reachable host or relay.");
            agreement.setAlignmentX(Component.LEFT_ALIGNMENT);
            form.add(agreement);
            var eula = new JButton("Read the Minecraft EULA");
            eula.setAlignmentX(Component.LEFT_ALIGNMENT);
            eula.addActionListener(e -> reveal(URI.create("https://www.minecraft.net/eula")));
            form.add(eula);
        } else {
            addText(form, "Setup detects HMCL and the official Minecraft Launcher. For a fresh HMCL install, choose a new folder.");
            if (bundledInvite()) addText(form, "Your DABOIS server invite is included. Leave the invite field empty to use it.");
        }
        if (!server) {
            var find = new JButton("Find Minecraft on this computer");
            find.setAlignmentX(Component.LEFT_ALIGNMENT);
            find.addActionListener(e -> findMinecraft(find));
            form.add(find);
            var export = new JButton("Create an importable launcher profile");
            export.setAlignmentX(Component.LEFT_ALIGNMENT);
            export.addActionListener(e -> exportProfile());
            form.add(export);
        }
        form.add(Box.createVerticalStrut(12));
        progress.setAlignmentX(Component.LEFT_ALIGNMENT);
        form.add(progress);
        var buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
        buttons.setAlignmentX(Component.LEFT_ALIGNMENT);
        buttons.add(install);
        buttons.add(open);
        if (server) buttons.add(start);
        else buttons.add(launch);
        form.add(buttons);
        open.setEnabled(false);
        start.setEnabled(false);
        launch.setEnabled(false);
        launch.addActionListener(e -> {
            try {
                process(installed, "-Dhmcl.dir=" + installed.resolve(".hmcl"), "-jar", "HMCL.jar");
            } catch (IOException error) {
                message("HMCL could not open. " + error.getMessage());
            }
        });
        install.addActionListener(e -> install());
        open.addActionListener(e -> reveal(installed.toUri()));
        start.addActionListener(e -> console());
        frame.setContentPane(form);
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    public static void main(String[] args) {
        applyTheme();
        if (args.length == 1 && args[0].equals("--verify")) {
            String[] required = paperOnly() ? new String[]{"server-mod.jar", "paper-plugin.jar", "paper-runtime.jar"}
                    : new String[]{"server-mod.jar", "voice.jar", "hmcl.jar"};
            for (String file : required) {
                if (Setup.class.getResource("/payload/" + file) == null) throw new IllegalStateException("Missing " + file);
            }
            System.out.println("Setup bundle verified.");
            return;
        }
        if (args.length == 2 && args[0].equals("manage")) {
            Path folder = Path.of(args[1]).toAbsolutePath().normalize();
            SwingUtilities.invokeLater(() -> {
                var ui = new Setup(true);
                if (!Files.isRegularFile(folder.resolve(serverJar(folder)))) {
                    ui.message("Choose a folder created by Host DABOIS.");
                    return;
                }
                ui.installed = folder;
                ui.location.setText(folder.toString());
                ui.progress.setText("Server installed. Use the console to manage it.");
                ui.start.setEnabled(true);
                ui.open.setEnabled(true);
                ui.console();
            });
            return;
        }
        if (paperOnly()) {
            SwingUtilities.invokeLater(() -> new Setup(true));
            return;
        }
        if (args.length == 1 && (args[0].equals("quick-play") || args[0].equals("quick-server"))) {
            SwingUtilities.invokeLater(() -> quickSetup(args[0].equals("quick-server")));
            return;
        }
        SwingUtilities.invokeLater(() -> new Setup(args.length == 1 && args[0].equals("server")));
    }

    static void applyTheme() {
        Color background = new Color(0x101612);
        Color panel = new Color(0x19221a);
        Color text = new Color(0xf2f6ee);
        Color accent = new Color(0xc3f77e);
        try { UIManager.setLookAndFeel("javax.swing.plaf.nimbus.NimbusLookAndFeel"); }
        catch (ReflectiveOperationException | UnsupportedLookAndFeelException ignored) { }
        UIManager.put("control", panel);
        UIManager.put("nimbusBase", new Color(0x354638));
        UIManager.put("nimbusLightBackground", background);
        UIManager.put("text", text);
        UIManager.put("Label.foreground", text);
        UIManager.put("OptionPane.messageForeground", text);
        UIManager.put("Panel.background", background);
        UIManager.put("nimbusSelectionBackground", new Color(0x476039));
        UIManager.put("nimbusFocus", accent);
        UIManager.put("TextArea.background", panel);
        UIManager.put("TextArea.foreground", text);
    }

    private static void quickSetup(boolean server) {
        if (server && !continueSetup(null,
                "Set up and start a DABOIS Paper server. Continue if you accept the Minecraft EULA (minecraft.net/eula).")) return;
        Setup ui = new Setup(server, true);
        ui.frame.setContentPane(ui.progress);
        ui.frame.setSize(420, 115);
        ui.progress.setHorizontalAlignment(SwingConstants.CENTER);
        ui.progress.setText("Installing DABOIS Link…");
        ui.frame.setLocationRelativeTo(null);
        ui.frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        ui.frame.setVisible(true);
        Path home = Path.of(System.getProperty("user.home"));
        Path host = home.resolve("DABOIS Server");
        new SwingWorker<Path, Void>() {
            @Override protected Path doInBackground() throws Exception {
                if (server) {
                    Path existing = existingServer(home);
                    String address = radminAddress();
                    if (address.isEmpty() && includesPaper()) {
                        ensureRadmin(ui.progress);
                        address = radminAddress();
                    }
                    if (address.isEmpty()) address = localAddress();
                    if (existing != null) return upgradeServer(existing, address, 25576, true);
                    return installServer(host, address, 25576, true);
                }
                Set<Path> detected = discoverGames();
                Path invite = Files.createTempFile("dabois-quick-", ".jar");
                try {
                    payload(bundledInvite() ? "client-invite.jar" : "server-mod.jar", invite);
                    if (Files.isRegularFile(home.resolve("DABOIS Launcher/HMCL.jar"))) {
                        Path launcher = home.resolve("DABOIS Launcher");
                        detected.add(launcher.resolve(".minecraft"));
                    }
                    if (!detected.isEmpty()) return installSelectedProfile(ui.frame, detected, invite);
                    if (officialWindowsLauncherInstalled(home)) {
                        Path official = Path.of(System.getenv("APPDATA"), ".minecraft");
                        Files.createDirectories(official);
                        if (officialProfiles(official) == null) {
                            Files.writeString(official.resolve("launcher_profiles.json"), "{\"profiles\":{},\"version\":3}", StandardOpenOption.CREATE_NEW);
                        }
                        return installSelectedProfile(ui.frame, Set.of(official), invite);
                    }
                    if (managedWindowsLauncherInstalled()) {
                        Path pack = home.resolve("DABOIS.mrpack");
                        if (Files.notExists(pack)) {
                            try (var mod = Files.newInputStream(invite); var voice = Setup.class.getResourceAsStream("/payload/voice.jar")) {
                                writeProfile(pack, true, mod, voice);
                            }
                        }
                        return pack;
                    }
                    var accepted = new java.util.concurrent.atomic.AtomicBoolean();
                    SwingUtilities.invokeAndWait(() -> accepted.set(continueSetup(ui.frame,
                            "No compatible Minecraft launcher was found. Install HMCL automatically?")));
                    if (!accepted.get()) return null;
                    Path launcher = installFreshClient(home.resolve("DABOIS Launcher"), invite);
                    openHmcl(launcher);
                    return launcher;
                } finally { Files.deleteIfExists(invite); }
            }

            @Override protected void done() {
                boolean keepProgress = false;
                try {
                    ui.installed = get();
                    if (ui.installed == null) return;
                    if (server) ui.console();
                    else {
                        keepProgress = true;
                        ui.progress.setText(ui.installed.toString().endsWith(".mrpack")
                                ? "Ready. Import DABOIS.mrpack from your home folder."
                                : "Ready. Open the DABOIS profile in your launcher.");
                        var dismiss = new Timer(5500, e -> ui.frame.dispose());
                        dismiss.setRepeats(false);
                        dismiss.start();
                    }
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException error) {
                    ui.message("Setup could not finish. " + error.getCause().getMessage());
                } finally { if (!keepProgress) ui.frame.dispose(); }
            }
        }.execute();
    }

    private static boolean continueSetup(Component parent, String message) {
        Object[] choices = {"Continue", "No"};
        return JOptionPane.showOptionDialog(parent, message, "DABOIS Setup", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, choices, choices[0]) == 0;
    }

    private record PlayProfile(String label, Path root, Path modsFolder) {
        @Override public String toString() { return label; }
    }

    private static Path installSelectedProfile(Component parent, Set<Path> roots, Path invite) throws Exception {
        var choices = playProfiles(roots);
        if (choices.isEmpty()) throw new IOException("No compatible game folder could be prepared.");
        var selected = new java.util.concurrent.atomic.AtomicReference<PlayProfile>();
        SwingUtilities.invokeAndWait(() -> selected.set((PlayProfile) JOptionPane.showInputDialog(parent,
                "Choose a Fabric 26.3 profile, or create a new DABOIS profile.", "Choose Minecraft profile",
                JOptionPane.QUESTION_MESSAGE, null, choices.toArray(), choices.getFirst())));
        PlayProfile profile = selected.get();
        if (profile == null) return null;
        if (profile.modsFolder == null) return installClient(profile.root, invite);
        Path mods = Files.createDirectories(profile.modsFolder.resolve("mods"));
        installMod(invite, mods.resolve("DABOIS-Link.jar"));
        payload("voice.jar", mods.resolve("voicechat-fabric-2.6.27+26.3.jar"));
        return profile.modsFolder;
    }

    private static java.util.List<PlayProfile> playProfiles(Set<Path> roots) throws IOException {
        var choices = new ArrayList<PlayProfile>();
        var seen = new LinkedHashSet<Path>();
        for (Path root : roots) {
            Path managed = compatibleInstance(root);
            if (managed != null && seen.add(managed.toAbsolutePath().normalize())) {
                choices.add(new PlayProfile(root.getFileName() + " · " + managed, root, managed));
                continue;
            }
            Path official = officialProfiles(root);
            if (official != null) {
                var profiles = JsonParser.parseString(Files.readString(official)).getAsJsonObject().getAsJsonObject("profiles");
                if (profiles != null) for (var entry : profiles.entrySet()) {
                    if (!entry.getValue().isJsonObject()) continue;
                    var profile = entry.getValue().getAsJsonObject();
                    String version = optional(profile, "lastVersionId", "");
                    if (!fabricVersion(root, version)) continue;
                    String custom = optional(profile, "gameDir", "");
                    Path game = custom.isBlank() ? root : root.resolve(custom).normalize();
                    String label = optional(profile, "name", version) + " (Minecraft Launcher) · " + game;
                    choices.add(new PlayProfile(label, root, game));
                }
            } else if (Files.isDirectory(root.resolve("versions"))) {
                try (var versions = Files.list(root.resolve("versions"))) {
                    for (Path version : versions.filter(Files::isDirectory).sorted().toList()) {
                        String name = version.getFileName().toString();
                        if (fabricVersion(root, name)) choices.add(new PlayProfile(name + " (HMCL) · " + version, root, version));
                    }
                }
            }
            if (official != null || Files.isDirectory(root.resolve("versions"))) {
                choices.add(new PlayProfile("Create a new DABOIS profile · " + root, root, null));
            }
        }
        return choices;
    }

    private static String optional(JsonObject object, String key, String fallback) {
        var entry = object.get(key);
        return entry != null && entry.isJsonPrimitive() ? entry.getAsString() : fallback;
    }

    private static boolean fabricVersion(Path root, String id) {
        if (!id.matches("[A-Za-z0-9._+ -]{1,120}") || id.equals(".") || id.equals("..")) return false;
        try {
            Path metadata = root.resolve("versions").resolve(id).resolve(id + ".json");
            var profile = JsonParser.parseString(Files.readString(metadata)).getAsJsonObject();
            return GAME.equals(optional(profile, "inheritsFrom", ""))
                    && optional(profile, "mainClass", "").contains("fabricmc");
        } catch (IOException | RuntimeException e) {
            return id.startsWith("fabric-loader-") && id.endsWith("-" + GAME);
        }
    }

    private static boolean officialWindowsLauncherInstalled(Path home) {
        if (System.getenv("APPDATA") == null) return false;
        for (String variable : new String[]{"ProgramFiles(x86)", "ProgramFiles"}) {
            String programFiles = System.getenv(variable);
            if (programFiles != null && Files.isRegularFile(Path.of(programFiles, "Minecraft Launcher", "MinecraftLauncher.exe"))) return true;
        }
        return Files.isDirectory(home.resolve("AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe"));
    }

    private static boolean managedWindowsLauncherInstalled() {
        for (String variable : new String[]{"APPDATA", "LOCALAPPDATA"}) {
            String base = System.getenv(variable);
            if (base == null) continue;
            for (String name : new String[]{"PrismLauncher", "MultiMC", "com.modrinth.theseus", "ModrinthApp", "ATLauncher", "CurseForge", "GDLauncher"}) {
                if (Files.isDirectory(Path.of(base, name))) return true;
            }
        }
        return false;
    }

    private static void openHmcl(Path launcher) throws IOException {
        Path fx = Path.of(System.getProperty("dabois.fx", Path.of(System.getProperty("java.home"), "fx").toString()));
        if (Files.isDirectory(fx)) {
            process(launcher, "--module-path", fx.toString(), "--add-modules", "javafx.controls,javafx.fxml,javafx.web,javafx.swing",
                    "-Dhmcl.dir=" + launcher.resolve(".hmcl"), "-jar", "HMCL.jar");
        } else {
            process(launcher, "-Dhmcl.dir=" + launcher.resolve(".hmcl"), "-jar", "HMCL.jar");
        }
    }

    private static String localAddress() throws SocketException {
        return NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(address -> address instanceof Inet4Address && address.isSiteLocalAddress())
                .map(InetAddress::getHostAddress).findFirst().orElse("127.0.0.1");
    }

    private static Path defaultGame(Path home) {
        Path mac = home.resolve("Library/Application Support/minecraft");
        String appData = System.getenv("APPDATA");
        boolean macOS = System.getProperty("os.name").startsWith("Mac");
        Path standard = macOS ? mac : appData == null ? home.resolve(".minecraft") : Path.of(appData, ".minecraft");
        var candidates = new ArrayList<Path>();
        candidates.add(home.resolve("DABOIS Launcher/.minecraft"));
        candidates.add(standard);
        candidates.add(home.resolve(".minecraft"));
        for (Path folder : new Path[]{home.resolve("Desktop"), home.resolve("Downloads"), home.resolve("Documents"),
                home.resolve("Games"), home.resolve("Library/Application Support/HMCL")}) {
            candidates.add(folder.resolve(".minecraft"));
            if (!Files.isDirectory(folder)) continue;
            try (var children = Files.list(folder)) {
                children.filter(Files::isDirectory).limit(200).sorted()
                        .map(child -> child.resolve(".minecraft")).forEach(candidates::add);
            } catch (IOException ignored) {
                // Setup can still offer the folder picker for custom game locations.
            }
        }
        return candidates.stream().map(Setup::gameFolder).filter(java.util.Objects::nonNull)
                .findFirst().orElse(standard);
    }

    private static Path gameFolder(Path folder) {
        if (officialProfiles(folder) != null || Files.isDirectory(folder.resolve("versions"))) return folder;
        Path standard = folder.resolve(".minecraft");
        if (officialProfiles(standard) != null || Files.isDirectory(standard.resolve("versions"))) return standard;
        return compatibleInstance(folder) == null ? null : folder;
    }

    private static Path compatibleInstance(Path instance) {
        for (String file : new String[]{"mmc-pack.json", "minecraftinstance.json", "instance.json", "profile.json"}) {
            Path manifest = instance.resolve(file);
            try {
                if (!Files.isRegularFile(manifest) || Files.size(manifest) > 1_000_000) continue;
                String metadata = Files.readString(manifest).toLowerCase(Locale.ROOT);
                if (!metadata.contains("\"" + GAME + "\"") || !metadata.contains("fabric")) continue;
                for (String child : new String[]{".minecraft", "minecraft"}) {
                    Path game = instance.resolve(child);
                    if (Files.isDirectory(game)) return game;
                }
                return instance;
            } catch (IOException ignored) {
                // The user can select another instance when its manifest is unavailable.
            }
        }
        return null;
    }

    private static Set<Path> discoverGames() throws IOException {
        Path home = Path.of(System.getProperty("user.home"));
        var matches = new LinkedHashSet<Path>();
        var roots = new LinkedHashSet<Path>();
        Path defaultRoot = gameFolder(defaultGame(home));
        if (defaultRoot != null) matches.add(defaultRoot);
        try (var processes = ProcessHandle.allProcesses()) {
            processes.map(process -> process.info().command().orElse(""))
                    .filter(command -> command.toLowerCase(Locale.ROOT).matches(
                            ".*(minecraft|prismlauncher|multimc|atlauncher|curseforge|modrinth|gdlauncher|hmcl|tlauncher|pcl).*"))
                    .map(Path::of).map(Path::getParent).filter(java.util.Objects::nonNull).forEach(roots::add);
        }
        roots.add(home);
        for (Path root : roots) {
            if (!Files.isDirectory(root)) continue;
            Files.walkFileTree(root, Set.of(), 14, new SimpleFileVisitor<>() {
                private int visited;

                @Override public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
                    if (++visited > 35_000 || matches.size() >= 40) return FileVisitResult.TERMINATE;
                    String name = folder.getFileName() == null ? "" : folder.getFileName().toString();
                    if (Set.of(".git", "node_modules", "assets", "libraries", "saves", "logs", "Cache", "Caches")
                            .contains(name)) return FileVisitResult.SKIP_SUBTREE;
                    Path game = gameFolder(folder);
                    if (game != null) matches.add(game);
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFileFailed(Path file, IOException error) {
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return matches;
    }

    private void findMinecraft(JButton button) {
        button.setEnabled(false);
        progress.setText("Looking for Minecraft and launcher profiles…");
        new SwingWorker<Set<Path>, Void>() {
            @Override protected Set<Path> doInBackground() throws Exception {
                return discoverGames();
            }

            @Override protected void done() {
                button.setEnabled(true);
                try {
                    Set<Path> matches = get();
                    progress.setText(" ");
                    if (matches.isEmpty()) {
                        message("No compatible game folder was found. Browse to your launcher’s game folder, or choose fresh HMCL.");
                        return;
                    }
                    Path first = matches.iterator().next();
                    Object selected = matches.size() == 1 ? first : JOptionPane.showInputDialog(frame,
                            "Choose the Minecraft installation or Fabric 26.3 instance you use.", "Found Minecraft folders",
                            JOptionPane.QUESTION_MESSAGE, null, matches.toArray(), first);
                    if (selected != null) {
                        clientMode.setSelectedIndex(0);
                        location.setText(selected.toString());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    progress.setText("Search could not finish. Use Browse to choose a folder.");
                }
            }
        }.execute();
    }

    private static void addText(JPanel pane, String text) {
        var label = new JLabel("<html><div style='width:420px'>" + text + "</div></html>");
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        pane.add(label);
    }

    private static void addField(JPanel pane, String name, JTextField field, Runnable browse) {
        pane.add(Box.createVerticalStrut(8));
        var label = new JLabel(name);
        label.setLabelFor(field);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        pane.add(label);
        var row = new JPanel(new BorderLayout(8, 0));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, field.getPreferredSize().height + 4));
        row.add(field);
        if (browse != null) {
            var button = new JButton("Browse…");
            button.addActionListener(e -> browse.run());
            row.add(button, BorderLayout.EAST);
        }
        pane.add(row);
    }

    private void choose(JTextField field, boolean directory) {
        JFileChooser chooser = new JFileChooser();
        boolean existingLauncher = directory && !server && clientMode.getSelectedIndex() == 0;
        chooser.setFileSelectionMode(!directory ? JFileChooser.FILES_ONLY
                : existingLauncher ? JFileChooser.FILES_AND_DIRECTORIES : JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            Path selected = chooser.getSelectedFile().toPath();
            if (existingLauncher && Files.isRegularFile(selected)) selected = selected.toAbsolutePath().getParent();
            if (field == location && (server || clientMode.getSelectedIndex() == 1)) {
                selected = selected.resolve(server ? "DABOIS Server" : "DABOIS Launcher");
            }
            field.setText(selected.toAbsolutePath().toString());
        }
    }

    private void install() {
        if (server && includesPaper() && connection.getText().isBlank()) {
            connection.setText(radminAddress());
        }
        if (location.getText().isBlank() || (connection.getText().isBlank() && server)
                || (server && !agreement.isSelected())) {
            message(server ? "Choose a server folder, enter an address, and accept the EULA."
                    : "Choose your HMCL folder and the invite JAR your host sent you.");
            return;
        }
        final Path destination;
        final int publicPort;
        try {
            destination = Path.of(location.getText().strip()).toAbsolutePath().normalize();
            publicPort = server ? Integer.parseInt(port.getText().strip()) : 25576;
            if (publicPort < 1 || publicPort > 65535) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            message("Enter a valid folder and a port from 1 to 65535.");
            return;
        }
        String input = connection.getText().strip();
        boolean fresh = !server && clientMode.getSelectedIndex() == 1;
        boolean existingInstance = !server && !fresh && compatibleInstance(destination) != null;
        install.setEnabled(false);
        progress.setText("Installing… This can take a few minutes.");
        new SwingWorker<Path, Void>() {
            @Override protected Path doInBackground() throws Exception {
                if (server) {
                    String address = input;
                    if (includesPaper()) {
                        ensureRadmin(progress);
                        String detected = radminAddress();
                        if (!detected.isEmpty()) address = detected;
                    }
                    if (includesPaper() && Files.isRegularFile(destination.resolve("paper.jar"))) {
                        progress.setText("Upgrading existing DABOIS server…");
                        return upgradeServer(destination, address, publicPort, false);
                    }
                    return installServer(destination, address, publicPort);
                }
                if (!input.isEmpty()) return installPlayer(destination, Path.of(input), fresh);
                Path included = Files.createTempFile("dabois-invite-", ".jar");
                try {
                    payload(bundledInvite() ? "client-invite.jar" : "server-mod.jar", included);
                    return installPlayer(destination, included, fresh);
                } finally {
                    Files.deleteIfExists(included);
                }
            }
            @Override protected void done() {
                install.setEnabled(true);
                try {
                    installed = get();
                    open.setEnabled(true);
                    start.setEnabled(server);
                    launch.setEnabled(fresh);
                    progress.setText(server ? "Ready. Share the friends JAR and player code."
                            : existingInstance ? "Ready. Launch the Fabric instance you selected."
                            : "Ready. Open your launcher and select " + PROFILE + ".");
                    if (server && includesPaper()) console();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException e) {
                    progress.setText("Setup could not finish.");
                    message(e.getCause().getMessage());
                }
            }
        }.execute();
    }

    private static boolean bundledInvite() {
        return Setup.class.getResource("/payload/client-invite.jar") != null;
    }

    private void exportProfile() {
        String invite = connection.getText().strip();
        if (invite.isEmpty() && !bundledInvite()) {
            message("Choose the invite JAR from your host first.");
            return;
        }
        String[] formats = {"Modrinth, Prism or another .mrpack launcher", "CurseForge ZIP"};
        int choice = JOptionPane.showOptionDialog(frame, "Choose your launcher’s import format.", "Export profile",
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, formats, formats[0]);
        if (choice < 0) return;
        String extension = choice == 0 ? ".mrpack" : ".zip";
        var picker = new JFileChooser();
        picker.setSelectedFile(new File("DABOIS" + extension));
        if (picker.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        Path target = picker.getSelectedFile().toPath().toAbsolutePath();
        if (!target.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(extension)) {
            target = target.resolveSibling(target.getFileName() + extension);
        }
        if (Files.exists(target)) {
            message("Choose a filename that does not already exist.");
            return;
        }
        Path output = target;
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() throws Exception {
                try (InputStream mod = invite.isEmpty() ? Setup.class.getResourceAsStream("/payload/client-invite.jar")
                        : Files.newInputStream(Path.of(invite));
                     InputStream voice = Setup.class.getResourceAsStream("/payload/voice.jar")) {
                    if (mod == null || voice == null) throw new IOException("Setup could not find the required mods.");
                    writeProfile(output, choice == 0, mod, voice);
                }
                return null;
            }

            @Override protected void done() {
                try {
                    get();
                    message("Profile created. In your launcher, choose Import and open " + output.getFileName() + ".");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException error) {
                    message(error.getCause().getMessage());
                }
            }
        }.execute();
    }

    static void writeProfile(Path output, boolean modrinth, InputStream mod, InputStream voice) throws IOException {
        JsonObject manifest = JsonParser.parseString(modrinth ? """
                {"formatVersion":1,"game":"minecraft","versionId":"1","name":"DABOIS","files":[],"dependencies":{}}
                """ : """
                {"name":"DABOIS","version":"1","manifestType":"minecraftModpack","manifestVersion":1,
                "minecraft":{"modLoaders":[{"primary":true}]},"files":[],"overrides":"overrides"}
                """).getAsJsonObject();
        if (modrinth) {
            var dependencies = manifest.getAsJsonObject("dependencies");
            dependencies.addProperty("minecraft", GAME);
            dependencies.addProperty("fabric-loader", LOADER);
        } else {
            var minecraft = manifest.getAsJsonObject("minecraft");
            minecraft.addProperty("version", GAME);
            minecraft.getAsJsonArray("modLoaders").get(0).getAsJsonObject().addProperty("id", "fabric-" + LOADER);
        }
        Path temp = Files.createTempFile(output.getParent(), ".dabois-profile-", ".zip");
        try {
            try (var zip = new ZipOutputStream(Files.newOutputStream(temp))) {
                zip.putNextEntry(new ZipEntry(modrinth ? "modrinth.index.json" : "manifest.json"));
                zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("overrides/mods/DABOIS-Link.jar"));
                mod.transferTo(zip);
                zip.closeEntry();
                if (voice != null) {
                    zip.putNextEntry(new ZipEntry("overrides/mods/SimpleVoiceChat.jar"));
                    voice.transferTo(zip);
                    zip.closeEntry();
                }
            }
            Files.move(temp, output);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static boolean includesPaper() {
        return Setup.class.getResource("/payload/paper-plugin.jar") != null;
    }

    private static String serverJar(Path folder) {
        return Files.isRegularFile(folder.resolve("paper.jar")) ? "paper.jar" : "fabric-server-launch.jar";
    }

    private static String radminAddress() {
        try {
            return NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                    .filter(address -> address instanceof Inet4Address && address.getAddress()[0] == 26)
                    .map(InetAddress::getHostAddress).findFirst().orElse("");
        } catch (SocketException e) {
            return "";
        }
    }

    private static void ensureRadmin(JLabel progress) throws Exception {
        if (!radminAddress().isEmpty()) return;
        String os = System.getProperty("os.name");
        Path home = Path.of(System.getProperty("user.home"));
        Path downloads = Files.createDirectories(home.resolve(".dabois-setup/radmin"));
        String arch = System.getProperty("os.arch");
        if (os.startsWith("Windows")) {
            SwingUtilities.invokeLater(() -> progress.setText("Installing Radmin VPN…"));
            if (!windowsRadminInstalled()) {
                Path installer = downloads.resolve("Radmin_VPN_2.1.4951.1.exe");
                download(WINDOWS_RADMIN, WINDOWS_RADMIN_SHA256, installer);
                Process child = new ProcessBuilder(installer.toString(), "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART")
                        .redirectErrorStream(true).start();
                try (var stream = child.getInputStream()) { stream.transferTo(OutputStream.nullOutputStream()); }
                if (child.waitFor() != 0 || !windowsRadminInstalled()) {
                    throw new IOException("Radmin VPN could not be installed. Install it manually from radmin-vpn.com, then run setup again.");
                }
            }
            if (radminAddress().isEmpty()) {
                Path app = windowsRadminApp();
                if (app != null) new ProcessBuilder(app.toString()).start();
            }
        } else if (os.startsWith("Mac")) {
            SwingUtilities.invokeLater(() -> progress.setText("Preparing Radmin VPN…"));
            if (!arch.equals("aarch64")) throw new IOException("This Mac Radmin build requires Apple Silicon.");
            Path systemApp = Path.of("/Applications/Radmin VPN.app");
            Path userApp = home.resolve("Applications/Radmin VPN.app");
            if (Files.isDirectory(systemApp) || Files.isDirectory(userApp)) {
                new ProcessBuilder("/usr/bin/open", Files.isDirectory(systemApp) ? systemApp.toString() : userApp.toString()).start();
            } else {
                Path image = downloads.resolve("Radmin-VPN-Mac-0.3.3-arm64.dmg");
                download(MAC_RADMIN, MAC_RADMIN_SHA256, image);
                Files.createDirectories(userApp.getParent());
                Path mount = Files.createTempDirectory(downloads, "mac-image-");
                try {
                    runInstaller("/usr/bin/hdiutil", "attach", "-readonly", "-nobrowse", "-mountpoint", mount.toString(), image.toString());
                    try {
                        runInstaller("/usr/bin/ditto", mount.resolve("Radmin VPN.app").toString(), userApp.toString());
                    } finally {
                        runInstaller("/usr/bin/hdiutil", "detach", mount.toString());
                    }
                } finally {
                    Files.deleteIfExists(mount);
                }
                new ProcessBuilder("/usr/bin/open", userApp.toString()).start();
            }
        } else if (os.equals("Linux")) {
            SwingUtilities.invokeLater(() -> progress.setText("Preparing Radmin VPN…"));
            if (!arch.equals("amd64") && !arch.equals("x86_64")) throw new IOException("The packaged Linux Radmin client requires x86-64.");
            String folder = "openrad-v2.4.5-linux-x86_64";
            Path desktop = downloads.resolve(folder).resolve("openrad-desktop");
            if (!Files.isExecutable(desktop)) {
                Path archive = downloads.resolve(folder + ".tar.gz");
                download(LINUX_RADMIN, LINUX_RADMIN_SHA256, archive);
                runInstaller("tar", "-xzf", archive.toString(), "-C", downloads.toString(),
                        folder + "/openrad", folder + "/openrad-desktop");
            }
            new ProcessBuilder(desktop.toString()).directory(desktop.getParent().toFile()).start();
        } else {
            throw new IOException("Radmin setup is available on Windows, macOS and Linux.");
        }
        SwingUtilities.invokeLater(() -> progress.setText("Waiting for Radmin VPN network…"));
        for (int i = 0; i < 240; i++) {
            if (!radminAddress().isEmpty()) return;
            Thread.sleep(1000);
        }
        throw new IOException("Radmin VPN is installed. Open Radmin VPN, join or create a network, then run setup again.");
    }

    private static boolean windowsRadminInstalled() {
        return windowsRadminApp() != null;
    }

    private static Path windowsRadminApp() {
        for (String variable : new String[]{"ProgramFiles", "ProgramFiles(x86)"}) {
            String base = System.getenv(variable);
            if (base == null) continue;
            Path app = Path.of(base, "Radmin VPN", "Radmin VPN.exe");
            if (Files.isRegularFile(app)) return app;
        }
        return null;
    }

    private static void runInstaller(String... command) throws IOException, InterruptedException {
        Process child = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output;
        try (var stream = child.getInputStream()) {
            output = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (child.waitFor() != 0) {
            throw new IOException("Radmin setup helper failed. " + output.strip());
        }
    }

    private static Path installPlayer(Path destination, Path invite, boolean fresh) throws Exception {
        return fresh ? installFreshClient(destination, invite) : installClient(destination, invite);
    }

    private void message(String text) {
        JOptionPane.showMessageDialog(frame, text, "DABOIS Setup", JOptionPane.INFORMATION_MESSAGE);
    }

    private void reveal(URI uri) {
        try {
            if ("file".equals(uri.getScheme())) Desktop.getDesktop().open(Path.of(uri).toFile());
            else Desktop.getDesktop().browse(uri);
        } catch (Exception e) {
            message(uri.toString());
        }
    }

    private static String paperAddress() {
        String address = radminAddress();
        if (!address.isEmpty()) return address;
        try {
            return localAddress();
        } catch (SocketException e) {
            return "127.0.0.1";
        }
    }

    private static boolean paperOnly() {
        return Setup.class.getResource("/payload/paper-only") != null;
    }

    private static Path newServerFolder(Path home) {
        Path target = home.resolve("DABOIS Server");
        for (int number = 2; Files.exists(target, LinkOption.NOFOLLOW_LINKS); number++) {
            target = home.resolve("DABOIS Server " + number);
        }
        return target;
    }

    private static Path existingServer(Path home) {
        for (int number = 1; number <= 50; number++) {
            Path candidate = home.resolve(number == 1 ? "DABOIS Server" : "DABOIS Server " + number);
            if (Files.isRegularFile(candidate.resolve("paper.jar"))) return candidate;
            if (!Files.exists(candidate) && number > 1) break;
        }
        return null;
    }

    private static Path defaultServerFolder(Path home) {
        Path existing = includesPaper() ? existingServer(home) : null;
        return existing != null ? existing : newServerFolder(home);
    }

    private static void updateServerProperties(Path file, String address) throws IOException {
        var properties = new java.util.Properties();
        if (Files.isRegularFile(file)) {
            try (var in = Files.newInputStream(file)) { properties.load(in); }
        }
        properties.setProperty("listenAddress", address);
        if (address.startsWith("26.")) properties.setProperty("radminHost", address);
        else properties.remove("radminHost");
        if (!paperOnly() && !properties.containsKey("voicePort")) properties.setProperty("voicePort", "24454");
        Path parent = Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(parent, ".server-", ".properties");
        try {
            try (var out = Files.newOutputStream(temp)) { properties.store(out, "DABOIS Link"); }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Path upgradeServer(Path target, String address, int publicPort, boolean quick) throws Exception {
        if (!address.matches("[A-Za-z0-9.:-]{1,253}")) throw new IOException("Enter a hostname or IP address.");
        if (includesPaper() && NetworkInterface.getByInetAddress(InetAddress.getByName(address)) == null) {
            throw new IOException("Enter an address assigned to this computer. For Radmin, connect to its network first.");
        }
        if (!Files.isRegularFile(target.resolve("paper.jar")) || !includesPaper()) {
            throw new IOException("Choose a DABOIS Paper server folder to upgrade.");
        }
        Path paper = target.resolve("paper.jar");
        Path staging = Files.createTempFile(target, ".dabois-upgrade-", ".tmp");
        try {
            if (paperOnly() || quick) {
                payload("paper-runtime.jar", staging);
                if (!hash(staging, PAPER_SHA256).equalsIgnoreCase(PAPER_SHA256)) {
                    throw new IOException("The bundled Paper server failed verification.");
                }
                Files.move(staging, paper, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } else {
                download(PAPER_URL, PAPER_SHA256, paper);
            }
        } finally {
            Files.deleteIfExists(staging);
        }
        Path plugins = Files.createDirectories(target.resolve("plugins"));
        payload("paper-plugin.jar", plugins.resolve("dabois-link-paper.jar"));
        if (!paperOnly()) {
            if (quick) {
                payload("paper-voice.jar", plugins.resolve("voicechat-bukkit.jar"));
            } else {
                download(PAPER_VOICE_URL, PAPER_VOICE_SHA512, plugins.resolve("voicechat-bukkit.jar"));
            }
            Path voice = Files.createDirectories(plugins.resolve("voicechat"));
            Path voiceConfig = voice.resolve("voicechat-server.properties");
            if (Files.notExists(voiceConfig)) {
                Files.writeString(voiceConfig, "bind_address=127.0.0.1\nport=24454\n");
            }
        }
        Path modConfig = Files.createDirectories(target.resolve(ADMIN_CONFIG));
        if (Files.notExists(modConfig.resolve("restart.enabled"))) Files.createFile(modConfig.resolve("restart.enabled"));
        updateServerProperties(modConfig.resolve("server.properties"), address);
        Path source = target.resolve(".dabois-upgrade-mod.jar");
        try {
            payload("server-mod.jar", source);
            run(target, "-cp", source.getFileName().toString(), "link.dabois.HostSetup",
                    address, Integer.toString(publicPort), "DABOIS", Integer.toString(publicPort));
        } finally {
            Files.deleteIfExists(source);
        }
        try (var in = Setup.class.getProtectionDomain().getCodeSource().getLocation().openStream()) {
            Path setupJar = target.resolve("DABOIS-Setup.jar");
            Path pending = Files.createTempFile(target, ".dabois-setup-", ".tmp");
            try {
                Files.copy(in, pending, StandardCopyOption.REPLACE_EXISTING);
                Files.move(pending, setupJar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(pending);
            }
        }
        Files.writeString(target.resolve("Start DABOIS.cmd"), "@echo off\r\ncd /d \"%~dp0\"\r\n\""
                + java().toString() + "\" -jar DABOIS-Setup.jar manage .\r\n");
        Path shell = target.resolve(System.getProperty("os.name").startsWith("Mac")
                ? "Start DABOIS.command" : "Start DABOIS.sh");
        Files.writeString(shell, "#!/bin/sh\ncd -- \"$(dirname -- \"$0\")\" || exit 1\nexec '"
                + java().toString().replace("'", "'\\''") + "' -jar DABOIS-Setup.jar manage .\n");
        shell.toFile().setExecutable(true, true);
        return target;
    }

    private static Path installServer(Path target, String address, int publicPort) throws Exception {
        return installServer(target, address, publicPort, false);
    }

    private static Path installServer(Path target, String address, int publicPort, boolean quick) throws Exception {
        if (!address.matches("[A-Za-z0-9.:-]{1,253}")) throw new IOException("Enter a hostname or IP address.");
        boolean paper = includesPaper();
        if (paper && ((!quick && !paperOnly() && !address.startsWith("26."))
                || NetworkInterface.getByInetAddress(InetAddress.getByName(address)) == null)) {
            throw new IOException("Enter an address assigned to this computer. For Radmin, connect to its network first.");
        }
        if (Files.exists(target)) throw new IOException("Choose a new folder. Setup leaves existing servers and worlds alone.");
        Path parent = Files.createDirectories(target.getParent());
        Path work = Files.createTempDirectory(parent, ".dabois-server-");
        boolean complete = false;
        try {
            if (paper) {
                Path plugins = Files.createDirectory(work.resolve("plugins"));
                if (paperOnly()) {
                    Path runtime = work.resolve("paper.jar");
                    payload("paper-runtime.jar", runtime);
                    if (!hash(runtime, PAPER_SHA256).equalsIgnoreCase(PAPER_SHA256)) {
                        throw new IOException("The bundled Paper server failed verification.");
                    }
                } else if (quick) {
                    payload("paper-runtime.jar", work.resolve("paper.jar"));
                    payload("paper-voice.jar", plugins.resolve("voicechat-bukkit.jar"));
                } else {
                    download(PAPER_URL, PAPER_SHA256, work.resolve("paper.jar"));
                    download(PAPER_VOICE_URL, PAPER_VOICE_SHA512, plugins.resolve("voicechat-bukkit.jar"));
                }
                payload("paper-plugin.jar", plugins.resolve("dabois-link-paper.jar"));
                if (!paperOnly()) {
                    Path voice = Files.createDirectory(plugins.resolve("voicechat"));
                    Files.writeString(voice.resolve("voicechat-server.properties"), "bind_address=127.0.0.1\nport=24454\n");
                }
            } else {
                Path mods = Files.createDirectory(work.resolve("mods"));
                payload("server-mod.jar", mods.resolve("dabois-link.jar"));
                payload("voice.jar", mods.resolve("voicechat-fabric.jar"));
                var release = json(FABRIC + "installer").getAsJsonArray().get(0).getAsJsonObject();
                String version = value(release, "version");
                String installer = "https://maven.fabricmc.net/net/fabricmc/fabric-installer/" + version
                        + "/fabric-installer-" + version + ".jar";
                Path fabric = work.resolve("fabric-installer.jar");
                download(installer, text(installer + ".sha1").strip(), fabric);
                run(work, "-jar", "fabric-installer.jar", "server", "-dir", ".", "-mcversion", GAME,
                        "-loader", LOADER, "-downloadMinecraft");
                if (!Files.isRegularFile(work.resolve("fabric-server-launch.jar"))) {
                    throw new IOException("Fabric could not prepare the server.");
                }
                Files.delete(fabric);
            }
            Files.writeString(work.resolve("eula.txt"), "eula=true\n");
            Files.writeString(work.resolve("server.properties"),
                    "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=" + !paper + "\nmax-players=4\n");
            Path modConfig = Files.createDirectories(work.resolve(ADMIN_CONFIG));
            if (paper) Files.createFile(modConfig.resolve("restart.enabled"));
            Files.writeString(modConfig.resolve("server.properties"), paper
                    ? "listenAddress=" + address + "\n" + (address.startsWith("26.") ? "radminHost=" + address + "\n" : "")
                    + (paperOnly() ? "" : "voicePort=24454\n") : "voicePort=24454\n");
            Path source = work.resolve("client-mod.jar");
            if (paper) payload("server-mod.jar", source);
            run(work, "-cp", paper ? source.getFileName().toString() : "mods/dabois-link.jar", "link.dabois.HostSetup",
                    address, Integer.toString(publicPort), "DABOIS", paper ? Integer.toString(publicPort) : "25576");
            if (paper) Files.delete(source);
            try (var in = Setup.class.getProtectionDomain().getCodeSource().getLocation().openStream()) {
                Files.copy(in, work.resolve("DABOIS-Setup.jar"));
            }
            Files.writeString(work.resolve("Start DABOIS.cmd"), "@echo off\r\ncd /d \"%~dp0\"\r\n\""
                    + java().toString() + "\" -jar DABOIS-Setup.jar manage .\r\n");
            Path shell = work.resolve(System.getProperty("os.name").startsWith("Mac")
                    ? "Start DABOIS.command" : "Start DABOIS.sh");
            Files.writeString(shell, "#!/bin/sh\ncd -- \"$(dirname -- \"$0\")\" || exit 1\nexec '"
                    + java().toString().replace("'", "'\\''") + "' -jar DABOIS-Setup.jar manage .\n");
            shell.toFile().setExecutable(true, true);
            Files.move(work, target);
            complete = true;
            return target;
        } finally {
            if (!complete) {
                System.err.println("Incomplete setup files: " + work);
            }
        }
    }

    private static Path installFreshClient(Path target, Path invite) throws Exception {
        if (Files.exists(target)) throw new IOException("Choose a new folder for the fresh HMCL installation.");
        Path parent = Files.createDirectories(target.getParent());
        Path work = Files.createTempDirectory(parent, ".dabois-hmcl-");
        payload("hmcl.jar", work.resolve("HMCL.jar"));
        Path game = Files.createDirectories(work.resolve(".minecraft/versions")).getParent();
        installClient(game, invite);
        Files.writeString(work.resolve("Open HMCL.cmd"), "@echo off\r\ncd /d \"%~dp0\"\r\n\""
                + java() + "\" \"-Dhmcl.dir=%~dp0.hmcl\" -jar HMCL.jar\r\n");
        Path shell = work.resolve(System.getProperty("os.name").startsWith("Mac") ? "Open HMCL.command" : "Open HMCL.sh");
        Files.writeString(shell, "#!/bin/sh\ncd -- \"$(dirname -- \"$0\")\" || exit 1\nexec '"
                + java().toString().replace("'", "'\\''") + "' \"-Dhmcl.dir=$PWD/.hmcl\" -jar HMCL.jar\n");
        shell.toFile().setExecutable(true, true);
        return Files.move(work, target);
    }

    private static Path officialProfiles(Path root) {
        for (String name : new String[]{"launcher_profiles.json", "launcher_profiles_microsoft_store.json"}) {
            Path config = root.resolve(name);
            if (Files.isRegularFile(config)) return config;
        }
        return null;
    }

    private static Path installClient(Path root, Path invite) throws Exception {
        return installClient(root, invite, false);
    }

    static Path installClient(Path root, Path invite, boolean modOnly) throws Exception {
        Path instance = modOnly ? null : compatibleInstance(root);
        if (Files.isDirectory(root.resolve(".minecraft/versions"))) root = root.resolve(".minecraft");
        Path launcher = officialProfiles(root);
        if (!Files.isDirectory(root.resolve("versions")) && launcher == null && instance == null) {
            throw new IOException("Choose an official/HMCL game folder or a Fabric " + GAME + " launcher instance.");
        }
        if (instance != null && launcher == null) {
            Path mods = Files.createDirectories(instance.resolve("mods"));
            installMod(invite, mods.resolve("DABOIS-Link.jar"));
            payload("voice.jar", mods.resolve("voicechat-fabric-2.6.27+26.3.jar"));
            return instance;
        }
        try (JarFile jar = new JarFile(invite.toFile())) {
            if (jar.getJarEntry("fabric.mod.json") == null) {
                throw new IOException("That file is not a DABOIS invite JAR.");
            }
            try (InputStream in = jar.getInputStream(jar.getJarEntry("fabric.mod.json"))) {
                if (!"dabois_link".equals(value(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonObject(), "id"))) throw new IOException("Choose the DABOIS Link JAR from your host.");
            }
        }
        JsonObject fabric;
        Path version = Files.createDirectories(root.resolve("versions").resolve(GAME));
        if (Setup.class.getResource("/payload/fabric/profile.json") != null) {
            if (Files.notExists(version.resolve(GAME + ".json"))) payload("fabric/game.json", version.resolve(GAME + ".json"));
            try (var source = Setup.class.getResourceAsStream("/payload/fabric/profile.json")) {
                fabric = JsonParser.parseReader(new InputStreamReader(source, StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } else {
        String indexUrl = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
        JsonObject base = null;
        for (var entry : json(indexUrl).getAsJsonObject().getAsJsonArray("versions")) {
            var candidate = entry.getAsJsonObject();
            if (GAME.equals(value(candidate, "id"))) {
                base = candidate;
                break;
            }
        }
        if (base == null) throw new IOException("Minecraft " + GAME + " is unavailable.");
        download(value(base, "url"), value(base, "sha1"), version.resolve(GAME + ".json"));
        var baseMetadata = JsonParser.parseString(Files.readString(version.resolve(GAME + ".json"))).getAsJsonObject();
        var client = baseMetadata.getAsJsonObject("downloads").getAsJsonObject("client");
        download(value(client, "url"), value(client, "sha1"), version.resolve(GAME + ".jar"));
        fabric = json(FABRIC + "loader/" + GAME + "/" + LOADER + "/profile/json").getAsJsonObject();
        }
        if (!GAME.equals(value(fabric, "inheritsFrom"))) throw new IOException("Fabric returned an unexpected profile.");
        for (var library : fabric.getAsJsonArray("libraries")) {
            var lib = library.getAsJsonObject();
            String[] parts = value(lib, "name").split(":");
            if (parts.length != 3 || !value(lib, "name").matches("[A-Za-z0-9._+:-]+")) {
                throw new IOException("Fabric returned an unexpected library.");
            }
            String relative = parts[0].replace('.', '/') + "/" + parts[1] + "/" + parts[2] + "/"
                    + parts[1] + "-" + parts[2] + ".jar";
            String url = value(lib, "url").replaceAll("/+$", "") + "/" + relative;
            Path libraryPath = root.resolve("libraries").resolve(relative);
            if (Setup.class.getResource("/payload/fabric/profile.json") != null) {
                Files.createDirectories(libraryPath.getParent());
                payload("fabric/libraries/" + relative, libraryPath);
            } else {
                download(url, lib.has("sha1") ? value(lib, "sha1") : text(url + ".sha1").strip(), libraryPath);
            }
        }
        Path profile = root.resolve("versions").resolve(PROFILE);
        Path mods = Files.createDirectories(profile.resolve("mods"));
        if (modOnly) ClientSetup.installInto(invite, profile);
        else {
            installMod(invite, mods.resolve("DABOIS-Link.jar"));
            payload("voice.jar", mods.resolve("voicechat-fabric-2.6.27+26.3.jar"));
        }
        Path config = Files.createDirectories(profile.resolve(".hmcl/config")).resolve("instance-game-settings.json");
        if (Files.notExists(config)) Files.writeString(config, "{\"overrideProperties\":[\"runningDirectory\"]}");
        fabric.addProperty("id", PROFILE);
        Files.writeString(profile.resolve(PROFILE + ".json"), new GsonBuilder().setPrettyPrinting().create().toJson(fabric));
        if (modOnly) {
            for (String file : new String[]{"launcher_profiles.json", "launcher_profiles_microsoft_store.json"}) {
                Path candidate = root.resolve(file);
                if (Files.isRegularFile(candidate)) registerOfficial(candidate, profile);
            }
        } else if (launcher != null) registerOfficial(launcher, profile);
        return profile;
    }

    private static void registerOfficial(Path launcher, Path profile) throws IOException {
        try {
            String original = Files.readString(launcher);
            JsonObject data = JsonParser.parseString(original).getAsJsonObject();
            var profiles = data.getAsJsonObject("profiles");
            if (profiles == null) {
                profiles = new JsonObject();
                data.add("profiles", profiles);
            }
            var entry = new JsonObject();
            entry.addProperty("name", PROFILE);
            entry.addProperty("type", "custom");
            entry.addProperty("lastVersionId", PROFILE);
            entry.addProperty("gameDir", profile.toAbsolutePath().toString());
            profiles.add("dabois-fabric", entry);
            Path backup = launcher.resolveSibling(launcher.getFileName() + ".before-dabois");
            if (Files.notExists(backup)) Files.copy(launcher, backup, StandardCopyOption.COPY_ATTRIBUTES);
            Path staged = Files.createTempFile(launcher.getParent(), ".dabois-launcher-", ".tmp");
            try {
                Files.writeString(staged, new GsonBuilder().setPrettyPrinting().create().toJson(data));
                if (!Files.readString(launcher).equals(original)) {
                    throw new IOException("Close Minecraft Launcher, then run setup again.");
                }
                Files.move(staged, launcher, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(staged);
            }
        } catch (RuntimeException e) {
            throw new IOException("Minecraft Launcher’s profile file could not be read.", e);
        }
    }

    static void installMod(Path source, Path destination) throws IOException {
        byte[] previousInvite = null;
        if (Files.isRegularFile(destination)) {
            try (var old = new JarFile(destination.toFile())) {
                var previous = old.getJarEntry(INVITE);
                if (previous != null && previous.getSize() >= 0 && previous.getSize() <= 8192) {
                    try (var in = old.getInputStream(previous)) { previousInvite = in.readAllBytes(); }
                }
            }
        }
        Path staged = Files.createTempFile(destination.getParent(), ".dabois-mod-", ".pending");
        try {
            try (var next = new JarFile(source.toFile())) {
                if (previousInvite == null || next.getJarEntry(INVITE) != null) {
                    Files.copy(source, staged, StandardCopyOption.REPLACE_EXISTING);
                } else {
                    try (var output = new ZipOutputStream(Files.newOutputStream(staged))) {
                        for (var entries = next.entries(); entries.hasMoreElements();) {
                            var entry = entries.nextElement();
                            output.putNextEntry(new ZipEntry(entry.getName()));
                            try (var in = next.getInputStream(entry)) { in.transferTo(output); }
                            output.closeEntry();
                        }
                        output.putNextEntry(new ZipEntry(INVITE));
                        output.write(previousInvite);
                        output.closeEntry();
                    }
                }
            }
            Files.move(staged, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(staged); }
    }

    private static JsonElement json(String url) throws Exception { return JsonParser.parseString(text(url)); }
    private static String value(JsonObject obj, String name) { return obj.get(name).getAsString(); }

    private static HttpResponse<InputStream> request(String url) throws Exception {
        URI target = URI.create(url);
        if (!"https".equals(target.getScheme())) throw new IOException("The download source must use HTTPS.");
        var response = HTTP.send(HttpRequest.newBuilder(target).timeout(java.time.Duration.ofSeconds(90)).build(),
                HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            response.body().close();
            throw new IOException("The official download server could not serve a required file. Check your internet connection.");
        }
        return response;
    }

    private static String text(String url) throws Exception {
        try (var stream = request(url).body()) {
            return new String(stream.readNBytes(4_000_000), StandardCharsets.UTF_8);
        }
    }

    private static String hash(Path file, String expected) throws Exception {
        var digest = MessageDigest.getInstance(switch (expected.length()) {
            case 40 -> "SHA-1";
            case 64 -> "SHA-256";
            case 128 -> "SHA-512";
            default -> throw new IOException("Unsupported download checksum.");
        });
        try (var stream = new java.security.DigestInputStream(Files.newInputStream(file), digest)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void download(String url, String expected, Path target) throws Exception {
        if (!expected.matches("(?i)[a-f0-9]{40}|[a-f0-9]{64}|[a-f0-9]{128}")) throw new IOException("The source did not provide a valid checksum.");
        if (Files.isRegularFile(target) && hash(target, expected).equalsIgnoreCase(expected)) return;
        Path parent = Files.createDirectories(target.getParent());
        Path pending = Files.createTempFile(parent, ".download-", ".tmp");
        try {
            try (var stream = request(url).body()) { Files.copy(stream, pending, StandardCopyOption.REPLACE_EXISTING); }
            if (!hash(pending, expected).equalsIgnoreCase(expected)) throw new IOException("A downloaded file failed verification.");
            Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(pending); }
    }

    static void payload(String name, Path target) throws IOException {
        try (InputStream stream = Setup.class.getResourceAsStream("/payload/" + name)) {
            if (stream == null) throw new IOException("The setup bundle is missing " + name + ".");
            Files.copy(stream, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static Path java() {
        return Path.of(System.getProperty("java.home"), "bin", File.separatorChar == '\\' ? "java.exe" : "java");
    }

    private static Process process(Path folder, String... arguments) throws IOException {
        var command = new java.util.ArrayList<String>();
        command.add(java().toString());
        command.addAll(java.util.List.of(arguments));
        return new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true).start();
    }

    private static void run(Path path, String... args) throws Exception {
        Process child = process(path, args);
        try (InputStream log = child.getInputStream()) { Files.copy(log, path.resolve("setup.log"), StandardCopyOption.REPLACE_EXISTING); }
        if (child.waitFor() != 0) throw new IOException("Server setup failed. See setup.log in " + path);
    }

    private void console() {
        console(false);
    }

    private void console(boolean applying) {
        try {
            Path directory = installed;
            boolean paper = serverJar(directory).equals("paper.jar");
            Process child = process(directory, "-Xmx2G", "-jar", serverJar(directory), "nogui");
            start.setEnabled(false);
            var view = new JFrame("DABOIS Server");
            var output = new JTextArea(18, 64);
            output.setEditable(false);
            var command = new JTextField(35);
            var send = new JButton("Send command");
            var pair = new JButton("Player code");
            var admin = new JButton("Admin code");
            var invite = new JButton("Copy invite");
            var stop = new JButton("Save and stop");
            var controls = new JPanel();
            for (var item : new Component[]{command, send, pair, admin, invite, stop}) controls.add(item);
            var writer = new PrintWriter(child.getOutputStream(), true);
            send.addActionListener(e -> { writer.println(command.getText()); command.setText(""); });
            command.addActionListener(e -> send.doClick());
            pair.addActionListener(e -> writer.println("dablink code"));
            admin.addActionListener(e -> writer.println("dablink admin-code"));
            invite.setEnabled(Files.isRegularFile(directory.resolve("dabois-invite.txt")));
            invite.addActionListener(e -> {
                try {
                    String text = Files.readString(directory.resolve("dabois-invite.txt"));
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(text), null);
                } catch (IOException | IllegalStateException error) { message("Could not copy the invite. Open dabois-invite.txt in the server folder."); }
            });
            var closing = new java.util.concurrent.atomic.AtomicBoolean();
            stop.addActionListener(e -> {
                closing.set(true);
                writer.println("stop");
            });
            view.add(new JScrollPane(output));
            view.add(controls, BorderLayout.SOUTH);
            view.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            view.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override public void windowClosing(java.awt.event.WindowEvent event) {
                    if (!child.isAlive()) view.dispose();
                    else if (JOptionPane.showConfirmDialog(view, "Save the world and stop this server?",
                            "Stop server", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                        closing.set(true);
                        writer.println("stop");
                    }
                }
            });
            view.pack();
            view.setLocationRelativeTo(frame);
            view.setVisible(true);
            var restart = new java.util.concurrent.atomic.AtomicBoolean();
            var pendingCommit = new java.util.concurrent.atomic.AtomicBoolean(applying);
            if (paper) {
                Thread.startVirtualThread(() -> {
                    try {
                        while (!child.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) {
                            if (!pendingCommit.get() && Files.isRegularFile(directory.resolve(APPLY_REQUEST))) {
                                restart.set(true);
                                writer.println("stop");
                                return;
                            }
                        }
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            Thread.startVirtualThread(() -> {
                try (var reader = child.inputReader()) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String next = line;
                        SwingUtilities.invokeLater(() -> output.append(next + "\n"));
                        if (pendingCommit.get() && line.contains("DABOIS Link listening on TCP")) {
                            adminApply(directory, "commit");
                            pendingCommit.set(false);
                        }
                    }
                    child.waitFor();
                    if (restart.get() && child.exitValue() == 0) {
                        try {
                            adminApply(directory, "apply");
                            SwingUtilities.invokeLater(() -> { view.dispose(); console(true); });
                        } catch (Exception error) {
                            adminApply(directory, "rollback");
                            SwingUtilities.invokeLater(() -> { view.dispose(); console(); });
                        }
                        return;
                    }
                    if (pendingCommit.get()) {
                        adminApply(directory, "rollback");
                        SwingUtilities.invokeLater(() -> { view.dispose(); console(); });
                        return;
                    }
                } catch (Exception error) {
                    SwingUtilities.invokeLater(() -> message("Server management stopped. " + error.getMessage()));
                }
                SwingUtilities.invokeLater(() -> {
                    if (closing.get()) {
                        start.setEnabled(true);
                        view.dispose();
                        return;
                    }
                    output.append("\nServer stopped.\n");
                    start.setEnabled(true);
                });
            });
        } catch (IOException e) {
            message("Could not start the server. " + e.getMessage());
        }
    }

    private static void adminApply(Path directory, String action) throws Exception {
        run(directory, "-cp", "plugins/dabois-link-paper.jar", "link.dabois.AdminApply", action);
    }
}
