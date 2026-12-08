import java.nio.file.*;
import java.util.LinkedHashMap;
import java.util.zip.ZipFile;

class ClientSetupTest {
    private static final String FABRIC = """
            {"inheritsFrom":"26.3","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
             "libraries":[{"name":"net.fabricmc:fabric-loader:0.20.1"}]}
            """;

    public static void main(String[] args) throws Exception {
        Path mod = Path.of(args[0]);
        Path work = Files.createDirectories(Path.of(args[1]));
        Path official = Files.createDirectories(work.resolve("portable launcher/.minecraft"));
        Path custom = work.resolve("Games/My Fabric Instance");
        Files.createDirectories(official.resolve("versions/fabric-custom"));
        Files.writeString(official.resolve("versions/fabric-custom/fabric-custom.json"), FABRIC);
        var data = new com.google.gson.JsonObject();
        var profile = new com.google.gson.JsonObject();
        profile.addProperty("gameDir", custom.toString());
        profile.addProperty("lastVersionId", "fabric-custom");
        var profiles = new com.google.gson.JsonObject();
        profiles.add("fabric", profile);
        data.add("profiles", profiles);
        Files.writeString(official.resolve("launcher_profiles_microsoft_store.json"), data.toString());
        var found = new LinkedHashMap<Path, ClientSetup.Profile>();
        ClientSetup.inspect(official, found);
        require(found.get(custom).kind() == ClientSetup.Kind.READY, "custom official game directory");
        Path installed = ClientSetup.installInto(mod, custom);
        require(Files.mismatch(installed, mod) == -1, "raw mod payload");
        Path renamed = Files.move(installed, installed.resolveSibling("Old Custom DABOIS.jar"));
        require(ClientSetup.installInto(mod, custom).equals(renamed), "replace renamed existing mod");

        Path fresh = ClientSetup.prepare(found.values().stream()
                .filter(p -> p.kind() == ClientSetup.Kind.LAUNCHER).findFirst().orElseThrow()).file();
        require(Files.isRegularFile(fresh.resolve("mods/dabois-link.jar")), "fresh Fabric profile gets the mod");
        require(Files.readString(official.resolve("launcher_profiles_microsoft_store.json")).contains("fabric-custom"),
                "existing profile preserved");
        require(Files.readString(official.resolve("launcher_profiles_microsoft_store.json")).contains(Setup.PROFILE),
                "fresh launcher profile registered");

        Path prism = Files.createDirectories(work.resolve("external Prism/portable-instances/vanilla"));
        Files.writeString(prism.resolve("mmc-pack.json"), """
            {"components":[{"uid":"net.minecraft","version":"26.3"}]}
            """);
        ClientSetup.inspect(prism, found);
        require(found.get(prism.resolve(".minecraft")).kind() == ClientSetup.Kind.PRISM, "vanilla Prism found");
        Path freshPrism = ClientSetup.createPrism(mod, prism.getParent());
        ClientSetup.inspect(freshPrism, found);
        require(found.get(freshPrism.resolve(".minecraft")).kind() == ClientSetup.Kind.READY, "fresh Prism Fabric recognized");
        require(Files.isRegularFile(freshPrism.resolve(".minecraft/mods/dabois-link.jar")), "Prism payload installed");
        require(Files.notExists(prism.resolve(".minecraft")), "original Prism instance untouched");

        Path curse = Files.createDirectories(work.resolve("Moved CurseForge/Instances/Fabric pack"));
        Files.writeString(curse.resolve("minecraftinstance.json"), """
            {"gameVersion":"26.3","baseModLoader":{"name":"fabric-0.20.1"}}
            """);
        ClientSetup.inspect(curse, found);
        require(found.get(curse).kind() == ClientSetup.Kind.READY, "CurseForge Fabric profile recognized");

        Path modrinth = Files.createDirectories(work.resolve("Moved Modrinth/profiles/Existing profile"));
        Files.createFile(modrinth.getParent().getParent().resolve("app.db"));
        ClientSetup.inspect(modrinth, found);
        require(found.get(modrinth).kind() == ClientSetup.Kind.MODRINTH, "database-managed Modrinth discovered");
        Path pack = work.resolve("test.mrpack");
        try (var input = Files.newInputStream(mod)) { Setup.writeProfile(pack, true, input, null); }
        try (var zip = new ZipFile(pack.toFile())) {
            require(zip.getEntry("modrinth.index.json") != null && zip.size() == 2, "import pack contains only client mod");
        }

        Path hmcl = Files.createDirectories(work.resolve("portable hmcl/.minecraft"));
        Path hmclVersion = Files.createDirectories(hmcl.resolve("versions/fabric-custom/.hmcl/config")).getParent().getParent();
        Files.writeString(hmclVersion.resolve("fabric-custom.json"), FABRIC);
        Files.writeString(hmclVersion.resolve(".hmcl/config/instance-game-settings.json"),
                "{\"overrideProperties\":[\"runningDirectory\"]}");
        ClientSetup.inspect(hmcl, found);
        require(found.get(hmclVersion).kind() == ClientSetup.Kind.READY, "isolated HMCL found");
        require(!ClientSetup.compatibleId("fabric-loader-0.20.0-26.3"), "older loader rejected");
        require(!ClientSetup.compatibleId("fabric-loader-0.20.1-26.2"), "wrong Minecraft rejected");

        Path desktop = Files.createDirectories(work.resolve("Desktop"));
        Files.writeString(desktop.resolve("dabois-link.jar"), "keep this");
        Path saved = ClientSetup.writeDesktop(mod, desktop, "dabois-link.jar");
        require(Files.readString(desktop.resolve("dabois-link.jar")).equals("keep this")
                && Files.mismatch(saved, mod) == -1, "Desktop fallback avoids clobbering");
        System.out.println("Client setup profile, install, import, and Desktop fallback checks passed.");
    }

    private static void require(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }
}
