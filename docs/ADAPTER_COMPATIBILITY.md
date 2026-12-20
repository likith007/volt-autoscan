# Adapter compatibility

Updated: 2026-12-20 (VOLT AutoScan 4.0.0 release candidate; adapter implementation unchanged from
2.0.0/3.0.x)

## Read this first: honest verification status

VOLT AutoScan now has real implementations for Bluetooth Classic SPP, Bluetooth Low Energy
(GATT), Wi-Fi TCP and USB/OTG serial. **None of these paths has been exercised against a
physical OBD-II adapter, ECU or vehicle in this build environment.** The unit tests use
deterministic fake transports, fake GATT clients and fake USB I/O; passing them proves the
code paths and framing/recovery logic, not hardware compatibility.

Consequences:

- No row in this document uses the `TESTED` label.
- `COMPATIBLE BY INTERFACE` means the app implements the standard interface/command path; it
  is not a promise that a specific brand, clone, firmware revision or vehicle will work.
- Adapter names, Bluetooth device names, BLE advertising names/manufacturer data, USB product
  strings and `ATI`/`STI` replies are **reported strings only**. They are never used to infer
  genuine chipset identity or a specific brand.
- Pairing, socket connect, GATT connect or USB permission success is **not** ECU success. A
  session only reaches connected/monitoring after adapter initialisation, a valid `0100`
  response containing a `41 00` PID bitmap, and live polling.
- The K2501 head unit ROM has a stripped/broken standard Bluetooth stack, so Bluetooth (and
  therefore BLE) cannot be exercised on that unit. See `docs/DEVICE_VALIDATION.md`.

### Compatibility labels

| Label | Meaning |
| --- | --- |
| `TESTED` | Reserved for hardware actually tested with a real adapter and ECU/vehicle. **Used by no hardware entry in this build.** |
| `COMPATIBLE BY INTERFACE` | Implemented against a standard/documented interface (for example ELM327 AT/OBD commands, standard CDC ACM, Wi-Fi TCP ELM327 port). Hardware is still not verified. |
| `PARTIALLY SUPPORTED` | Useful subset implemented (for example STN identification/ELM-compatible path only, or heuristic BLE GATT profile discovery). Hardware is not verified and some features are deliberately absent. |
| `NOT VERIFIED` | Generic/known adapter family may work through the ELM327-compatible path, but no adapter-specific protocol is implemented and no hardware testing has been performed. |
| `UNSUPPORTED` | Not implemented or deliberately rejected (unknown USB serial descriptors, J2534, DoIP, CAN FD-specific, extended UDS, proprietary diagnostics, ECU programming). |

## Implementation summary

The layers are separate so every physical transport feeds the same diagnostic engine:

- **Physical transport (`ObdTransport`)**: `BluetoothSppTransport`, `BleGattTransport`,
  `TcpObdTransport`, `UsbSerialTransport`. Each implements `open`, `write`, `readUntilPrompt`,
  `drain` and `close`.
- **Adapter command protocol (`AdapterDriver`)**: `Elm327AdapterDriver`, registered through
  `AdapterRegistry`. It performs ELM327 initialisation, optional STN `STI`/`STDI` probe,
  `0100` ECU verification and `ATDPN` protocol reporting.
- **Vehicle protocol model (`VehicleProtocol`)**: separates adapter-reported detection from
  the app's implemented generic OBD-II support and actual ECU response.
- **Shared diagnostic engine**: `Elm327Client` (serialised commands, framing, echo/prompt and
  error classification), `SensorDiscovery`, `MonitorEngine`, `Diagnostics` and the existing
  fuel/trip/health engines. No transport has its own duplicated OBD engine.

### Adapter command-set support

| Adapter command family | Implemented commands/capabilities | Compatibility label | Hardware status |
| --- | --- | --- | --- |
| ELM327-compatible (v1.5/v2.x clones and generic ELM327) | `ATZ`, `ATE0`, `ATL0`, `ATS0`, `ATH0`, `ATSP0`, `ATI`, `0100` ECU verification, `ATDPN`; generic Mode 01/02/03/04/07/0A requests | `COMPATIBLE BY INTERFACE` | **NOT VERIFIED** — fake transport tests only |
| STN / STN-based (STN1110/STN2120/STN2255 etc.) | ELM327-compatible path plus optional read-only `STI`/`STDI` identification probe when `STI` reports STN. No STN-specific commands, faster protocols, power control or proprietary features. | `PARTIALLY SUPPORTED` | **NOT VERIFIED** — fake transport tests only |
| OBDLink (MX+/CX etc.) | No OBDLink-specific protocol; only generic ELM327 commands if exposed by the adapter | `NOT VERIFIED` | **NOT VERIFIED** |
| vLinker (MC/BLE/Wi-Fi/USB) | No vLinker-specific protocol; generic ELM327 path/interface only | `NOT VERIFIED` | **NOT VERIFIED** |
| Veepeak (OBDCheck BLE/BLE+/Wi-Fi) | No Veepeak-specific protocol; generic ELM327 path/interface only; BLE GATT profile must be discovered/selected | `NOT VERIFIED` | **NOT VERIFIED** |
| Unknown/proprietary adapters, J2534, DoIP, CAN FD-specific, extended UDS, manufacturer proprietary diagnostics, ECU programming/flashing | Not implemented | `UNSUPPORTED` | Not applicable |

`STI`/`STDI` responses are optional probes. A missing/`?` response is treated as a normal
plain-ELM327 result and does not fail initialisation.

## Physical transport matrix

| Interface | Implementation | Adapter families | Compatibility label | Hardware test status | Notes |
| --- | --- | --- | --- | --- | --- |
| Bluetooth Classic RFCOMM/SPP | Existing `BluetoothSppTransport` preserved (`createRfcommSocketToServiceRecord` with SPP UUID and insecure fallback, cleanup on all failure/cancel paths) | Generic ELM327 Classic BT (v1.5/2.1), ELM-compatible adapters | `COMPATIBLE BY INTERFACE` | **NOT VERIFIED**; blocked on the tested K2501 by its ROM | Paired in Android system settings; no identity inference from device name |
| Bluetooth Low Energy GATT | `BleGattTransport` + `AndroidBleGattClient` (serialised GATT ops, scan lifecycle, connect, service discovery, CCCD notifications/indications, MTU request with fallback, read/write, timeouts, disconnect cleanup) | Generic ELM327 BLE, vLinker/Veepeak/OBDLink BLE in ELM-compatible mode | `COMPATIBLE BY INTERFACE` / `PARTIALLY SUPPORTED` depending on GATT profile | **NOT VERIFIED** | No universal BLE UUID is assumed; profile resolution and notes below |
| Wi-Fi TCP | `TcpObdTransport` + `WifiFacade` (configurable local IP/port/timeout, per-socket Wi-Fi binding when Wi-Fi is not the default route, prompt framing, partial reads/writes, recovery) | Wi-Fi ELM327 adapters, ELM-compatible Wi-Fi adapters | `COMPATIBLE BY INTERFACE` | **NOT VERIFIED** | TCP only; **UDP is not implemented and not advertised**. Only private/loopback/link-local numeric IPs or `localhost` are accepted; no subnet scan is performed |
| USB / OTG serial — CDC ACM | `CdcAcmSerialDriver` + `UsbSerialTransport` + `UsbSerialFacade` | USB ELM327 adapters exposing standard CDC ACM | `COMPATIBLE BY INTERFACE` | **NOT VERIFIED** | Pure Java, no root/native library; standard COMM+CDC_DATA layout and single-interface "castrated" ACM layout |
| USB / OTG serial — FTDI | `FtdiSerialDriver` | USB ELM327 adapters using FT232R/FT2232H/FT4232H/FT232H/FT231X | `COMPATIBLE BY INTERFACE` | **NOT VERIFIED** | VID `0x0403`, PIDs `0x6001`, `0x6010`, `0x6011`, `0x6014`, `0x6015`; handles 2-byte modem status header and baud encoding |
| USB / OTG serial — CP210x | `Cp21xxSerialDriver` | USB ELM327 adapters using CP2102/CP2103/CP2104/CP2109 (CP2105/CP2108 single-port path only; multi-port not specifically handled) | `COMPATIBLE BY INTERFACE` | **NOT VERIFIED** | VID `0x10C4`, PIDs `0xEA60`, `0xEA70`, `0xEA71` |
| USB / OTG serial — CH340/CH341 | `Ch34xSerialDriver` | USB ELM327 adapters using CH340/CH341A | `COMPATIBLE BY INTERFACE` | **NOT VERIFIED** | VID `0x1A86`, PIDs `0x7523`, `0x5523`; clone revisions can differ in vendor responses |
| USB unknown descriptors/interfaces | No driver matched | Any other USB device | `UNSUPPORTED` | Not applicable | Shown as `UNSUPPORTED`; never opened and no bytes sent |

### BLE GATT profiles

There is **no single universal OBD-II BLE service/characteristic UUID**. `BleProfileRegistry`
resolves profiles from the services actually discovered after connecting, either as a
user-selected known interface profile or via `auto` (known profiles in order, then a heuristic
writable + notify/indicate characteristic pair in a non-standard service). Every profile is a
GATT interface description, not a brand guarantee, and all are hardware-unverified.

| Profile id | Service / write / notify | Label | Notes |
| --- | --- | --- | --- |
| `ffe0-ffe1` | `FFE0` / `FFE1` / `FFE1` | `COMPATIBLE BY INTERFACE` | Community-reported BLE serial bridge; not universal, not hardware-verified |
| `fff0-fff2` | `FFF0` / `FFF2` / `FFF1` | `COMPATIBLE BY INTERFACE` | Some adapters swap/omit characteristics; not hardware-verified |
| `nordic-uart` | `6E400001-…` / `6E400002-…` / `6E400003-…` | `COMPATIBLE BY INTERFACE` | Generic Nordic UART bridge; only if adapter exposes it; not hardware-verified |
| `auto` heuristic | Discovered writable characteristic + notify/indicate characteristic in a non-standard service | `PARTIALLY SUPPORTED` | Ignores Generic Access/Attribute/Device Information/Battery services; not hardware-verified |

BLE lifecycle and reliability details:

- Scanning is user-initiated, bounded to 12 seconds, lists nearby BLE devices only for
  explicit selection, never auto-connects, and requires Bluetooth scan permission
  (`BLUETOOTH_SCAN` on API 31+, location on API 29–30). Scanning stops on timeout, failure,
  dialog dismissal/activity teardown or permission loss.
- GATT operations are serialised through `AndroidBleGattClient`; each connect, discovery, MTU
  request, CCCD write, characteristic write/read has a timeout. API 33+ write/read overloads
  are used behind version guards; older releases use the deprecated forms.
- Notifications and indications are enabled by writing the CCCD (`00002902-…`) according to
  the characteristic's properties; a missing CCCD fails cleanly with an unsupported-adapter
  error.
- MTU is requested (default target 247, clamped 23–517). If negotiation fails, the transport
  keeps the default ATT MTU (23) and records `mtuNegotiationError`; writes are chunked to
  `MTU − 3` bytes (at least 20 bytes).
- Incoming notification/indication fragments are accumulated until the ELM `>` prompt.
  Disconnect, open failure, write failure and close all release the GATT client and listener;
  late callbacks from a replaced GATT instance are ignored. GATT status codes 133/8/19/22/34
  get human-readable recovery guidance.

### Wi-Fi TCP endpoint rules

- Configurable host, port (default 35000) and connect timeout (500–30 000 ms; default 5000 ms).
- Accepted hosts: `localhost` or numeric IPv4/IPv6 literals that are loopback, RFC1918 private
  (`10/8`, `172.16/12`, `192.168/16`), link-local (`169.254/16`, `fe80::/10`) or IPv6 ULA
  (`fc00::/7`). Public addresses, multicast/broadcast and hostnames are rejected.
- No UDP, no port sweep, no subnet scan, no arbitrary network probing. No data is sent until
  the user explicitly taps connect and the ELM327 initialisation sequence runs.
- When Wi-Fi is not the active/default network, `WifiFacade` binds only the new socket to an
  available Wi-Fi network using `Network.bindSocket`. This lets an adapter's internet-less
  Wi-Fi network work without changing process-wide routing, so there is no global route to
  restore. If binding is unnecessary or no Wi-Fi network is reported, the default route is
  used. Failure to bind returns a recovery hint to join the adapter's Wi-Fi network.
- `TcpObdTransport` handles partial reads/writes, prompt reassembly, multiple responses,
  timeouts, EOF and typed I/O errors with recovery hints.

### USB/OTG integration

- USB host support is optional (`android.hardware.usb.host` `required="false"`). No root is
  required. The app requests per-device permission with a package-scoped `PendingIntent` and
  broadcast receiver, claims the required interfaces with force-detach from kernel drivers,
  and unregisters its detach receiver on close. A missing/denied permission or timed-out
  request is reported as a permission error; no USB data is read.
- Detaching the adapter marks the transport detached; reads/writes fail with
  `DEVICE_DETACHED` and the session reconnects when the device is available again with
  permission. Interface claim failure releases all claimed interfaces and closes the device.
- The four chipset drivers are pure Kotlin/Java using `UsbDeviceConnection` control/bulk
  transfers, so there are **no native `.so` libraries** and the APK works on `armeabi-v7a`
  (K2501-class 32-bit ARM) and `arm64-v8a`. Driver protocol constants/sequences are based on
  public chipset documentation and the MIT-licensed `usb-serial-for-android` reference; see
  `THIRD_PARTY_NOTICES.md`.
- Attached devices with unknown VID/PID/interfaces are listed as `UNSUPPORTED` and are never
  opened. A selected target is re-verified against the attached VID/PID and chipset before
  use; a reused device path is not trusted blindly. Baud rate range is 1200–3 500 000 with
  driver-specific validity checks (for example FTDI rejects excessive baud deviation).

## Vehicle protocol matrix

The adapter performs low-level bus timing/init. The app sends generic OBD-II requests through
the ELM327 command set and decodes standard replies. `VehicleProtocol.fromElmCode` maps the
`ATDPN` code to a protocol and keeps four questions separate: **detected** (adapter reported
a valid code), **implemented** (app's generic OBD-II path supports it), **ECU responding**
(valid `0100`/heartbeat), and **hardware tested** (always `false` in this build).

| ELM code | Protocol | Detected | Implemented by app (generic OBD-II requests) | ECU response verified | Hardware tested |
| --- | --- | --- | --- | --- | --- |
| 1 | SAE J1850 PWM (41.6 kbit/s) | If adapter reports `1` | Yes | Yes, when a valid `0100` reply is observed | **No** |
| 2 | SAE J1850 VPW (10.4 kbit/s) | If adapter reports `2` | Yes | Same | **No** |
| 3 | ISO 9141-2 (5 baud init) | If adapter reports `3` | Yes | Same | **No** |
| 4 | ISO 14230-4 KWP2000 (5 baud init) | If adapter reports `4` | Yes | Same | **No** |
| 5 | ISO 14230-4 KWP2000 (fast init) | If adapter reports `5` | Yes | Same | **No** |
| 6 | ISO 15765-4 CAN (11-bit, 500 kbit/s) | If adapter reports `6` | Yes | Same | **No** |
| 7 | ISO 15765-4 CAN (29-bit, 500 kbit/s) | If adapter reports `7` | Yes | Same | **No** |
| 8 | ISO 15765-4 CAN (11-bit, 250 kbit/s) | If adapter reports `8` | Yes | Same | **No** |
| 9 | ISO 15765-4 CAN (29-bit, 250 kbit/s) | If adapter reports `9` | Yes | Same | **No** |
| A | SAE J1939 CAN (29-bit, 250 kbit/s) | If adapter reports `A` | No (`DETECTED_UNSUPPORTED`) | No | No |
| B/C | User CAN 1/2 | If adapter reports `B`/`C` | No (`DETECTED_UNSUPPORTED`) | No | No |
| unknown / missing `ATDPN` code | Unknown / not reported | No | No | Not tied to a protocol | No |

- A detected-but-unimplemented code is reported honestly as `DETECTED_UNSUPPORTED`; the
  session does not claim protocol support for it.
- If `ATDPN` returns `?` or an invalid value (including a lone `A` auto prefix), protocol
  detection is reported as unknown and the `VEHICLE_PROTOCOL_DETECTED` stage is not claimed.
- Generic OBD-II Modes 01/02/03/04/07/0A are implemented. J2534, DoIP, CAN FD-specific
  protocols, extended UDS, manufacturer proprietary diagnostics and ECU programming/flashing
  are **not implemented** and are not claimed.
- Protocol decoding and parsing have fake-fixture tests (including multi-frame/timeout cases);
  no physical ECU/vehicle protocol has been verified.

## Connection stages and errors

`ObdSessionManager` publishes `ConnectionStage` values and embeds them in session states:

1. `ADAPTER_DISCOVERED` — user selected/remembers a target.
2. `TRANSPORT_CONNECTING` — open physical link (RFCOMM socket, GATT connect, TCP socket, USB
   open/claim). Failures include transport-specific recovery hints; permission/unsupported
   errors are fatal until the user retries.
3. `TRANSPORT_CONNECTED` — link open; adapter still unverified.
4. `ADAPTER_INITIALIZING` / `ADAPTER_INITIALIZED` — ELM327 init commands, identity/optional
   STN probe. A dead adapter that cannot answer now fails as adapter-init failure.
5. `VEHICLE_PROTOCOL_DETECTED` — only when `ATDPN` yields a valid protocol code.
6. `ECU_RESPONDING` — only after a valid `41 00` bitmap reply to `0100` (and during live
   monitoring heartbeat checks). `NO DATA`/`UNABLE TO CONNECT`/timeouts are reported as ECU
   communication failures, not protocol success.
7. `LIVE_DATA` — sensor discovery completed and monitoring started. Live values remain `--`
   until individual PID replies validate.

Errors carry a `stage` and `recovery` text. I/O failures while monitoring trigger expired
values/revalidation and exponential-backoff reconnection with a fresh transport per attempt;
permission denied, unsupported adapter and unsupported protocol stop automatic retries and
show a failed state. A process/Activity restart does not claim a live session.

## Reliability and safety behaviours

- `Elm327Client` serialises all commands with a `Mutex`; concurrent polls/diagnostics cannot
  interleave bytes (unit-tested with overlapping coroutines).
- `PromptAccumulator` accumulates partial/fragmented reads, handles multiple queued
  responses, echo, `\r`/`\n`/`>` prompt endings, malformed frames and timeouts; no bytes after
  the prompt are discarded silently.
- All transports provide `drain`/`close` cleanup; unexpected disconnects produce `eof`/
  typed errors and recovery. Stale connection jobs are suppressed by generation tokens.
- The app never sends arbitrary commands to unknown network devices: Wi-Fi endpoints are
  validated local IPs only; unknown USB descriptors are never opened; BLE only connects to a
  device the user selected and a resolved GATT profile.
- No root, no system partition modification, no hidden vendor-socket integration (the K2501
  vendor Bluetooth daemon is not used).

## What is unit-tested vs what still requires real hardware

Automated JVM tests cover (with fakes/fixtures only):

- Bluetooth Classic regression tests (existing transport/session tests continue to pass) and
  all four transport paths feeding `ObdSessionManager`.
- BLE profile resolution (normalisation, known profiles, heuristic, unknown/missing CCCD
  failures), scan-independent GATT lifecycle via fake client: connect, discovery, MTU
  negotiation/fallback, notifications/indications, chunked writes, partial notification
  reassembly, timeout, malformed data, disconnect during read, cleanup and recovery.
- Wi-Fi TCP framing: partial reads/writes, multiple responses, prompt/echo handling, EOF,
  malformed frames, timeouts, socket close/cleanup; endpoint validation (private/public/
  hostname/port/timeout/IPv6/loopback).
- USB serial: descriptor selection for CDC ACM/FTDI/CP210x/CH34x, vendor control sequences
  and baud encoding, unknown devices unsupported, partial I/O accumulation, write retries,
  timeout, detach marking/cleanup, reopen/recovery errors, recovery hints.
- Adapter driver: ELM327 init supported/unsupported commands, identity, optional STN probe,
  `0100` bitmap validation, malformed/negative replies, `ATDPN` code parsing and protocol
  mapping, stage sequence (no false `VEHICLE_PROTOCOL_DETECTED` when code is missing),
  protocol detected-but-unsupported, STN partial classification.
- Session manager: full stage sequence, target routing for BT/BLE/Wi-Fi/USB, missing
  factory/permission/unsupported fatal failures, malformed bitmap retry, fresh transport per
  reconnect, disconnect cancels retries, `onWake`/`onHostResume`, unsupported detected
  protocol monitoring flags, concurrent command serialisation.
- App JVM tests: target persistence round-trips/validation, Wi-Fi allow/deny hosts and ports,
  backup exclusion/preservation of target fields, BLE UUID normalisation, plus the existing
  1.0.1 regressions.

Not covered and explicitly **NOT VERIFIED**:

- Any physical adapter (Bluetooth Classic, BLE, Wi-Fi or USB) and any real vehicle ECU.
- Real BLE GATT quirks across Android vendors/adapters, MTU edge cases, adapter sleep,
  notification coalescing and BLE reconnection timing.
- Real Wi-Fi adapter firmware quirks (port, prompt timing, DHCP, no-internet network binding on
  specific OEMs), USB OTG hubs/power, real USB serial clone behaviour (especially CH34x
  variants), and multi-interface USB devices.
- Long-running vehicle reliability (ignition transitions, voltage sag, multi-ECU traffic,
  real protocol timing) and Android permission/FGS lifecycle on target devices.
- App JVM tests do not exercise Android `UsbManager`, `ConnectivityManager`, `BluetoothGatt`
  or `BluetoothLeScanner` framework behaviour; those paths need instrumented/device testing.

Until real hardware testing is recorded, all hardware compatibility entries remain
interface-level/`NOT VERIFIED` as shown above. Do not promote any entry to `TESTED` without a
documented real adapter + ECU/vehicle test run.
