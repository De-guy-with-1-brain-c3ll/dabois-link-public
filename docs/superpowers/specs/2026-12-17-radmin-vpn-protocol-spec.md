# Radmin VPN protocol specification

Status: reverse-engineering notes for protocol interoperability, compiled 2026-12-17.
Scope: Radmin VPN 2.x control service, client wire protocol, peer transports (direct TCP, direct UDP, TCP relay), and Ethernet tunnel. This document describes what a compatible client must send and accept; it does not include an implementation.

Confidence markers used below:

- **Verified in official binary** — constant or behavior confirmed directly in the installed Radmin VPN 2.1.4952.2 binaries.
- **Observed in OpenRad** — implemented and exercised by the OpenRad interoperability client (MIT). OpenRad's Python reference also records matching offsets in `RvROLClient.dll`, but those individual offsets were not re-disassembled for this document.
- **Inferred** — implementation detail with limited direct evidence.

All multi-byte integer fields are big-endian unless explicitly marked little-endian.

## 1. Evidence and component map

Installed official components inspected on the analysis machine:

| Component | Version | Role |
| --- | --- | --- |
| `RvControlSvc.exe` | 2.1.4952.2 | Privileged service: registration, control sessions, peer coordination, relay/ENet scheduling, virtual adapter configuration. |
| `RvROLClient.dll` | 2.1.4952.2 | "Radmin Online" client library: connector/control protocol, ENet/TCP/relay connectors, HTTP/curl integration. |
| `RvUESClient.dll` | 2.1.4952.2 | UDP Endpoint Service client (NAT mapping discovery). Native symbols include `CStunSocket`, `TcpNatChecker`, `UESC_GetAddress`, `UESC_GetTcpNatType`. |
| `shelper.dll` | 4.0.0.4 | Cryptography helper: RSA session, SH password authentication, encrypted channel (`CChannel`), code-signature checks. |
| `Driver.1.2/RvNetMP60.sys` | 1.2.4817.0 | NDIS virtual Ethernet miniport `\Device\RVPNNETMP`; exchanges Ethernet frames with the service. |
| `RvRvpnGui.exe` | 2.1.4952.2 | Qt UI; talks to the service through `\\.\pipe\RadminVpnGuiChannel`. |

Direct evidence collected locally:

- `RvControlSvc.exe` embeds the 1536-bit RSA bootstrap modulus at file offset `0x120468` (first bytes `00 e5 a2 2d 75 76 26 a2 ...`).
- `shelper.dll` embeds the 1536-bit SH group prime at file offset `0xaa880` (first bytes `e6 34 47 1e 75 f2 d7 6a ...`).
- Registry `HKLM\SOFTWARE\WOW6432Node\Famatech\RadminVPN\1.0` stores the client's `RID`, `IPv4`, `IPv6`, `ServerAddress`, `FailServers`, and `ProxyServers`. On the analysis machine the fail-server list included `148.113.190.78`, `198.244.203.247`, `57.128.187.188`, and `57.129.148.10`.
- The service log (`C:\ProgramData\Famatech\Radmin VPN\service.log`) shows registration `#219135529, 26.67.222.21/fdfd::1a43:de15`, `Connected to server (15)`, and peer channels established through `UDP/incoming`, `UDP/outgoing`, `TCP/incoming`, and `TcpRelay/incoming`.
- The phonebook (`%LOCALAPPDATA%\Famatech\Radmin VPN\phonebook.rpb`) stores network membership metadata; it is not part of the wire protocol.
- `RvControlSvc` imports ENet-like per-peer counters (`ENET Peer.*`, `enet_host_service`) and `SHelper_*` crypto functions through `shelper.dll`; `RvROLClient.dll` imports `libcurl.dll` and `RvUESClient.dll`.

OpenRad (https://github.com/gringoestrangeiro/openrad, MIT) is used here as a cross-check and as the concrete behavioral description of the protocol. Its Python reference includes comments tying specific algorithms to `RvROLClient.dll` addresses (for example `0x100426e0`-style code addresses and `0x100699e0` for the SH group check). Those individual claims are marked "Observed in OpenRad" unless re-verified above.

## 2. Identity and addressing

- **RID**: unsigned 64-bit node identifier assigned by the service (for example `219135529` = `0x0D105029`). RID `0` is invalid in most contexts.
- **VIP**: unsigned 32-bit IPv4 address from `26.0.0.0/8`, assigned by the service (for example `26.67.222.21`).
- **Companion IPv6 address**: 16 bytes of the form `fd fd 00 00 00 00 00 00 00 00 00 00 <VIP bytes>`. The example maps to `fdfd::1a43:de15`. This 16-byte value is carried as an opaque field in registration and membership messages.
- **Deterministic VPN MAC**: `02:1a:` followed by the first four octets of the VIP. Example: `26.67.222.21` -> `02:1a:1a:43:de:15`.
- **Network ID**: 16-byte GUID assigned by the service for a Radmin network.
- **Connection ID (CID)**: unsigned 64-bit identifier for one peer connection attempt.
- **Server ID**: unsigned 32-bit identifier of the coordinator server, returned in `LoginComplete` and mixed into the direct-TCP rendezvous.

Network names are 1–255 UTF-16 code units, not all whitespace, with no control characters. Network passwords are 6–256 UTF-16 code units; on the wire a password is UTF-8 followed by a single NUL byte.

## 3. Wire primitives

### 3.1 TCP framing ("Framed")

Every record on a TCP control, peer, or relay stream is:

```text
u32  length            # big-endian, nonzero, <= 4 MiB for control; <= 64 KiB read limit for peer records
u8   body[length]
```

The 4-byte length is sent before the body. Reads must tolerate arbitrary TCP segmentation and records coalesced in one segment.

### 3.2 TLV records

Most control and peer handshake payloads are sequences of TLV records:

```text
u32  length            # length of value, big-endian
u32  tag
u8   value[length]
```

Rules seen in interoperable traffic and implementations:

- A single payload may contain at most 16,384 records and is limited to 4 MiB.
- Nested values (for example the body of a container tag) are themselves TLV sequences; unknown tags are skipped.
- Singleton fields must appear at most once. Repeated fields are explicitly allowed where noted (`0x127d` candidates, `0x1317` peers, `0x1315` networks, `0x1318` memberships, `0x131e` updates, `0x1333` public networks, `0x020001e1` event member/source, etc.).
- **u32**: 4-byte big-endian value (tag high byte commonly `0x01` or `0x0b`).
- **u64**: 8-byte big-endian value (tag high byte commonly `0x02`).
- **text16**: UTF-16BE code units followed by the two-byte terminator `00 01` (U+0001). An empty text is encoded as just `00 01`. The encoder used for compatibility caps text at 512 bytes including terminator; the parser accepts larger values up to 8192 bytes. Decoding is lenient for remote display names (unpaired surrogates/control characters become U+FFFD) but strict for registration data.
- **raw/bytes**: opaque length-delimited bytes (tag high byte `0x09`, `0x0a`, `0x0d`).
- **ascii host**: NUL-terminated ASCII bytes, e.g. an IPv4 literal, used by UES host list `0x0e00036c`.

Observed type convention: `0x01xxxxxx` = 32-bit integer, `0x02xxxxxx` = 64-bit integer, `0x03xxxxxx` = text16, `0x09000000`–`0x0d000000` = binary/GUID/credentials, `0x0bxxxxxx` = 4-byte option/flag, `0x0e00036c` = NUL-terminated ASCII. Containers use tags `0x12xx`/`0x13xx`.

### 3.3 CChannel encrypted record

Used for control-session payloads after SH rekey, and for peer-channel payloads after peer SH. It is a custom AES-256-CBC construction with a persistent chaining state and an 8-byte integrity trailer.

Parameters:

- Key: 32 bytes.
- Cipher: AES-256, encrypting one 16-byte block at a time in CBC mode.
- Encryption IV and decryption IV are separate, initialized to 16 zero bytes.
- After each record, the corresponding IV becomes the last ciphertext block of that record. State persists across records.
- `set_key` / `rekey` replaces only the AES key. Both IV states are **not** reset (Verified by the OpenRad Python reference against the binary, `PureCC.set_key` and `Channel::rekey`).

Encryption of plaintext `P` (`1 <= len(P) <= 4 MiB`):

```text
n     = ceil((len(P) + 9) / 16) * 16
filler = 0xcc repeated (n - len(P) - 9) times
region = P || filler                 # length n - 9
body   = region || auth8(region) || u8(n - len(P))
ciphertext = AES-256-CBC(key, IV_enc, body)
IV_enc = last 16 bytes of ciphertext
```

`n - len(P)` is in `9..=24` and is stored as the final plaintext byte. The filler byte value `0xcc` is what the native encoder emits; the native decoder does not verify that filler bytes equal `0xcc` (Observed in OpenRad; decoder only checks the padding length and trailer).

Decryption of ciphertext `C` (nonzero multiple of 16 bytes):

1. AES-256-CBC decrypt into `body`; update `IV_dec` to the last 16 bytes of `C` **even if verification subsequently fails**.
2. `pad = body[last]`. Require `9 <= pad <= 24` and `pad < len(body)`.
3. Require `auth8(body[0 .. len-9]) == body[len-9 .. len-1]`.
4. Plaintext is `body[0 .. len-pad]`.

Note that `auth8` covers the plaintext plus the `0xcc` filler, not the padding-length byte.

### 3.4 `auth8` checksum

`auth8(region)` is an 8-byte MAC-like checksum:

1. Interpret `region` in 8-byte chunks as little-endian unsigned 64-bit words; zero-pad the final partial chunk. Sum all words with wrapping 64-bit addition.
2. Take the 8-byte little-endian encoding of the sum.
3. Compute MD4 over those 8 bytes -> 16-byte digest.
4. Output byte `i = (digest[i] + digest[i + 8]) mod 256` for `i = 0..7`.

### 3.5 CRC-32 variant

Rendezvous checksums and ENET datagram checksums use a reflected-free CRC-32 with polynomial `0x04c11db7`:

- Start register at `0xffffffff`.
- For each byte: shift the top 8 bits through the polynomial (MSB-first), then XOR `((crc << 8) | byte)` — equivalently `crc = L(crc) ^ (byte * x^0?)` as implemented by `CRC_TABLE[(crc >> 24)] ^ ((crc << 8) | byte)`.
- Final checksum is `~crc`.

For ENET datagrams the first four bytes are the checksum field: compute the CRC with those four bytes treated as zero (i.e., over bytes `4..` starting from the state after absorbing four zero bytes), then store the non-inverted result.

## 4. RSA session bootstrap ("RSession")

A service connection starts with an RSA-encrypted secret that keys the initial CChannel.

Constants (Verified in official binaries / OpenRad):

- RSA modulus: 1536-bit, 192-byte value, embedded in `RvControlSvc.exe` at `0x120468`; the stored blob has a leading `00` byte.
- Public exponent: `65537`.
- Purpose values: `3` = registration/provisioning, `4` = normal attach, `5` = peer coordinator connection.

Construction:

1. Generate 64 random bytes `secret`.
2. Build the message `M = LE32(3) || LE32(0x4b) || LE32(purpose) || secret` (12 + 64 = 76 bytes).
3. Encode with PKCS#1 v1.5 type-2 padding to the modulus width: `00 02 || nonzero random padding || 00 || M`; padding must be at least 8 bytes and contain no zero bytes.
4. Compute `C = M^65537 mod N`, output as exactly `width` big-endian bytes (`width = 192` for the 1536-bit modulus).
5. Initial CChannel key is `secret[0..32]`. CChannel IVs start at zero.

On the TCP stream:

1. Client sends framed body `03 00 00 00` (four bytes).
2. Client sends framed body `C` (the RSA ciphertext).
3. Server replies with framed body `03 00 00 00` (echo).
4. Both sides switch to CChannel with the initial key. All subsequent SH messages are CChannel-encrypted records carrying SH records as plaintext.

The service is contacted at TCP port **17301**. The default bootstrap host used by OpenRad is `148.113.190.78`; the official client may be redirected to another host after authentication (operation `12`, see below).

## 5. SH password authentication

SH is an SRP-style password-authenticated key exchange used in three places:

- Control-session client authentication (against the client's issued credential, with `identity = RID`).
- Private network join (against the network password, with `identity = network_identity(name)`).
- Peer channel mutual authentication (with the per-connection password from `NewConnection`, server side uses its own RID as identity and the client uses the peer RID).

### 5.1 Constants and identity encoding

- Prime `N`: 1536-bit, 192 bytes, first bytes `e634471e75f2d76a0a3f5e252c5a6efb...`; embedded in `shelper.dll` at `0xaa880` (Verified in official binary).
- Generator `g`: `5` (sent as single byte `05`).
- Hash: SHA-1 (20 bytes).
- `identity_bytes(rid)`: take RID as 8 little-endian bytes, then swap bytes inside each 16-bit little-endian word. Example: `0x0000000000003039` -> `30 39 00 00 00 00 00 00` (Observed in OpenRad; described as `CreateClient` swapping bytes within each LE16 word).
- Big integer serialization (`BN_bn2bin` style) is minimal unsigned big-endian, with zero represented by an empty byte string.
- Padded form for hash inputs pads on the left with `0x00` to the prime width (192 bytes).

### 5.2 SH record format

Each SH message is a sequence of records:

```text
u32  word = (kind & 0xf8000000) | length
u8   body[length]
```

The top 5 bits are the kind; the low 27 bits are the body length. Parsers enforce body length `1..=0x2800` (10 KiB) and exact consumption with no trailing data.

Every message starts with a state/index record of kind `0x10000000` whose 4-byte body is the big-endian index. The index identifies the protocol message number and is checked strictly.

Record kinds:

| Kind | Meaning |
| --- | --- |
| `0x10000000` | state/index record (4-byte index) |
| `0x20000000` | hello / identity |
| `0x30000000` | prime N |
| `0x40000000` | generator g |
| `0x50000000` | salt |
| `0x60000000` | public value (A or B) |
| `0x70000000` | proof (M1 or M2) |

### 5.3 Message sequence

Control-session and peer client (initiator) sequence, with states `0 -> 2 -> 4 -> 6 -> 7`:

| Step | Index | Records | Direction | Content |
| --- | --- | --- | --- | --- |
| 1 | 1 | `[0x10000000 idx=1, 0x20000000]` | client -> server | RID as 8-byte **little-endian** |
| 2 | 2 | idx=2, prime `0x30000000`, generator `0x40000000`, salt `0x50000000` (16 bytes for peer server; service-controlled for control sessions) | server -> client | Group parameters |
| 3 | 3 | idx=3, `0x60000000` | client -> server | Client public `A = g^a mod N` |
| 4 | 4 | idx=4, `0x60000000` | server -> client | Server public `B` |
| 5 | 5 | idx=5, `0x70000000` | client -> server | Client proof `M1` |
| 6 | 6 | idx=6, `0x70000000` | server -> client | Server proof `M2` |

The server state machine (`ShServer`) runs in the reverse role: accepts hello (state 1), emits parameters (state 3), accepts A, emits B (state 5), accepts M1, emits M2 (state 7). It generates a random 16-byte salt and a private exponent `b`, rejects replayed/out-of-order messages, and consumes the handshake on failed proof.

Private exponent generation: a random 32-byte big-endian integer plus `N.bit_length()` (1536 for this group). OpenRad notes the native implementation adds the modulus **bit length**, not a masked value (Observed in OpenRad).

### 5.4 Computations

Let `password` be the raw password bytes (`rpassword` for bootstrap registration, the issued credential bytes for normal login, or the `NewConnection` password for peers). Password length must be > 5 bytes.

```text
x = int(SHA1(salt || SHA1(identity || ":" || password)))       # big-endian
v = g^x mod N
k = int(SHA1(N_bytes || left_pad(0x05, len(N_bytes))))          # base-1-style multiplier
u = int(SHA1(left_pad(A, 192) || left_pad(B, 192)))
```

Client (`a` private, `A = g^a mod N`):

```text
base   = (B - k*v) mod N
S      = base^(a + u*x) mod N
```

Server (`b` private):

```text
B      = (k*v + g^b) mod N
S      = (A * v^u mod N)^b mod N
```

Key derivation (40 bytes; first 32 bytes used as CChannel key after SH completion):

```text
shared_bytes = minimal_big_endian(S)
key40 = SHA1(shared_bytes || BE32(0)) || SHA1(shared_bytes || BE32(1))
```

Proofs:

```text
prefix = SHA1(N_bytes) XOR SHA1(g_bytes)        # byte-wise XOR of 20-byte hashes
M1 = SHA1(prefix || SHA1(identity) || salt || A || B || key40)
M2 = SHA1(A || M1 || key40)
```

Note: `prefix` uses `SHA1(g_bytes)` where `g_bytes` is `0x05` (not left-padded) in the observed implementation; `k` uses `g` left-padded to 192 bytes. `A` and `B` are minimal serializations in `M1`/`M2` and in the key, but left-padded to 192 bytes inside `u`.

After control-session SH step 6 verifies `M2`, the CChannel AES key is rekeyed to `key40[0..32]` while preserving CBC IV state. For peer channels, a fresh CChannel is created with `key40[0..32]` and zero IVs after SH completes (SH records themselves are sent unencrypted on the peer transport, except on the control session where they ride inside the RSA-keyed CChannel).

### 5.5 Network password verifier

Creating a private network sends a stored verifier instead of an interactive SH exchange (Observed in OpenRad):

```text
network_identity = CRC-64/ECMA-182 of UTF-16LE network name, init all-ones, poly 0x42f0e1eba9ea3693,
                   final complement (~crc)
identity8        = identity_bytes(network_identity)
password_bytes   = UTF-8(password) || 0x00
x                = int(SHA1(salt32 || SHA1(identity8 || ":" || password_bytes)))
verifier         = LE32(32) || salt32 || minimal_big_endian(5^x mod N)
```

The 32-byte salt is random per create request. The verifier is placed in tag `0x0a000307` inside container `0x1314`.

## 6. Control session

### 6.1 Bootstrap and redirect

- Connect TCP to the bootstrap host on port 17301 and complete RSession + SH as above.
- Registration uses purpose `3`, RID selected randomly in `1..=1000`, password `b"rpassword"`.
- Normal attach uses purpose `4` and the issued RID/credential.
- Peer coordination uses purpose `5` and the issued RID/credential.
- A server may answer any authenticated request with operation `12` (ServerRedirect): container `0x1238` -> container `0x1234` -> text `0x030001c9` = new IPv4 host. Redirect depth is bounded (OpenRad: 3–4 hops, visited set).

### 6.2 Login message

Client operation `0x0100031f` with value `20` (Login). Top-level records:

- `0x0100031f` = `20` (client operation; the same tag is used for all client operations).
- `0x010003e0` = `11` (protocol/client revision observed).
- Container `0x122f`: `0x0100023b` = `31`, `0x0100025a` = `0`, text `0x03000304` = node name.
- Container `0x1286`: `0x010001ec` = `8`, text `0x030001ed` = version string `"2.1.4951.1"`.
- Purpose 4 additionally contains container `0x1331` (OS/client profile) with these observed values:
  `0x01000337=10`, `0x01000338=0`, `0x01000339=19045`, `0x0100033a=0`, `0x0b00033b=0`, `0x0b00039f=1`, `0x010003c8=0`, `0x010003c9=34404`, `0x0b00033c=1`, `0x010003dc=1`.
- Purpose 4 and 5 include `0x01000343` = measured minimum SH round-trip latency in milliseconds (rounded to nearest, ties-to-even) if nonzero.
- Purpose 5 additionally includes `0x0200030b` = target peer RID (u64) and `0x01000377` = `0`.
- Purpose 3 omits the OS profile, latency, and peer fields.

### 6.3 Operation tag and operation codes

Every control/coordinator payload carries a singleton server-operation tag `0x01000320` with a u32 operation code. Client payloads carry `0x0100031f`.

Client operation codes observed:

| Code | Meaning |
| --- | --- |
| 2 | Request direct TCP candidates; also used with an advertisement container `0x1230` |
| 3 | Advertise mapped UDP endpoint (`0x1231`) |
| 20 | Login |
| 22 | Request relay ticket for CID |
| 28 | Advertise direct UDP endpoints (`0x127b`) |
| 39 | Join network / continue private-join SH (`0x131c`) |
| 43 | List/search public networks (`0x1332`) |
| 52 | Network management action (`0x1319`) |

Server operation codes observed:

| Code | Meaning |
| --- | --- |
| 6 | Direct TCP candidates response (root `0x1236`) |
| 7 | Mapped UDP candidate response (root `0x1237`) |
| 8 | Registration result ("Registered", root `0x1233`) |
| 9 | Optional registration/membership message |
| 11 | NewConnection peer offer (root `0x1235`) |
| 12 | ServerRedirect |
| 16 | Session disconnected / refusal |
| 21 | LoginComplete (may include server ID `0x0100025b` and UES hosts `0x1340`) |
| 23 | Relay offer (root `0x123f`) |
| 29 | Direct UDP candidates and nonce (root `0x127c`) |
| 37 | Network management/IP response (root `0x131a`) |
| 38 | Membership snapshot (root `0x1316`) |
| 40 | Join password challenge (`0x131c`) |
| 41 | Membership changes (root `0x131f`) |
| 42 | Membership changes / JoinApproved (`0x131f`) |
| 44 | Connection refused |
| 45 | Public network listing response (root `0x1334`) |

### 6.4 Registration (provisioning)

1. Authenticate with purpose `3`, temporary RID, password `rpassword`.
2. Send Login purpose `3` with desired node name.
3. On op `12`, follow redirect and repeat authentication at the new host.
4. Otherwise the first response must be op `21` (LoginComplete).
5. Next response must be op `8` (Registered). `0x1233` contains:
   - `0x020001e1` = assigned RID (u64)
   - `0x01000305` = assigned VIP (u32)
   - `0x03000304` = node name (text16)
   - `0x09000305` = 16-byte companion address
   - `0x0a0001c8` = issued credential bytes (password for later SH), length 6..4096
   - optional `0x0a0001c7` = legacy credential
   - `0x030001e2` = text16 server address (IPv4 literal for subsequent attach)

Registration is not blindly retried after Login is sent because the server may already have allocated a RID.

### 6.5 Normal attach

1. Authenticate purpose `4` to the issued `server_address` (port 17301) using issued RID and credential.
2. Send Login purpose `4` with node name and measured latency.
3. Read responses until own VIP pair appears, at most 8 messages in OpenRad:
   - First message must be op `21` (LoginComplete). It may contain container `0x1340` with repeated `0x0e00036c` NUL-terminated ASCII IPv4 addresses: authenticated UES hosts for UDP mapping discovery.
   - Subsequent messages are op `9` or op `38` (snapshot).
   - Op `38` contains root `0x1316`. Own address is the direct child pair `0x01000305` (VIP u32) + `0x09000305` (16-byte companion address) when both are present.

### 6.6 Membership model

Root containers:

- Snapshot: `0x1316`.
- Incremental changes: `0x131f`.

Entries inside a snapshot/changes root:

| Tag | Meaning | Fields |
| --- | --- | --- |
| `0x1315` | Network entry | `0x0d000309` 16-byte GUID; `0x03000306` name (text16); optional `0x0100030a` own role |
| `0x1317` | Peer entry | `0x020001e1` RID; `0x03000304` name; `0x01000305` VIP; optional `0x030001c9` coordinator address (text16); optional `0x010003a0` presence state |
| `0x1318` | Membership/role | `0x020001e1` RID; `0x0d000309` GUID; optional `0x0100030a` role |
| `0x131e` | Peer update (in changes) | `0x020001e1` RID; `0x0d000309` GUID; if `0x01000305` present: name, VIP, optional coordinator `0x030001c9`, optional state `0x010003a0`, role `0x0100030a`. Without VIP it is a role-only update. |
| `0x1323` | Network update | Same shape as `0x1315` |
| `0x131d` | Member removed/kicked | One or two `0x020001e1` RIDs (member, optional source) + `0x0d000309` GUID |
| `0x132e` | Network removed/deleted | `0x0d000309` GUID |
| `0x1366` | Presence update | `0x020001e1` RID + `0x010003a0` state |

Role values observed: `0` = applicant/pending approval (or excluded from traffic), `1`/`2` = active member or administrator. OpenRad's eligibility predicate rejects role `0` for either side and treats `1` and `2` as active. Exact distinction between role `1` and `2` is not fully documented here (Inferred: 1 = member, 2 = admin; the official UI strings mention Admin, Member, Applicant).

Presence state values observed: `1` and `5` are treated as online/eligible; `0` is offline (Observed in OpenRad). New peers announced incrementally with a coordinator address default to state `1`; full snapshot entries without presence remain at their known state or `0`.

A peer is eligible for direct connection when: RID != own RID, coordinator address present, state in `{1,5}`, shares a joined network where neither own nor peer role is `0`.

### 6.7 Network operations

All management actions use client op `52` with container `0x1319`:

```text
0x0100030c = action:
    1 = create
    2 = join (op 39 path uses 0x131c instead; op 52 join also exists in some paths)
    3 = leave
    4 = kick member
    7 = delete network
    8 = grant admin
    9 = revoke admin
0x02000340 = request ID (u64)
0x0100034a = context/sequence (u32)
... action-specific fields
```

Action-specific fields:

- Create: container `0x1314` containing `0x0b000308=0`, text `0x03000306` = network name, `0x0a000307` = network verifier.
- Leave / delete: `0x0d000309` = 16-byte network GUID.
- Kick / grant / revoke: `0x0d000309` GUID + `0x020001e1` member RID.
- Join: client op `39` with container `0x131c`:
  - public join: name `0x03000306`, `0x0b00033f=1`, request ID `0x02000340`, sequence `0x010003be`.
  - private join: name, `0x0b00033f=0`, SH hello blob in `0x0a00030e`, request ID, sequence.

Join/final response is op `37` with container `0x131a`:

- `0x02000340` request ID
- `0x0100030c` action/result code
- optional `0x010001d2` server error code
- join: container `0x1316` snapshot; leave/delete/create also include container `0x1315`, GUID, or context `0x0100034a` matching variant.

Private join SH continuation:

1. Server op `40` with container `0x131c`: optional request ID/sequence/context, `0x02000303` status (u64; nonzero refuses), `0x0a00030e` SH challenge blob. The blob equal to a state-index-0 record (`kind 0x10000000`, 4 zero bytes) means wrong password.
2. Client replies client op `39` containing only `0x0a00030e` = next SH message and `0x010003be` sequence for steps 1/3, until SH step 6 (`M2`) verifies. Server then finalizes with op `37`.
3. Op `42` may arrive with `0x131f` entries `0x131e` listing approved networks; OpenRad treats its `0x0d000309` GUIDs as additional JoinApproved evidence for a pending join.

### 6.8 Public network listing

- Client op `43`, container `0x1332`: request ID `0x02000340`, cursor `0x0200030f`, query text `0x03000306` (empty query is encoded as `00 01`).
- Server op `45`, container `0x1334`: request ID, cursor, and repeated `0x1333` entries each containing name `0x03000306` and reported count `0x01000341`.
- OpenRad queries with request ID `1`, cursor `0`; pagination uses the returned cursor.

## 7. Peer connection negotiation

The initiator opens a separate authenticated control session (purpose `5`) to the peer's coordinator address, sends Login purpose `5` with `0x0200030b` = peer RID, and then uses server operation messages to establish a path.

### 7.1 NewConnection offer

Server op `11` with:

- `0x020001c1` = connection ID (CID, u64)
- container `0x1235`: `0x020001e1` = remote peer RID, `0x0a0001cd` = per-connection password bytes (6..1024 bytes)

Both sides receive an offer, but as initiator the client requests candidates/relay; the acceptor waits for the initiator's advertisements and may request a relay later. Simultaneous outgoing connections are resolved deterministically: OpenRad converges on the lower-RID initiator.

### 7.2 Direct TCP

Advertisement (both sides, client op `2`):

```text
0x0100031f = 2
0x020001c1 = CID
container 0x1230 containing repeated 0x127d {
    text 0x030001c2 = IP literal
    u32  0x010001c3 = port
    optional u32 0x0b000360 = server flag    # not trust evidence
}
```

Server response op `6` has `0x020001c1` + container `0x1236` with the same `0x127d` candidate records. Candidates are deduplicated, capped (OpenRad uses 32/4 lanes depending on path), and reject unspecified/multicast/loopback (unless local server route)/broadcast.

Direct TCP connection:

1. Connect to candidate IP:port.
2. Send framed body (24 bytes):
   `00 14 00 01` + `BE64(initiator RID)` + `BE64(CID)` + `BE32(server_id)`.
   `server_id` is nonzero and comes from LoginComplete tag `0x0100025b` (OpenRad synthetic test uses `17`; real servers supply a nonzero ID).
3. Server validates identity/CID against the authenticated attachment session and replies with framed 4-byte body `CRC32(body[4..24])` (the CRC-32 variant in §3.5 over RID||CID||server_id).
4. Both sides proceed to peer SH and the tunnel service handshake (§8).

Incoming TCP listeners advertise the local interface address; OpenRad caps concurrent rendezvous validation at 4 and total accepted sockets at 8.

### 7.3 Direct UDP

Advertisement (client op `28`):

```text
0x0100031f = 28
0x020001c1 = CID
container 0x127b {
    repeated 0x127d { text 0x030001c2 = IP, u32 0x010001c3 = port }
    optional u32 0x0100020a = nonce (omitted/zero for initiator's first advert)
}
```

The acceptor picks a random 16-bit nonce (nonzero) and advertises its UDP candidates with that nonce. The initiator initially advertises UDP candidates with nonce `0`, then receives server op `29` containing `0x020001c1`, container `0x127c` with the acceptor's `0x127d` candidates and `0x0100020a` nonce. That nonce is used by both sides for punch packets.

Punch packet (7 bytes, UDP payload):

```text
u16 nonce
u16 remote_port
u16 local_port
u8  kind          # ASCII 'P' (0x50), 'A' (0x41), 'C' (0x43)
```

State machine:

- Both sides send `P` to each authenticated candidate (and learned ports on a candidate IP).
- On receiving valid `P` from an admitted source, reply with `A` to the source.
- On receiving valid `P` or `A`, the acceptor sends `C` and adopts the source endpoint.
- The initiator adopts the endpoint when it receives `C` (it may also accept direct peer traffic after `A`/`P` exchange per implementation).
- Resend interval: 100 ms for the first 2 seconds, then 250 ms. Punch attempts are bounded (OpenRad UDP attempt ~14 s).
- Source admission: exact candidate endpoints, or a different port on an already-authenticated candidate IP (up to 8 learned endpoints per rendezvous). No arbitrary host/port scanning.

Advertised sockets bind dual-stack (IPv6 unspecified with `IPV6_V6ONLY=0` on Windows) and advertise local addresses only on the interface used to reach the coordinator.

#### NAT mapping discovery (UES)

The initiator learns its server-reflexive UDP mapping using two authenticated UES hosts from LoginComplete tag `0x1340`.

- Choose two distinct hosts from the UES list; choose random UDP ports in `17301..=17399` on those hosts (OpenRad: `17301 + (rand_byte % 99)`).
- Send a 20-byte UDP request to each host: `u16 type=0x0001`, `u16 reserved=0x0000`, followed by a random 16-byte transaction ID.
- Parse a response of at least 20 bytes:
  - `u16 type=0x0101`
  - `u16 payload_length` (= bytes after the first 20)
  - `16-byte transaction` matching the request
  - zero or more attributes: `u16 kind`, `u16 len`, `value[len]`.
  - Attribute kind `1`, length `8`, value `u16 family=0x0001`, `u16 mapped_port`, `4-byte mapped IPv4` gives this socket's mapped endpoint (bytes `[0:2]` of value = `00 01`).
- Query both hosts concurrently, resend at 0/400/900/1500 ms, deadline 2500 ms. Compare mappings: both equal -> endpoint-independent; differ -> endpoint-dependent (use first host's observation for advertisement); one reply -> use it at deadline.

Mapped endpoint advertisement (client op `3`):

```text
0x0100031f = 3
0x020001c1 = CID
container 0x1231 {
    text 0x030001c4 = mapped IP literal
    u32  0x010001c5 = mapped port
    u32  0x0b0001dc = 0
    u32  0x0b0001db = 0
    optional u32 0x0100020a = nonce
}
```

Server op `7` returns `0x020001c1` + container `0x1237` with `0x030001c4` mapped IP, `0x010001c5` mapped port, and `0x0100020a` nonce. The initiator dials the returned mapped UDP candidate using the same punch/ENET procedure.

### 7.4 ENet reliable UDP transport

Once a UDP path is punched, peers run a reliable datagram protocol modeled on ENet over the connected UDP socket.

Datagram header:

- 4-byte checksum (CRC-32 variant over bytes `4..`, treating these four bytes as zero)
- 2-byte peer ID field: `remote_id | 0x8000` for reliable commands / timestamps present; bit `0x8000` indicates an 8-byte header, else 6-byte header
- if bit `0x8000` set: 2-byte timestamp in milliseconds since peer start
- followed by up to 32 commands.

Command kinds use the low 4 bits of the first command byte. Command fixed sizes (code table): `[0, 8, 40, 36, 8, 4, 6, 8, 24, 8, 12, 16]` for kinds 0..11.

Observed commands:

- **kind 1 — ACK** (8 bytes): `[flags=0x01, channel, seq_be16, ack_sequence_be16, recv_timestamp_be16]`. Reliable commands receive this acknowledgement echoing the original sequence and timestamp. Retransmission occurs after 400 ms, up to 20 tries; ACKs are sent for accepted reliable commands (duplicates are re-ACKed). Receive-window out-of-range commands are left unacknowledged so the sender retries.
- **kind 2 — CONNECT** (40 bytes):
  `[0x82, 0xff, seq=1 (BE16), outgoing_peer_id (BE16), mtu (BE16), u32 32768, u32 1, u32 0, u32 0, u32 5000, u32 2, u32 2, cookie (4 bytes)]`.
  Sent by the initiator after punching with `outgoing_peer_id=0`, `mtu=1400`, and a random 4-byte cookie.
- **kind 3 — VERIFY** (36 bytes): `[0x83, 0xff, seq=1, local_peer_id (BE16), mtu (BE16), u32 32768, u32 1, u32 0, u32 0, u32 5000, u32 2, u32 2]`. The receiver validates the CONNECT fields (`outgoing_peer_id < 0x7fff`, constants at offsets 12/24/28/32) and replies with VERIFY, adopting the peer's id/mtu/cookie. The initiator becomes connected on receiving VERIFY (sets remote id to verify's peer id, clamps mtu to 576..1400, clears CONNECT pending); acceptor becomes connected on ACK of its VERIFY.
- **kind 4 — DISCONNECT**: terminates the peer channel.
- **kind 6 — SEND_RELIABLE** (6-byte header + payload): `[0x86, channel=0, seq (BE16), payload_len (BE16), payload]`.
- **kind 8 — FRAGMENT** (24-byte header + payload): `[0x88, channel=0, seq (BE16), start_seq (BE16), piece_len (BE16), u32 count, u32 index, u32 total_len, u32 offset, payload]`. `seq == start_seq + index`; count `1..=128`; fragment payload max `mtu - 32` (1368 for mtu 1400); reassembled messages are ordered by start sequence; duplicate fragments are ignored; pieces must be contiguous and gap-free.
- Other kinds 5, 7, 9, 10, 11 are present in the parser size table and accepted/ignored as control commands; not all are used by OpenRad.

Reliability state:

- Send window 256 messages; receive reorder window 512 sequences; ready high-water 128; retry interval 400 ms; retry limit 20; liveness timeout 35 seconds; active-peer window 5 seconds.
- Messages are delivered strictly in order by message sequence (`start_seq` increments by fragment count for fragmented messages). Sequence arithmetic is 16-bit wrapping.
- The peer SH handshake records and all tunnel records are carried as reliable ENET payloads.

### 7.5 Relay

Client op `22` with `0x020001c1` = CID requests a relay ticket. Server op `23` contains:

- `0x020001c1` = CID
- container `0x123f`:
  - text `0x030001cb` = relay host IPv4 literal
  - u32 `0x010001cc` = relay port
  - `0x090001ca` = 256-byte relay ticket

Relay pairing on a framed TCP connection:

1. Connect to relay host:port.
2. Send framed plaintext TLV message (4-byte BE length + TLV):
   `0x010001df = 1`, `0x0100032b = 2`, `0x090001ca = ticket`.
3. Receive framed plaintext TLV response and require `0x010001df = 2` (a different value indicates rejection; OpenRad tests also see `3` from a test relay).
4. Then run the normal peer SH exchange and encrypted tunnel handshake (§8).

Direct paths get a head start before relay authentication (OpenRad: 4 seconds from ticket/received offer, up to 8 seconds for late-direct extension, up to 16 seconds while a direct attempt is actively progressing). The acceptor does not receive a relay ticket unsolicited; it requests one via client op `22` after a short delay (typically 2 seconds, or 300 ms in relay-only mode). Relay transport carries the same framed encrypted records as TCP; the relay itself only pairs tickets and forwards bytes.

## 8. Peer channel authentication and tunnel

After a transport path (direct TCP, direct UDP/ENET, or relay) is connected, the initiator runs SH as client with identity = remote peer RID; the acceptor runs SH as server with identity = own RID. Both use the same per-connection password from op `11`. On success:

- Channel key = `key40[0..32]`, fresh CChannel with zero IVs.
- Initiator sends two channel-encrypted records: `ef be ad de` and a random 16-byte UUID (version/variant bits not required by the receiver, OpenRad sets UUIDv4 bits). These serve as a simultaneous-connection race marker.
- Initiator sends SYN TLV, encrypted on the established CChannel:
  `0x01000302` = u32 version `8`; `0x09000304` = 6-byte MAC; `0x020001e1` = own RID.
- Acceptor validates the peer RID, version (`>= 5`), and unicast MAC; replies with SYN-ACK:
  `0x02000303` = u64 `0` (status); `0x01000302` = negotiated version (`min(peer, 8)`); `0x09000304` = its own 6-byte MAC (optional in SYN-ACK parsing on initiator).
- Initiator validates status 0, version, MAC; sends ACK: `0x02000303=0` + `0x01000302=version`.
- Acceptor requires ACK status 0 and matching version.

The initiator's implementation sends the marker/GUID/SYN immediately after SH; the acceptor receives and checks them in that order. The MAC used is the deterministic `02:1a:<VIP>` address from §2.

### 8.1 Tunnel records

Every encrypted channel record (plaintext inside CChannel) starts with a 2-byte big-endian kind:

| Kind | Format | Meaning |
| --- | --- | --- |
| `0` | `u16 kind=0`, then one or more envelopes | Ethernet frames |
| `3` | `u16 kind=3`, `u32 sequence` | keepalive request |
| `7` | `u16 kind=7`, `u32 sequence` | keepalive reply |

Ethernet envelope (repeated inside kind 0):

```text
u32 flags        # little-endian; must be 0 (no offload/compression)
u32 length       # little-endian; 14..=65535
u8  frame[length]  # Ethernet frame, MTU typically 1500 (max 1514)
```

Multiple envelopes may share one record; a malformed later envelope invalidates the whole record (no partial delivery). A record must contain at least one frame. The 2-byte kind and the 8-byte envelope fields are the only framing around Ethernet frames; the service/driver `RvNetMP60.sys` handles the local NDIS side.

Keepalive sequence is nonzero (`1..=0xffffffff`). On receiving kind `3`, reply with kind `7` carrying the same sequence. OpenRad sends a keepalive every 15 seconds and drops the peer if nothing is received for 65 seconds. Keepalives are not forwarded as Ethernet frames.

### 8.2 Ethernet semantics

- The VPN is a virtual Ethernet LAN on `26.0.0.0/8` (subnet mask `/8`, broadcast `26.255.255.255` and `255.255.255.255`).
- Each peer has VIP `26.x.y.z` and deterministic MAC `02:1a:<4 VIP bytes>`.
- Source validation: IPv4 frames must have source IP equal to the peer VIP and Ethernet source MAC equal to the peer MAC; group destinations must use the corresponding Ethernet group address (`ff:ff:ff:ff:ff:ff` for limited broadcast and `26.255.255.255`; `01:00:5e:...` for multicast). ARP requests must bind sender IP/MAC to the peer; ARP replies are handled more leniently on receive (arbitrary sender allowed) to accommodate proxy/gratuitous ARP.
- Forwarding: unicast IPv4/ARP to a known VIP goes to that peer's channel; broadcast/multicast/gratuitous ARP fan out to all eligible authenticated peers in joined networks. Outbound frames may be filtered by inclusion/exclusion policy; incoming broadcasts are delivered locally and not re-flooded.
- On establishing a channel, OpenRad sends a gratuitous ARP reply announcing its own VIP/MAC to the peer. The official client does the analogous action through the virtual adapter.

### 8.3 Traffic limits

- Ethernet frame length 14..=1514 bytes in normal operation (parser accepts up to 65535 but driver MTU is 1500).
- Peer record plaintext is carried inside CChannel; maximum ciphertext record is 4 MiB by channel check, but peer framing reads at most 64 KiB per record in OpenRad.
- UDP messages up to 65536 bytes are fragmented at `mtu - 32` (1400 -> 1368 payload bytes per datagram), up to 128 fragments.

## 9. Quick reference tables

### 9.1 Defaults and constants

| Item | Value |
| --- | --- |
| Official service TCP port | 17301 |
| OpenRad default bootstrap host | 148.113.190.78 |
| RSA modulus | 1536-bit, exponent 65537, width 192 bytes |
| RSA purpose values | 3 register, 4 attach, 5 peer coordinator |
| SH group | 1536-bit prime (hex below), generator 5 |
| SH hash | SHA-1 |
| SH salt | 16 random bytes (server/peer), service-defined on control |
| CChannel key | AES-256, 32 bytes |
| CChannel auth | `auth8` (MD4 over LE64 sum of LE64 words) |
| CChannel filler | `0xcc` |
| TCP frame | BE32 length + body |
| TLV | BE32 length + BE32 tag + value |
| Text | UTF-16BE + `00 01` |
| VIP subnet | 26.0.0.0/8 |
| Companion IPv6 | `fdfd::` + 4-byte VIP |
| MAC | `02:1a:` + 4-byte VIP |
| Relay ticket length | 256 bytes |
| Peer keepalive | kind 3 request / kind 7 reply, BE32 nonzero sequence |
| UES port range | 17301..=17399 |

SH prime (192 bytes):

```text
e634471e75f2d76a0a3f5e252c5a6efb48edad645d31d9ecbc400416e14f5c6c
2ed378602d6eb8e9478b99e6474932393538b4be7177e0e05d3aaed17b5ae87a
a20f3dad37af019518f45b6dde76b2bfdfb140f379cc15383b304b7975b90796
7553cd6fdaf08d68832b603120430a501067d21beb2ce2275a20036a2dc80f1c
9d3ab9221afd5baceda5c2a31077c54fc6f274aaeba17ddd0b5c68f4f8e751a8
90a58648147a82e6f4f532ccdc939a12942799a713500e17dd4f6ff216cd54c7
```

### 9.2 Selected TLV tags

| Tag | Type/meaning |
| --- | --- |
| `0x010001c3` | TCP/UDP candidate port (u32) |
| `0x010001c5` | mapped UDP port (u32) |
| `0x010001cc` | relay port (u32) |
| `0x010001d2` | network operation error code (u32) |
| `0x010001df` | relay pairing stage (u32: client sends 1, server replies 2) |
| `0x010001ec` | client protocol sub-version (value 8) |
| `0x0100020a` | UDP punch/mapping nonce (u32; 1..=65535) |
| `0x0100023b`, `0x0100025a` | Login identity fields (31, 0) |
| `0x0100025b` | coordinator/server ID (u32) in LoginComplete |
| `0x01000302` | tunnel service version (u32, 5..8; observed 8) |
| `0x01000305` | VIP (u32) |
| `0x0100030a` | role (u32) |
| `0x0100030c` | network action/result code (u32) |
| `0x0100031f` | client operation (u32) |
| `0x01000320` | server operation (u32) |
| `0x0100032b` | relay protocol selector (value 2) |
| `0x01000340` | request/correlation ID (u32) |
| `0x01000343` | measured SH latency ms (u32) |
| `0x0100034a` | context/sequence (u32) |
| `0x01000377` | connect option (value 0) |
| `0x010003a0` | peer presence state (u32) |
| `0x010003be` | join request sequence (u32) |
| `0x010003e0` | client protocol revision (value 11) |
| `0x020001c1` | connection ID (u64) |
| `0x020001e1` | RID (u64) |
| `0x02000303` | tunnel status / SYN-ACK status (u64; 0 = success) |
| `0x0200030b` | peer RID in connect Login (u64) |
| `0x0200030f` | listing cursor (u64) |
| `0x02000340` | request ID (u64) |
| `0x030001c2` | direct candidate IP (text16) |
| `0x030001c4` | mapped candidate IP (text16) |
| `0x030001c9` | peer coordinator/server address (text16) |
| `0x030001cb` | relay host (text16) |
| `0x030001ed` | client version string (text16) |
| `0x030001e2` | assigned server address (text16) |
| `0x03000304` | node name (text16) |
| `0x03000306` | network name/query (text16) |
| `0x090001ca` | 256-byte relay ticket |
| `0x09000304` | peer MAC (6 bytes) |
| `0x09000305` | companion IPv6/address (16 bytes) |
| `0x0a0001c7` | legacy credential (optional) |
| `0x0a0001c8` | issued credential bytes |
| `0x0a0001cd` | per-connection peer password |
| `0x0a000307` | network verifier blob |
| `0x0a00030e` | SH blob inside network join |
| `0x0b000308`, `0x0b00033b`, `0x0b00033c`, `0x0b00033f`, `0x0b00039f` | u32 option fields (values observed 0/1) |
| `0x0b0001db`, `0x0b0001dc`, `0x0b000360` | u32 option/flag fields |
| `0x0d000309` | network GUID (16 bytes) |
| `0x0e00036c` | ASCII IPv4 UES host + NUL |

Containers/roots: `0x122f`, `0x1286`, `0x1230`, `0x1231`, `0x1233`, `0x1234`, `0x1235`, `0x1236`, `0x1237`, `0x1238`, `0x123f`, `0x127b`, `0x127c`, `0x127d`, `0x1314`, `0x1315`, `0x1316`, `0x1317`, `0x1318`, `0x1319`, `0x131a`, `0x131c`, `0x131d`, `0x131e`, `0x131f`, `0x1323`, `0x132e`, `0x1331`, `0x1332`, `0x1333`, `0x1334`, `0x1340`, `0x1366`.

### 9.3 Operation code summary

Client (`0x0100031f`): `2` candidate request/advertise, `3` mapped UDP advertise, `20` login, `22` relay request, `28` UDP advertise, `39` join/SH continue, `43` public list, `52` network management.

Server (`0x01000320`): `6` TCP candidates, `7` mapped UDP, `8` registered, `9` message, `11` new connection, `12` redirect, `16` disconnected, `21` login complete, `23` relay offer, `29` UDP candidates+nonce, `37` network response, `38` networks snapshot, `40` join challenge, `41`/`42` membership changes/approval, `44` refused, `45` public list.

### 9.4 Login profile values (purpose 4)

`0x01000337=10`, `0x01000338=0`, `0x01000339=19045` (Windows 10 22H2 build), `0x0100033a=0`, `0x0b00033b=0`, `0x0b00039f=1`, `0x010003c8=0`, `0x010003c9=34404` (AMD64), `0x0b00033c=1`, `0x010003dc=1`. Version text is `2.1.4951.1` and protocol containers `0x010003e0=11`, `0x010001ec=8`.

## 10. Interoperability pitfalls and security notes

- **CBC chaining is global to a channel.** Never drop or fail to send an encrypted record after encrypting it; that desynchronizes IVs for all subsequent records. Decryption updates the IV before trailer verification, including for rejected records.
- **Rekey preserves IVs** on control sessions; peer channels start fresh with zero IVs after SH.
- **Padding length and `auth8` are unusual.** The trailer is not a standard MAC (MD4-based), and filler bytes are not validated by the official decoder.
- **PKCS#1 v1.5 has no signature.** The RSA bootstrap only encrypts a random secret; authenticate the server through SH proof `M2`. Do not trust unauthenticated redirects or candidate lists; bind candidates to the authenticated attachment/coordinator session and CID.
- **SH private exponent quirk.** Native generation adds the prime bit length (1536) to a 32-byte random integer; match this if deterministic differential testing matters, though any valid exponent works for interoperability.
- **Identity byte swapping** in SH is per-LE16-word, not simply the LE64 bytes of the RID.
- **Text terminator** is `00 01` (U+0001), not NUL. Use UTF-16BE.
- **Nested containers:** the value of `0x1236`, `0x1237`, `0x127b`, `0x127c`, `0x1316`, `0x131f`, etc. is itself a TLV sequence.
- **Role 0** means pending/applicant; do not forward traffic to or from members with role 0. Presence states other than 1/5 are not eligible for direct setup.
- **UDP punch is unauthenticated** (7-byte nonce/ports/letter); a valid punch only opens the path. Peer SH must still succeed before any Ethernet traffic is accepted. Sources are restricted to authenticated candidates or learned ports on those candidate IPs.
- **Relay ticket pairing is plaintext** TLV on the relay TCP stream before SH; the relay server itself does not authenticate peers.
- **Simultaneous attempts:** the race marker `ef be ad de` + 16-byte GUID + SYN exists to let the acceptor pick a single consistent channel when both peers dial; losing channels are closed.
- **IPv4 group mapping:** `26.255.255.255` maps to Ethernet broadcast, same as `255.255.255.255`; multicast `224/4` uses `01:00:5e` MAC mapping.
- **Service registration is not retried blindly.** If the response to the registering Login is lost, the client must recover the issued identity rather than register again.

## 11. Open questions

- Exact distinction between role codes `1` and `2` (likely member vs admin) and full UI behavior for kick/approve flows.
- Full semantics of server op `9` and op `41` versus `42` (snapshot/log vs change events) beyond fields consumed by OpenRad.
- Complete ENET command coverage (kinds 5, 7, 9, 10, 11), MTU/window negotiation edge cases, and whether official peers send ENET `DISCONNECT` on normal teardown.
- Native NAT traversal refinements (TCP NAT type checks in `RvUESClient.dll`, proxy server usage, IPv6/Teredo paths seen in official counters).
- Official relay server internals and any rate limits/ticket validation details.
- Whether official clients accept `2.1.4951.1` as a minimum interoperability profile across all server versions; current OpenRad evidence is against the observed 2.x service.

## 12. Sources

Local evidence:

- `C:\Program Files (x86)\Radmin VPN\RvControlSvc.exe` (2.1.4952.2) — strings, imports, registry/service behavior, embedded RSA modulus at `0x120468`.
- `C:\Program Files (x86)\Radmin VPN\shelper.dll` (4.0.0.4) — `SHelper_*` exports, embedded SH prime at `0xaa880`.
- `C:\Program Files (x86)\Radmin VPN\RvROLClient.dll` (2.1.4952.2), `RvUESClient.dll`, `Driver.1.2\RvNetMP60.sys` (1.2.4817.0).
- `C:\ProgramData\Famatech\Radmin VPN\service.log` — registration and `UDP`/`TCP`/`TcpRelay` transport logs.
- Registry `HKLM\SOFTWARE\WOW6432Node\Famatech\RadminVPN\1.0` — RID/IPv4/IPv6/server-list values.
- `%LOCALAPPDATA%\Famatech\Radmin VPN\phonebook.rpb` — network membership metadata.

Protocol reference:

- OpenRad (MIT), https://github.com/gringoestrangeiro/openrad — `src/config.rs`, `src/crypto.rs`, `src/session.rs`, `src/protocol.rs`, `src/network.rs`, `src/peer.rs`, `src/incoming.rs`, `src/udp.rs`, `src/tunnel.rs`, and `clients/python/radproto.py`, `clients/python/radvpn.py` (including fixture vectors and binary-offset annotations).
