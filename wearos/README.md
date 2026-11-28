# PocketWalker Wear — Galaxy Watch7 prototype

Standalone native Android/Wear OS frontend around the ATEMVEGETA PocketWalker
core at `f99d3774952263acc946084a37a2f150c3755363`. Original upstream credits and
GPL-3.0 license remain. This prototype is not affiliated with Samsung or Nintendo.

## What this build does

Version 0.12 reduces audio producer overhead: the filtered buzzer waveform is
cached, Android housekeeping and debug snapshots run once per instruction batch,
and the emulation worker receives higher scheduling priority. Playback uses a
60 ms startup prefill and at least 120 ms of AudioTrack buffering. Menu > Audio
status reports underruns and native queue counters. Native tests pass, but this
latest change still needs a Watch7 listening and throughput check. See
[AUDIO-COMPARISON.md](AUDIO-COMPARISON.md) for evidence and limitations.

Version 0.7 adds a scalable, Canvas-drawn Pokéwalker-style red/white round shell,
black band, inset LCD bezel and raised three-button caps, following the visual
layout of the existing Android frontend. The LCD retains its 96:64 aspect ratio.
The art and touch targets share a centered square coordinate space, including
on a non-square view. Menu remains at the top and status stays below the controls.
This visual-only change retains the audio, discovery and IR timing fixes.

- Round-screen LCD rendering and left/center/right touch controls.
- Imports a private copy of a 48 KiB PocketWalker firmware dump and `.pwsav`
  or 64 KiB raw EEPROM save. No firmware, save or game data is included.
- Saves the existing PWSAV001 EEPROM/state/RTC format when paused or hidden;
  exports a separate save document. Imported originals are not overwritten.
- TCP client with a numeric IPv4 address and port, using the upstream 5 ms
  outgoing-byte accumulation interval. Connect to a compatible melonDS server.
- Both ARM64 and ARMv7 native code, for Watch7/other Wear OS ABI configurations.

## Automatic peer play (experimental, version 0.14)

Choose **Menu > Peer play > Automatic peer play** on both watches, or enable
Automatic Peer Play on the other PocketWalker implementation. Keep both apps
open on the same Wi-Fi. They announce themselves and choose TCP roles without
entering an IP address. Once the watch says Peer play connected, open Connect
inside both walkers to initiate the firmware exchange. Disconnect IR stops
discovery and releases its Wi-Fi request and receive lock. Manual Host/Join
remains available when a network blocks UDP broadcasts.

The discovery protocol matches ATEMVEGETA's QtNetworkSystem: UDP 18082,
`PocketWalkerPeer/1` JSON presence every 500 ms, a persistent random device ID,
available/pairing/busy states, 2.5-second peer expiry, 1.2-second stable-set wait,
and an 8-second pairing timeout. The first two sorted available IDs pair; the
lower ID listens and the higher connects. Directed invitations are accepted.
TCP listening is restricted to the selected peer address; unpaired hosts reject
connections. Discovery uses the requested watch Wi-Fi network and holds a
receive lock while active. No external service is involved.

Unit tests cover deterministic roles, directed invitations, settle/expiry/timeout
handling, busy and third-peer exclusion, and reconnect state. Real TCP tests cover
unpaired probe rejection and expected-address filtering. The APK builds for both
ARM ABIs. Watch-to-watch and watch-to-upstream UDP discovery and firmware gameplay
still require device testing; protocol compatibility follows source comparison,
not a verified physical-device exchange.

## Peer play (experimental, version 0.13)

1. Put both walkers on the same Wi-Fi and keep both apps open.
2. On the host watch choose **Menu > Peer play > Host peer play**. The dialog
   shows the watch IPv4 address and port 8081. Status becomes Waiting for peer.
3. On the other watch choose **Menu > Peer play > Join peer play** and enter
   the host address, port 8081. A desktop/phone PocketWalker using the upstream
   manual TCP client mode can also join; alternatively the watch can join its
   manual TCP server using that device's address and port.
4. Once both show IR connected, open the firmware's Connect function on both
   walkers and initiate the walker-to-walker connection.
5. **Disconnect IR** closes the host listener and releases the peer Wi-Fi request.
   Host mode ends when emulation stops; reopening peer play starts a new session.

This transports the same unframed binary IR stream as upstream QtNetworkSystem,
with its 5 ms transmit accumulation. One peer is accepted; extra connections
are rejected. A disconnected host returns to waiting. An unavailable port shows
Cannot host. This section describes manual host/join; version 0.14 adds automatic pairing above.
It uses Wi-Fi TCP, not the watch's physical IR hardware. Native loopback tests
cover both directions, binary bytes, reconnects, extra-peer rejection, port
conflicts, and listener shutdown/restart. Actual firmware exchanges between
physical devices have not been verified; use backup saves during testing.

## Walking mode (experimental, version 0.10)

Choose **Menu > Start walking** and allow Physical activity and Notifications.
The watch registers its accelerometer at 50 Hz and its hardware step detector
when available. The upstream Android anti-shake filter forwards ordinary motion
to the core's emulated BMA150. A finite-input guard rejects invalid sensor samples.
Sensor updates are queued onto the emulation thread. Hardware step detections
are motion diagnostics, not direct writes to the game's step counter: the original
firmware awards the actual steps.

The visible health foreground service and a partial wake lock keep the core and
sensors active with the screen off. Audio stops when the UI is hidden. The
notification has a Stop and save action; Menu > Stop walking and save also ends
the session. A checkpoint is requested every minute and when the UI hides, and
is written on the emulation thread after active IR traffic has been idle for two
seconds. The service is not automatically restarted after process death or reboot.
An abrupt OS/process kill can lose progress since the last checkpoint.

Menu > Walking status reports sensor samples, watch step detections and core
accelerometer reads to diagnose whether data reaches the firmware. Walk normally
for a short test after pairing with HG/SS. Counts are not guaranteed to match
Samsung Health: the Pokewalker firmware owns its own filtering and award rules.

**Screen-off accuracy, lifecycle behavior and battery use require Watch7 testing.**
Keeping a native emulator awake uses power; start with a short session and stop
walking when finished. No all-day battery claim is made. Unit checks exercise
stationary gravity, ordinary cadence passthrough, invalid sensor input and actual
core external samples without synthetic step awards. Full Android compilation
checks the service/permission/native integration, not physical sensors.

PocketWalker Peer Play and a phone companion app are not implemented.
Version 0.6 adds buzzer audio driven by the actual core events, using the watch's
media volume and normal Android audio routing. Audio has its own nonblocking
output thread and a bounded 100 ms native sample queue, so playback does not
block the IR/emulation thread. Playback stops/releases when the walker pauses.
If a Bluetooth audio device is selected, sound follows that system route.
Native tests cover silence, tone amplitudes, full/half volume, fade-out and
queue capacity; physical watch speaker playback still needs device confirmation.
Outside walking mode the app stays awake while running and pauses/saves when hidden. Press Pause and
save before changing files or force-stopping it. It is intended for short device
tests, not an all-day battery-life claim.

## Install and transfer files

### Import directly from your phone (version 0.3)

Version 0.8 displays a locally generated QR code for the full live upload URL,
including its port and session token. Scan it with the phone camera to open the
upload page. The Address button shows the URL in text if scanning is unavailable;
Done closes the server. The upload session still lasts three minutes and requires
the same reachable Wi-Fi network. Codes are generated locally with ZXing core
3.5.3 (Apache-2.0); license and notice are bundled in APK assets. No external QR
service receives the address. QR decode tests preserve the exact URL at 384,
285, 227 and 174 pixels. Physical phone-camera scanning still needs device testing.

Install the updated APK over the earlier prototype. On the watch choose
**Menu > Import from phone** (scroll the menu if necessary). Put the phone and
watch on the same Wi-Fi network and open the full address shown on the watch
in the phone browser, including its eight-character session path. Upload the
48 KiB firmware first, then the optional `.pwsav`/64 KiB EEPROM save. Tap Done
on the watch and choose Menu > Start walker. The session closes when dismissed,
when the app is hidden, or after three minutes. Keep the watch screen open.
If the network blocks communication between Wi-Fi clients, try another network.

The app now explicitly requests and holds the watch's Wi-Fi network for the
session, reads its IPv4 address from that network's link properties, and opens
an IPv4 listener. It no longer selects an arbitrary Bluetooth/VPN interface.
The import dialog keeps its own window awake; loss of watch Wi-Fi is reported.
These changes address possible connection-refused causes in the initial upload
build; the specific cause on the user's watch was not independently established.

Uploads use temporary private files and validate before replacement; previous
files are backed up. The tokenized session is a temporary local HTTP upload
page, not an internet service. No account, phone companion app or PC is needed
for import. Save export still requires a working document picker or the helper.

Real local HTTP tests cover raw upload bytes, invalid file length, callback
validation failure, incorrect session token, interrupted upload cleanup and
listener shutdown. Phone-to-watch import still needs physical-device testing.

### Optional PC installation / transfer helper

Use Android SDK Platform Tools on the PC and PowerShell 7 for the helper.
Enable developer options, ADB debugging and wireless debugging on your Watch7.
Choose Pair new device on the watch; use its pairing address/code, then connect
using the connection address on the main Wireless debugging page. Pairing and
connection ports are different.

Official setup references:
- https://developer.android.com/training/wearables/get-started/debug-wifi
- https://developer.samsung.com/health/sensor/guide/connect-watch.html

```powershell
adb pair WATCH_IP:PAIRING_PORT
adb connect WATCH_IP:CONNECTION_PORT
pwsh ./watch-transfer.ps1 -Serial WATCH_IP:CONNECTION_PORT -FirmwarePath ./firmware.bin -SavePath ./walker.pwsav
```

The helper installs the APK, copies firmware/save files into this debug app's
private storage and launches the screen. It preserves the previous imported
file as `.previous`. Pause and save in the app before using the helper on an
existing session: it force-stops the app before private-file access. Use
`-AdbPath` if adb is not on PATH. Use `-SkipInstall` for later file transfers.

An optional document picker is available under Menu > Import/Export. Watches
often do not have a document picker; the ADB helper avoids depending on one.
The helper's raw byte-stream transfer uses no shell interpolation of file data.
Its watch-side transfer requires device testing; use copied saves initially.

To export after selecting Pause and save:

```powershell
pwsh ./watch-transfer.ps1 -Serial WATCH_IP:CONNECTION_PORT -SkipInstall -ExportSavePath ./watch-backup.pwsav
```

## Connect to our melonDS APK

Version 0.5 fixes an IR timing bug in the watch bridge. The Android core executes
512 instructions per outer batch; the original host callback ran only every 256
batches. The callback now runs each batch, preventing large socket-reply delays.
The transport still accumulates outgoing bytes using the upstream 5 ms idle gap.
A synthetic H8 NOP regression checks the saved PC between successive callbacks
to verify that a callback occurs after each batch. Retail handshake timing still
needs device testing; this fixes a verified scheduling issue rather than claiming
that every possible communication failure is resolved.

Version 0.4 adds **Menu > Find melonDS**, also available in the manual connection
dialog. Enable PocketWalker on the melonDS phone, restart HG/SS, and keep the game
open. The watch requests Wi-Fi and searches port 8081, then lets you select a
found address. The selected address is saved. No phone APK update is required.

This matches the existing PocketWalker TCP-discovery approach: it checks for
an open port without sending any guest/protocol bytes. It cannot authenticate
that an arbitrary service listening on that port is melonDS. Discovery is
limited to at most 254 addresses in the local Wi-Fi /24 (or the smaller actual
subnet), eight simultaneous probes, 300 ms per probe and a 15-second overall
deadline. It is user-initiated rather than a background scan. Large networks
with peers outside that /24 need manual entry. The watch binds its process to
the requested Wi-Fi network while this connection is in use, restoring normal
routing when leaving the app or cancelling discovery.

1. On the phone, enable Settings > System > Pokéwalker / IR > Connect to
   PocketWalker, leave port 8081, and restart HeartGold/SoulSilver.
2. Put the watch and phone on a reachable Wi-Fi network. Keep the phone's game
   in the foreground.
3. On the watch choose Menu > Start walker, then Connect to melonDS. Enter the
   **phone's** Wi-Fi IPv4 address and port 8081. Do not use 127.0.0.1 for another
   device. The status line reports connecting/connected/retrying.
4. Use the normal connection menus in the game and PocketWalker firmware.
   TCP connection status alone does not establish a successful game transfer.

## Build and validation

The `wearos` directory is a standalone Gradle project using Android SDK 36,
NDK 28.0.13004108, CMake 3.22.1 and Java 17+ (built here with Java 21).
Run `./gradlew :app:assembleDebug`. The APK uses a separate application ID
`org.jetzeto.pocketwalkerwear` and does not replace the phone app.

The optional core host-poll callback runs queued button and socket operations
on the emulation thread. Core LCD snapshots are synchronized. Save snapshots
are taken only after joining the emulation thread.

Desktop tests in `tests` exercise actual core EEPROM/state/RTC roundtrips,
malformed save rejection, raw EEPROM import, host-poll shutdown and TCP byte
exchange with a local server. The synthetic empty ROM in the test is stopped
at the first host poll before any instruction is executed. It is not firmware.

No Galaxy Watch7 hardware, watch-side file transfer, retail firmware startup,
touch layout or game transfer has been tested by the build agent. Native APK
compilation and package checks do not replace those device tests. If a firmware
or runtime-save version is rejected, keep the original and report the error.
