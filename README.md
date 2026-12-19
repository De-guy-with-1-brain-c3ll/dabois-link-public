# DABOIS Link

[Download DABOIS Link](https://de-guy-with-1-brain-c3ll.github.io/dabois-link-public/) or open the [step-by-step setup guide](https://de-guy-with-1-brain-c3ll.github.io/dabois-link-public/instructions.html).

DABOIS Link adds **Pair server** to Minecraft Java 26.3 on Fabric. Paper hosts can share a seven-character direct code. Four-digit pairing also remains available. For local play, hosts announce themselves over UDP 25577 for LAN discovery, and online gameplay runs through OpenRad private networking. The mod downloads the patched OpenRad client mod and Fabric API into `mods/` on first game launch; the server installer bundles the OpenRad Paper plugin. The DABOIS relay only answers code→virtual-IP lookups; gameplay bytes do not pass through it. Invite text and the host-generated friends JAR still work as fallbacks. A separate one-time admin code unlocks the in-game server dashboard.

## Get started

For a dedicated Paper server, download [DABOIS Setup](https://de-guy-with-1-brain-c3ll.github.io/dabois-link-public/#downloads) and choose **Host a server**. To play, install the mod JAR in your Fabric profile.

1. Download [dabois-link.jar](https://github.com/De-guy-with-1-brain-c3ll/dabois-link-public/releases/download/v0.8.13/dabois-link.jar).
2. Put the JAR in the `mods` folder of your Minecraft Java 26.3 profile with Fabric Loader 0.20.1 or later.
3. Launch that profile and open **Multiplayer → Pair server**. Enter the case-sensitive seven-character Paper code and select **Pair**. This decodes the address and PIN locally and bypasses LAN selection and relay lookup. Four-digit codes still use LAN discovery first. If the lookup service is unreachable, enter the server’s `26.x.x.x` OpenRad IP and network password in the manual backup fields. Pasting the host’s invite still works as a fallback.

To host a single-player world or run a dedicated Paper server, follow the [setup guide](https://de-guy-with-1-brain-c3ll.github.io/dabois-link-public/instructions.html).

## Direct Paper pairing

Once OpenRad connects, run **dablink code** in the Paper console or select **Show current codes** in the admin dashboard. If only four digits appear, retry once OpenRad has assigned a 26.x.x.x address. Share the seven characters privately. They reversibly encode the address and current four-digit PIN. The client uses the default OpenRad network and virtual port 25565 and trusts the certificate on first contact. Request a fresh code after the address changes or the PIN expires.

New Fabric and Paper servers start with `white-list=false` and `enforce-whitelist=false` in Minecraft’s `server.properties`. DABOIS still checks new player PINs, reserves operator profiles for approval and remembers paired devices. Existing server settings are preserved.

## Updates from GitHub

DABOIS Link checks this repository’s releases when Minecraft or the server starts. In Minecraft, select **Multiplayer → Mod updates** to install the Fabric update. Paired administrators can stage the matching server update under **Server Admin → Updates**. It replaces the DABOIS Link JAR after Minecraft or the server exits. Restart the relevant process when prompted. The installed invite and saved pairing are reused.

The updater verifies the published GitHub asset digest and the Minecraft version before it stages a replacement. If the GitHub API is rate-limited, it uses the public release feed and the release’s `SHA256SUMS.txt` asset. Installing a server update requires the Paper plugin in `plugins/dabois-link-paper.jar` or the dedicated Fabric mod in `mods/dabois-link.jar`. Paper, Java, the launcher, and the VPN client have their own update paths.

## DAB013 protocol

### Host a single-player world

Install DABOIS Link in the host and players’ Fabric 26.3 profiles. In a single-player world, open the pause menu and select **Host World**. Choose the local address, then share the four-digit player code. Guests on the same LAN open **Multiplayer → Pair server**, enter the code, and select **Pair**; the world appears in their saved Multiplayer list. Pasting **Copy world invite** remains an optional fallback. Reuse the same address and port the next time you host. To close the connection, select **Stop hosting** or quit the world.

DAB013 is the connection protocol used by current DABOIS Link clients. It negotiates a six-byte preamble over pinned TLS before sending pairing, gameplay, voice, or administrator messages. The same listener also accepts the original DAB2 preamble and requests. Existing invites and device pairings work with both. Current clients can use DAB2 on older servers.

## Relay server

The lookup service at `wss://relay.dabois123413.dpdns.org/relay` maps codes to host OpenRad virtual IPs and private-network credentials. To run it elsewhere, use JDK 25 and a tunnel that forwards WebSocket traffic to port `8787`:

```sh
java -Xmx96m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -cp dabois-link.jar link.dabois.Relay --port 8787
```

The relay only forwards bytes; TLS stays pinned end-to-end between the player and the host. Set `relayUrl=none` in `config/dabois-link/server.properties` to disable the relay for a host, or set `relayUrl=` to another `wss://` endpoint.

## Manual Fabric host setup

1. Install Fabric Loader 0.20.1 or newer for Minecraft 26.3 on the dedicated server. Put `dabois-link.jar` in its `mods` directory. Use the server directory as the working directory for the following command.
2. Generate the friends JAR. Replace `play.example.net` with a public DNS name or IP that reaches the server. The last argument is the local listener port and can be omitted when it matches the public port.

   ```sh
   java -cp mods/dabois-link.jar link.dabois.HostSetup play.example.net 25576 DABOIS 25576
   ```

3. Allow inbound TCP 25576 for the mod. If the server is behind a router, forward the port to it. Keep Minecraft's usual port private. For HMCL offline profiles, set `server-ip=127.0.0.1` and `online-mode=false` in `server.properties`. The tunnel enforces the profile name bound to each credential. Keep the vanilla port on loopback so clients have to go through that check. An existing ZeroTier-only listener needs a planned cutover. Switching a running vanilla server to Fabric requires a restart.
4. Start the Fabric server. Share only `dabois-link-friends.jar` with players. Keep `config/dabois-link` on the server private. Save a backup of this directory to retain pairings and the server's certificate across migrations.
5. In the server console, run `dablink code`. Share that same code with everyone you want to invite. It lasts 15 minutes. `dablink rotate` issues a new code and keeps existing devices paired. Use `dablink revoke ExactPlayerName` to reset a profile so it can pair a different device.
6. In offline mode, a player using an existing operator name enters the same code. They then give you the eight-character device ID shown in their pairing screen. Run `dablink approve ExactPlayerName DeviceID`, then have them press **Pair** again. This protects operator profiles from someone else claiming the name just by knowing the shared code.

The standard TLS route needs a reachable address or relay. Builds that bundle embedded ZeroTier can also connect through a private ZeroTier network. Keep a reachable fallback for devices waiting for network authorization.

## Players

Add the JAR from your host to the Minecraft 26.3 Fabric profile's `mods` folder. Open **Multiplayer → Pair server**, enter the code from your host, then join the new saved server. Use the same Minecraft profile name on future launches. If you move to another device, ask for a new code.

The saved entry uses a local address because the mod forwards the connection for you. Keep the mod and its pairing file when moving your Minecraft profile.

For Simple Voice Chat, put the matching voice chat mod in the server and client profiles. Leave the server's `voice_host` empty. Set `voicePort` in `config/dabois-link/server.properties` to the voice mod's UDP port, then regenerate the friends JAR and restart. With that JAR, DABOIS Link carries voice over its own authenticated connection and sends it to the voice mod's local UDP listener. Players can use the same public address for gameplay and voice.

## Server Admin

A paired Super Operator opens **Multiplayer → Server admin** to manage the server inside Minecraft. The Players, Worlds, Mods and Settings tabs talk to the server over the same encrypted connection. Dashboard access is attached to the paired device, so reusing a player's offline name or join code cannot grant access.

Run the following from the server directory to grant the first paired device access.

```sh
java -cp mods/dabois-link.jar link.dabois.AdminBootstrap ExactPairedPlayerName
```

Use the dashboard to grant or remove Super Operator access, change in-game operator levels, ban or unban players, and set live difficulty. Worlds, server settings, and enable/disable changes to installed mod JARs are staged. The dashboard reserves ingress and management credentials for the host, and keeps the DABOIS Link JAR enabled. Install new third-party JARs directly on the host.

The systemd files in `deploy/` allow the dashboard to apply staged changes and restart. They use the DABOIS server directory, service user, and service name. Adjust those paths for another host. Install the companion script and units as root, enable the path unit, and create `config/dabois-link/restart.enabled` in the Minecraft server directory. The companion saves a copy of the active world before a restart and reverts settings and mod state if the link fails to start.

## Build

### Setup packages

Package the server-only desktop installer with `setup/package-desktop.ps1`. Pass the Paper setup JAR built with `-PaperOnly`, a Windows x64 Java 25 runtime, and an output directory. The script verifies the server setup JAR and bundles checksum-pinned Java 25 runtimes for macOS and Linux.

The **Play DABOIS** installers let players install a fresh copy of HMCL or add an isolated Fabric profile to an existing HMCL or Minecraft Launcher installation. Use the invite JAR from the host, or bundle it when packaging with `-FriendsJar`. The **Host DABOIS** installers create a fresh Fabric server, generate an invite, and open a server console with controls to show the pairing code and save and stop. Reopen this console with the **Start DABOIS** shortcut in the server folder. Hosting requires accepting the Minecraft EULA and choosing a route remote players can reach. The online installers download a verified Java runtime during setup.

Build the six setup ZIPs with `pwsh -File setup/package.ps1 -ModJar build/dabois-link.jar -GsonJar <gson.jar>`. They appear under `build/setup-packages`. Pass the multi-platform mod to include embedded ZeroTier on every supported platform.

The separate Mac offline installer bundles HMCL, Fabric, the configured DABOIS Link invite, and voice chat. It lets players set up a fresh HMCL folder or add the profile to an existing launcher. Cached Minecraft 26.3 files can be reused. On a clean Mac, Java 25 or later is required to launch HMCL, and uncached game files are downloaded on the first online launch. Run `setup/offline-mac/build-mac-offline.ps1 -FriendsJar <friends.jar>` to package it. The invite must include the Mac libraries for Apple Silicon and Intel. After preparing the profile, the installer offers to remove the standalone ZeroTier app using the vendor uninstaller. Keeping ZeroTier is the default. If the player chooses to remove it, the installer can carry the local ZeroTier identity into the new profile.

From this directory, run `pwsh -File build.ps1` with JDK 25. The build downloads Minecraft and Fabric build dependencies from their official sources. To reuse an installed client and libraries, pass `-MinecraftJar <path> -LibraryDirectory <path>`. The mod JAR is written to `build/dabois-link.jar`.

### Embedded ZeroTier

Run **Embedded ZeroTier build** in GitHub Actions to produce a JAR containing Windows x64, Linux x64, and macOS Intel and Apple Silicon libraries. For a local build, check out upstream [libzt 1.8.10](https://github.com/zerotier/libzt/tree/a6f6886a8c8c07249f9e5d0cae431848727fe845) with its submodules and build `native/zerotier` using CMake with `-DLIBZT_SOURCE=/absolute/path/to/libzt` and JDK 25. Install the resulting library and its upstream notices under `dabois-zt/<platform>-<arch>/` inside a resources directory. Pass that directory to `build.ps1 -NativeResources`.

This build uses the ZeroTier SDK inside Minecraft. The custom native layer joins a single configured network, uses TCP sockets only, enables TCP keepalive and disables Nagle's algorithm, and avoids automatic router port mapping. It creates no operating-system VPN adapter and runs no ZeroTier tray app or service. The server's existing certificate pin and device pairings still gate Minecraft, voice, and admin traffic.

1. Use a private ZeroTier network with IPv4 assignment. Put `ztNetwork=<16-digit-network-id>` and `ztHost=<embedded-server-managed-ipv4>` in the server's `config/dabois-link/server.properties`. If the managed address is not assigned yet, enter an intended free address, start the server, and assign that address to the embedded node in ZeroTier Central.
2. Set `server-ip=127.0.0.1` in Minecraft's own `server.properties` before retiring a system ZeroTier service. Start Minecraft with the native-enabled JAR and authorize the node ID printed at startup. Its identity is stored under `config/dabois-link/embedded-zerotier` and is separate from any previously installed ZeroTier service.
3. Generate the friends JAR with `HostSetup` and a reachable public fallback endpoint. Clients start their embedded node when they open Multiplayer. Authorize the node ID shown on **Pair server**. Players do not need a separate ZeroTier application or a ZeroTier account. Connections fall back to the existing invite route when the embedded transport is unavailable or cannot connect.

## Test

The transport test covers certificate pinning, a shared code, rotation, operator approval, saved credentials, status traffic, profile binding, and revocation. Run it in a disposable directory on JDK 25.

```sh
javac -cp /path/to/build/dabois-link.jar -d classes /path/to/tests/LinkTest.java
java -cp /path/to/build/dabois-link.jar link.dabois.HostSetup 127.0.0.1 35576 Test
java -cp 'classes:dabois-link-friends.jar' link.dabois.LinkTest
```

On Windows use `;` as the Java classpath separator. To measure actual gameplay, compare round-trip ping and server `tick query` figures with four players exploring freshly generated terrain. A direct connection can reduce relay delay. It cannot speed up the server's world simulation.

## License

The original DABOIS Link code is available under the [MIT License](LICENSE). Third-party components retain their upstream licenses and notices, including Fabric, Gson, the ZeroTier SDK and its dependencies, HMCL, and Simple Voice Chat. Minecraft game files are downloaded from Mojang during online setup or reused from the player's cache.
