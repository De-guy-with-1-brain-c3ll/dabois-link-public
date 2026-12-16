# Code-only pairing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Pair server works with only the four-digit code on the same LAN/Radmin network.

**Architecture:** Shared `Discovery` UDP beacon class announces host port, voice port, certificate fingerprint and name on UDP 25577. `Host` starts the announcer; `PairScreen` listens while open and uses a discovered server when the invite box is empty, saving it as a normal world invite.

**Tech Stack:** Java 25, java.net DatagramSocket, Minecraft Fabric screen API.

**Spec:** docs/superpowers/specs/2026-12-16-code-only-pairing-design.md

## Global Constraints

- No new external dependency or internet service.
- Existing invite paste and packaged friends JAR remain fallbacks.
- Discovery port UDP 25577; beacon interval 1 second; stale entries removed after 6 seconds.

## Review Focus

- Beacon with wrong magic/version or oversized fields is ignored.
- No server found: Pair shows clear message instead of friends JAR error.
- Multiple hosts on network: selector cycles between them.
- Discovered invite saved so join works after restart.
- Server close stops beacon thread.

## Task 1: Discovery protocol and announcer

**Files:** Create `src/main/java/link/dabois/Discovery.java`; test `tests/DiscoveryTest.java`.

- [ ] Encode/decode beacon; validate fingerprint, ports, name, trailing bytes.
- [ ] `announce(name, port, voicePort, fingerprint)` broadcasts every second to each interface broadcast address and loopback; returns `Closeable`.
- [ ] `Listener` binds UDP 25577 with reuse address, `next()` waits up to 1s, returns `Server(host from packet source)` or null.
- [ ] Test round-trip, invalid rejection, and loopback announce/listen.

## Task 2: Host announce integration

**Files:** Modify `Host.java`, `HostSetup.java`, `WorldHosting.java`.

- [ ] `Host` computes certificate fingerprint, starts announcer with name/port/voicePort, closes it in `close()`.
- [ ] HostSetup stores `name` in server.properties; WorldHosting stores world name.

## Task 3: Pair screen discovery

**Files:** Modify `PairScreen.java`, `Guest.java`, `WorldHostingScreen.java`.

- [ ] PairScreen listens in background while open; stops in `removed()`/`onClose()`.
- [ ] Selector button cycles discovered servers when more than one.
- [ ] Blank invite uses selected discovered server; saves invite via `remember`; packaged invite fallback.
- [ ] Clear no-server message.
- [ ] Update hosting status text to code-only pairing.

## Task 4: Docs, build, release

**Files:** Modify `docs/index.html`, `docs/instructions.html`, `README.md`, `package.ps1` readme.

- [ ] Document join same LAN/Radmin and enter code only.
- [ ] Compile/test, build release v0.8.9, update Pages links, push.
