# Code-only pairing via LAN/Radmin discovery

## Intent

Make **Pair server** work with only the four-digit player code. Players no longer
paste an invite, download a host-specific friends JAR, or type an address.

## Scope

- Dedicated Paper/Fabric servers and single-player **Host World** sessions.
- Same LAN or same Radmin VPN network. Plain internet access still needs Radmin,
  LAN, or a reachable port; no internet lookup service is added.

## Approaches considered

1. **LAN/Radmin beacon discovery (chosen).** Each host broadcasts a small UDP
   announcement on its interfaces. The Pair screen listens while open, finds the
   server, and pairs with the code. No external service or new dependency.
2. Paste invite / friends JAR (current). Rejected: keeps the extra requirement.
3. Type the host address manually. Rejected: still extra input; user asked for
   code only.

## Design

- New shared class `Discovery` in the mod (also packaged into the Paper plugin).
- Host broadcasts a UDP datagram every second on port `25577`: magic/version,
  TCP port, voice port, server certificate fingerprint, server name. Targets are
  each network interface's broadcast address plus loopback, so Radmin, LAN, and
  same-machine hosts are found. Host name is stored in the host's
  `config/dabois-link/server.properties`.
- Pair screen binds UDP `25577` with address reuse while open, collects beacons,
  and removes stale entries. The source IP of the datagram becomes the host
  address.
- If the invite box is empty and a server is discovered, **Pair** uses the
  selected discovered server. A selector appears when more than one is found.
  Existing invite paste and friends JAR still work as fallbacks.
- On success the discovered invite is saved like a pasted world invite, so the
  Multiplayer entry and saved pairing keep working after restart.

## Trade-offs

- Beacon is unauthenticated; someone on the same LAN/Radmin can spoof it. TLS
  still pins the announced certificate, and the host keeps its five-attempt
  5-minute pairing throttle. Out-of-band invite verification remains available
  when needed.
- Discovery requires UDP 25577 to pass on the shared network.
