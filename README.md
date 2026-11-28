# frp-jump for Android

An Android client for [frp-jump](https://github.com/aadegtyarev/frp-jump): the
phone enrolls as a frp-jump device of its own, lists the owner's other devices
and (in later stages) opens their web UI or an SSH console through frp-jump
tunnels. It only consumes ports; it never exposes anything of the phone.

Behaviour is defined in [docs/contract.md](docs/contract.md).

Current stage: profiles (switcher, list, add, name and colour, forget), the
device list, named connections on the device card and in the Connections
tab, direct or through-the-server tunnels (the card says "Through the server"
and offers Retry direct / Keep through the server), the in-app web view (HTTP and HTTPS), the SSH terminal and
settings (direct connection, local ports, background checks, battery
optimisation, SSH keys), and tunnels coming back after the process is
killed or the phone reboots, and enrolling by scanning the laptop's QR code. The app has its own light and dark colour scheme
(`ui/Palette.kt`), following the system or set by hand, speaks Russian
and English, can ask for the fingerprint or screen lock when opened, and
the terminal has saved commands (snippets).

## Profiles

A profile is one enrollment: a server, a device name, its token,
certificate and key. Each profile has a random id; `profiles.json` in
filesDir lists them in order with the current one (the one the app shows),
and each profile's own files live in `profiles/<id>/`: the enrollment
(sealed with a Keystore key of its own, `frpjump-profile-<id>`), the cached
device list, connections, SSH logins, pinned host keys and confirmed HTTPS
certificates. Remembered SSH
passwords are kept per profile too, in the shared, sealed `ssh_passwords.json`. Every profile
runs its own poller and, while it has tunnels, its own frpc
(`no_backup/frpc/<id>/`), so tunnels of several profiles are up at once.
Shared by all profiles: settings, the local port map (one range, keyed by
profile, device and port), the web view's last site and the SSH key.

The switcher at the top of the device list opens the profile list; tapping a
profile shows it (its cached list at once). "Add profile" enrolls a new one
and shows it. "Forget profile" (Settings, or "⋮" in the profile list)
forgets a profile: its tunnels go, the server is told to delete it (offline:
on the phone only, and a notice says what to run on a laptop), its directory
and Keystore key are wiped, and the next profile is shown, or enrollment with
none left. A profile its server deleted (401) while another one is shown is
marked in the list and named in a line above the devices. Forgetting the
last profile also wipes the SSH key and passwords, as before, before the
index drops it. Profile directories the index does not list (an add or a
forget cut short) are deleted with their keys on the next start.

The magnifier next to the switcher searches the device list: the bar
becomes a field (focused, keyboard up) and the list keeps the devices whose
name contains what is typed, ignoring case (`devices/DeviceSearch.kt`;
names only, as connection names like "Web" or "SSH" repeat on most
devices). The cached list offline filters the same. Nothing found says
"No devices match …"; ✕ or Back closes the search and shows them all.

Upgrading from 0.1.x makes the single enrollment the first profile on the
first start, without re-enrolling: v1's files move into the profile's
directory (each by an atomic rename, the enrollment keeps v1's Keystore key
`frpjump-credentials`), the shared maps' keys get the profile's id, and the
profile is listed. A marker (`profiles_migration.json`) holding the id is
written first and removed last, so an upgrade interrupted at any point is
finished on the next start.

## Connections

A connection is a device, a port on it, a kind (web, SSH or TCP) and a
name; web adds an HTTPS flag (only on ports other than 80, which is always
HTTP, and 443, always HTTPS), SSH the user the login dialog starts with.
They are kept per profile in `profiles/<id>/connections.json`, in the order
they were added. Several connections may name the same device and port
(SSH as root and as another user): they share one tunnel and one local
port, which stay keyed by (profile, device, port).

- The device card lists the device's connections with their tunnel's state,
  local address, a Disconnect (power) button and the main action (Open,
  Terminal, Copy); "⋮" or a long press has Copy address, Open in browser /
  external app, Files (SSH, see [Files](#files)), Change and Delete. "Connection" opens a sheet: kind, port (presets per
  kind, any 1-65535), name (blank takes the preset's name, the SSH user or
  "Web 8080"), HTTPS or user, "Connect now". Names must differ per device
  and port, and SSH cannot share a port with web or TCP (the server knows a
  port under one protocol). The kind and port of a connected connection
  cannot be changed; moving or deleting the last connection of a port
  disconnects its tunnel (a delete, once its Undo is gone).
- "Local port" in the sheet (any kind): "Auto" (blank) takes one from the
  range in Settings, as before; a number from 1024 to 65535 (inside the
  range or not) pins it, so `127.0.0.1:N` stays the same, e.g. for a
  program on the phone that reaches a backend over a TCP tunnel. The pin
  is stored on the connection (`local_port` in `connections.json`) and
  written into the shared local port map when it is saved, so no other
  tunnel of any profile gets that port, even while the connection is off.
  Two connections cannot pin the same port; connections to the same device
  and port share one tunnel, so they may name the same pin or stay Auto,
  but not two different pins; a port another tunnel listens on now is
  refused ("The tunnel to wb:80 uses it now"), and so is a pin for a
  device and port whose tunnel is up on another port (it would move under
  its sessions: disconnect first); a port only kept for an auto tunnel
  that is not up is taken, and that tunnel gets another one when it next
  connects. The field is locked while the tunnel is up, as the port is.
  The sheet's check follows tunnels and pins as they change, and the save
  checks again under the shared map's lock, against every profile's pins
  and the tunnels up then; a pin refused there is not saved and the sheet
  says why. A pinned address carries a small pin on the card and in the
  Connections tab. Restore after a reboot and Copy address use the pin
  (`connections/PinnedPorts.kt`, `reservePins`, `planTunnels`). Deleting
  the connection, or changing it to Auto or another port, releases the
  old pin from the shared map unless another connection to the same
  device and port still pins it (`pinToRelease`, `releasePin`).
- The Connections tab lists every profile's connections, marked with the
  profile's colour: active ones first with state, local address,
  Disconnect and the main action, the rest with a connect button, "⋮" on
  each saved one; "Disconnect all" stops every tunnel. Tunnels up without a
  saved connection are listed too, as "Port N", so they can be
  disconnected.
- Disconnect (a row, a device card), "Disconnect all" (Connections tab,
  every profile) and the power button on a device row or card (that
  device's tunnels) do not ask. The tunnel goes dark at once: its rows show it down,
  its port leaves the device row, the chip and the notification count it no
  more, and its terminal and MQTT sessions leave the tabs and the Sessions
  tab. A top notice "Disconnected: N · Undo" stays about 6 s. Only when it
  goes is the server told and frpc stops that tunnel; its terminal, MQTT
  and Files sessions close with it then. Until then the tunnel keeps
  running on its local port, so Undo brings it back with every session as
  it was (`undo/TunnelDisconnects.kt`; the counts that keep the service
  running still see it). Connect, Terminal, Files or MQTT on a dark row
  takes back that tunnel's disconnect alone; while a disconnect is being
  done it waits for it and connects afresh. "Disconnect all" tells the
  servers of profiles with nothing up yet (still being restored after a
  restart) at once, as below. A tunnel already gone when the notice goes
  is not disconnected again, and the notification's "Disconnect all" drops
  the disconnects still waiting.
- Delete does not ask: the row goes at once and a top notice "Deleted: N ·
  Undo" stays about 6 s (several deletes in a row share it; with
  disconnects or closes among them it counts each kind: "Deleted: 1 ·
  Disconnected: 2"). Only when it
  goes is the connection removed — with its tunnel when it was the last
  connection of that port, and its MQTT session, login and pins
  (`undo/PendingUndo.kt`; it also completes when the app goes to the
  background or locks).
- The bottom navigation: Devices, Connections, Sessions (the open terminal
  and MQTT explorer sessions; a tap returns to one, ✕ at the row's end
  closes it with Undo: "Closed: N · Undo", the session ending only when
  the notice goes); Assistant is added while the assistant is on. Settings
  is not in it: a gear at the right end of the Devices, Connections and
  Sessions headers opens Settings as a screen with a back arrow. The Devices
  header has no power button; its tunnel chip is the Connections glyph and
  the number, read by TalkBack as "N tunnels".

Upgrading from 0.2.0-beta1 (or 0.1.x) turns each profile's ports into
connections on its first start: every port the owner added keeps its
label, kind and number (on 80 and 22 too); the old presets Web 80 and SSH 22 become
connections only on devices where they were used (the local port map has
an entry for them), with the SSH user last logged in as. Local ports,
logins, passwords, host keys and the web view's site memory are untouched,
since tunnels keep their keys. `connections.json` is written in one atomic
write before `device_ports.json` is deleted, so a crash at any point is
finished, or redone, on the next start. A `device_ports.json` that does
not parse is left in place and nothing is migrated from it; a
`connections.json` that does not parse is copied to
`connections.corrupt.json` before anything is saved over it.

## How tunnels work

- Connect calls `POST /api/agent/connect` (`ssh` for kind ssh or ports 22/2222,
  `tcp` otherwise, as the Linux client classifies them), then polls
  desired state every second for up to 15 s until the grant shows up.
- Desired state is the only source of truth: frpc runs one stcp + xtcp
  visitor pair per consumed grant (a single stcp one when direct is off
  for it), laid out as the Linux agent's `driver/frp/config.py` does,
  except frpc logs at `info` so the app can tell connecting / trying
  direct / direct / through the server / failed from its output, and the
  xtcp visitor keeps its tunnel open (see below).
- Local ports come from 40000-40999 and stay with (profile, device, port),
  so `127.0.0.1:<port>` bookmarks keep working and two profiles never share
  a port. When another app holds a tunnel's port and frpc reports "address
  already in use", the tunnel moves to a free port and frpc reloads (up to
  three times in a row per tunnel). A pinned port (below) never moves: the
  card says "Port N is taken by another app" (and that changing it takes
  a disconnect) and the tunnel stays on it, trying it again every 30 s
  (frpc drops that visitor for one reload and takes it back, the other
  tunnels untouched; alone, frpc restarts; meanwhile the card keeps
  saying the port is taken) until it is up, disconnected or no longer
  pinned.
- frpc runs from `nativeLibraryDir` as a child process, one per profile with
  tunnels; its config, cert, key and CA are written 0600 into
  `no_backup/frpc/<profile id>/`. The key and the config are
  deleted whenever frpc stops or exits by itself, and on every app start (a
  killed process never got to delete them); "Forget this phone" deletes the
  profile's directory.
- While at least one tunnel of any profile is up a foreground service (type
  `specialUse`) keeps the process alive and shows "N tunnels" (all profiles),
  "· M sessions" (terminal and MQTT) when any is open, with "Disconnect all" (all
  profiles), which disconnects at once (there is no Undo in a notification):
  the title is the warning. Tunnels and sessions waiting for an Undo are
  not counted; with only such tunnels left it reads "Disconnecting…".

## Restore after kill and reboot

Tunnels that were up come back by themselves, in every profile and on the
same local ports, when Android kills the process or the phone reboots.

- The server keeps the grants (desired state) and the local port map keeps
  their ports; the app only records which profiles had tunnels up, and how
  many: `restore.json` in filesDir, profile id to count, written atomically
  whenever the count changes (`restore/RestoreRecord.kt`). A profile leaves
  it when it has no tunnel left: "Disconnect all", its last tunnel
  disconnected here or elsewhere, "Forget profile", its server removing it.
  A failed poll or a Keystore not readable yet keeps it.
- A cold start reads the record before any profile polls. A profile in it
  with no tunnel running polls every 5 s (10 s, 30 s after failures) until
  its tunnels run, whichever profile is shown and whatever the background
  setting; then it polls as usual (below).
- Process killed: the tunnels service is sticky, so Android starts it again
  (after 1 s, then longer when it keeps being killed) and the app's start
  brings the tunnels back. Until they run the notification and the
  Connections tab say "Restoring N tunnels…" ("Restoring tunnels…" before
  the record is read), with "Waiting for network…" or "Waiting for
  unlock…" when that is what holds them. "Disconnect all" there also
  disconnects tunnels not yet back (it asks the server for them); when a
  server cannot be told, frpc stops anyway but the record stays, and "Couldn't
  reach the server. Tunnels may come back." is shown where it was tapped.
  Profiles that cannot be read on a cold start are tried again (10 s, 30 s,
  then every minute, five times).
- A frpc that outlived a killed process would hold the local ports: its pid
  is kept in `frpc.pid` next to its config, and the next start kills it
  first, if `/proc/<pid>/cmdline` is still that frpc on that config.
- Reboot: `restore/BootReceiver.kt` takes `BOOT_COMPLETED` and starts the
  service when the record lists tunnels. Android 12+ lets an app start a
  foreground service from `BOOT_COMPLETED`; Android 15 bars only `dataSync`,
  `camera`, `mediaPlayback`, `phoneCall`, `mediaProjection` and
  `microphone` from it, not `specialUse`. Not `LOCKED_BOOT_COMPLETED`: the
  credentials are in credential-encrypted storage under Keystore keys, so
  nothing can start before the first unlock.
- When Android does not let the service come to the foreground from the
  background (12+, the app not exempt from battery optimisation, or
  restricted in the background), a "Tap to restore N tunnels" notification
  opens the app, which starts the service. Exempt from battery
  optimisation, the app may always start it; Settings shows "Battery ·
  Android may stop tunnels · Fix" while it is not.
- After a restore the direct-or-server logic runs as on a connect: "Trying
  direct…", "Direct" or "Through the server". A tunnel that
  falls back to the server shows "Through the server" on its card; there
  is no notification and no stored offer.
- With notifications not allowed (13+) none of these notices can show:
  the device list says so in one line, with "Allow".
- Force stop in the system settings disables all of this until the app is
  opened again (Android's rule); the tunnels then come back on opening.

## Polling and background

Each profile has one poll loop: heartbeat + desired state, plus the device
list while it is on screen.

| Profile | App | Tunnels | Polls |
| --- | --- | --- | --- |
| current | visible | any | every 2 s |
| current | closed | up | at Settings > "Server check": Off (default), 30 s, 1 min, 5 min, 15 min |
| other | any | up | at the same background setting |
| any | any | none yet, recorded up before a kill or reboot | every 5 s until they run |
| any | closed (or other) | none | never |

The phone exposes nothing, so a background check only keeps it shown
online (`last_seen`) and tears down tunnels disconnected elsewhere or of a
device disabled meanwhile. With no tunnel up there is nothing to tear down,
so the app does not run in the background at all, whatever the setting;
that is also why there is no WorkManager job for the 15 min option. Off
keeps tunnels up without checking; changes made elsewhere apply when the
app is opened.

Android may still stop a background app (Doze, vendor firmware). While
the app is not exempt from battery optimisation Settings shows "Battery ·
Android may stop tunnels" with "Fix", which opens the system dialog
(`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, fine for a sideloaded app); the
row goes once the exemption is granted.

## Direct or through the server

With "Direct connection" on (the default) every tunnel has an xtcp
visitor that punches a peer-to-peer path and hands each connection to the
stcp visitor (through the server) when there is none within 500 ms, so a
connection never waits for the outcome.

- Connecting shows "Trying direct…" for up to 10 s, then "Direct" or
  "Through the server". The xtcp visitor has `keepTunnelOpen`, so it
  punches as soon as it starts instead of on the first connection.
- frpc's log is the only source of the outcome (its admin API reports
  proxies, not visitors), read by `tunnel/FrpcLogParser.kt` per visitor
  name: `establishing nat hole connection successful` is a punched hole,
  but frpc then dials QUIC over it, which can still fail (`init tunnel
  session error`, seen behind the emulator's NAT 5 s later), so the tunnel
  is "Direct" when that error has not come in 6 s. `nathole prepare /
  exchange info error`, `make hole error`, `init tunnel session error` or
  no success in 10 s: "Through the server". `nathole precheck error` comes
  on every new connection, while the device's frpc restarts for the new
  grant: the app tries again 2 s later within the same 10 s.
- The stcp visitor's `dialRawVisitorConn error: start new visitor
  connection error: custom listener for [<proxy>] doesn't exist` (frps has
  no proxy of the device for this grant yet: its agent is still reloading
  frpc) is "Waiting for the device…", not "Failed". frpc logs nothing for
  a connection that gets through, so while it waits the app checks the
  tunnel every 2 s, each tunnel on its own (`tunnel/DevicePort.kt`): it
  connects to the local port, waits up to 0.5 s and closes. Only a check
  that frpc took and that drew no refusal within 1 s ends the wait; one
  frpc did not take (not listening yet) proves nothing. Each check is one
  connection to the device's service that sends nothing, so the service
  may log it (sshd: "Connection closed … [preauth]"). An opener (terminal,
  MQTT explorer, files) of a tunnel it brought up checks once before its
  first connection, after waiting up to 15 s for the tunnel to listen.
  Refused for 30 s since the first refusal: "Failed", naming the port and
  the agent; such a tunnel is still checked every 10 s and comes back by
  itself when the device takes connections.
- A direct tunnel that dies (its periodic check or a connection logs `get
  tunnel connection error` / `open tunnel error`) is "Trying direct…"
  again while frpc punches anew, with the same outcomes.
- Through the server after trying: the card shows "Through the server ›"
  (warning colour; the state pill is a button labelled "Direct or through
  the server"), in the device card and in the Connections tab. Tapping it
  offers "Retry direct" and "Keep through the server"; a device kept
  through the server shows "Kept through the server" (neutral), and
  tapping it offers "Retry direct". No notification is posted about
  direct or the server: the "direct" channel older versions used is
  deleted at every start, with anything left shown on it, and so is their
  `direct_offered.json`.
- "Retry direct" acts on the whole device: each of its tunnels that is not
  direct gets its xtcp visitor renamed (`<grant>-xtcp-visitor-N`) and
  frpc reloads: only those visitors restart and punch again; connections
  already going through the server stay (frpc closes only a visitor's
  listeners, not the connections it handed to the stcp visitor), and
  other tunnels are untouched. A tunnel turning direct again (kept or off
  until then) gets a new name too, so late lines of its old visitor
  cannot count for the new attempt.
- "Keep through the server" switches the device's tunnels to a single
  stcp visitor on the current network (by reload, same as above): no more
  direct attempts there for 24 hours. A fresh choice renews the deadline;
  undated choices are expired. Ordinary polls keep open tunnels in their
  mode after expiry, while new tunnels can try direct. Retry, setting and
  network changes apply at once. Choices are kept in `direct_kept.json` per
  profile, device and network.
  The network is recognised without the location permission the Wi-Fi
  name needs: mobile data is one network; any other is its kind plus a
  hash of its gateways (an IPv6 router's link-local address usually
  carries its MAC), DNS servers, search domains and IPv4 subnets
  (`direct/NetworkIdentity.kt`). Two plain Wi-Fis with identical settings
  look the same. A new network counts once it has held for 1 s (a switch
  reports passing states), and losing the network keeps the last one, so
  a kept device does not turn direct meanwhile. Keeping needs a network to
  tie the choice to; without one the app says so and changes nothing.
- While frpc stays through the server after a failure it retries by itself
  quietly (below); a success turns the tunnel "Direct" without a word.

Keepalive (frp 0.70, `client/visitor/xtcp.go`, `pkg/config/v1`): the xtcp
visitor sets `keepTunnelOpen = true`, `minRetryInterval = 30` (every 30 s
it opens a stream on the tunnel to check it and punches again if it is
dead, upstream default 90 s) and `maxRetriesAnHour = 8` (upstream default:
after a burst of 8, one failed attempt per 7.5 min, so a network that
never punches costs little). `[transport.quic]` is written out as
`keepalivePeriod = 10`, `maxIdleTimeout = 30` (upstream defaults): a PING
every 10 s keeps an idle tunnel's NAT mapping open, and a silent peer ends
the tunnel within 30 s for the check to notice.

Over a direct tunnel the device sees a connection only once the phone's
side sends its first bytes (QUIC opens the stream lazily): fine for HTTP
and SSH clients, which speak first or at once; a protocol where the
server must speak first to an idle client would wait.

## Messages

Short messages ("Address copied", "Downloaded …", what went wrong) appear
at the top of the app, under the status bar and any cutout and over the
screen's bar, not as system toasts at the bottom, which covered cards and
buttons. A rounded card in the app's colours with a glyph of its kind
(done, mind this, for information) slides in, goes after about 2.5 s (4 s
for longer ones, 6 s with a button such as "Open"), and a tap on its text
or a swipe up hides it at once; its button is a target of its own, and
TalkBack reads it out. One shows at a time and up to three wait; a newer
one about the same thing ("copied") takes the place of the older one
(`notices/NoticeQueue.kt`). While a bottom sheet is open the message shows
on the sheet, not under its scrim. While no screen of the app is open (an
action on a notification) a message is a system toast, and one not seen
yet when the app goes to the background becomes a toast too. While the app
is locked messages are dropped, and locking clears those waiting.

## Settings

Grouped as the mockup, in this order: tunnels (direct connection, local ports), background
(server check, battery), security (unlock with fingerprint, lock after, hide in recents, SSH keys),
terminal (history lines, direct input, text input), assistant (one row opening the Assistant
screen, see below), MQTT (incoming messages, storage, plugins), appearance (language, theme), the
current profile (name and colour, forget profile, last and in red) and about (version, components
and licenses). Rows are nouns or states with a short line under them; each has its own Lucide icon.
Rows show their value; local ports, the server check, the lock interval, the SSH keys, the history
lines, language and theme open a sheet. With a large font, or when label and value do not fit one
line, the value goes under the label in the accent colour and only the chevron stays at the right.
The Assistant screen (master switch; provider, tools, own instructions, limits; chat text size,
open chat) is opened from the Assistant row and returns to Settings on Back.

- Direct connection: see above; off is one `stcp` visitor per tunnel
  bound directly, as `frp-jump-client set-p2p off`, with no attempts and
  no notifications. Switching it reloads frpc (connections through the
  server stay; direct ones end). A `relay_only` saved by 0.2.0-beta1 and
  earlier is read as the opposite of this switch.
- Local ports: a range within 1024-65535 of at least 10 ports, 40000-40999
  by default. Existing mappings stay unless they fall outside a new range.
- Language: System (default), Русский, English, applied at once. It is
  Android's per-app language (`AppCompatDelegate.setApplicationLocales`):
  on Android 13+ the system keeps it, and it also shows under the app in
  the system's app language settings (`res/xml/locales_config.xml`); on
  Android 10-12 AppCompat stores it (`autoStoreLocales`) and applies it to
  the activity, and `settings.json` keeps a copy that is applied at process
  start, so notifications of a process started in the background (restore
  after a reboot) speak it too. Code without a screen takes its texts from
  `locale/Texts.kt`, in the app's language.
- Connections without a name of their own show a default made at display
  time in the current language: the kind, and the port unless it is the
  kind's own ("Web" / "Веб" on 80, "Web HTTPS" on 443, "SSH" on 22, "Веб
  8080", "TCP 1883"). A preset chip in the sheet (Grafana, MQTT, ...) fills
  in its name, which the owner may change. Names the app made up from the
  kind and port up to 0.2.0-beta1 ("Web", "SSH", "Port 8080", "Web 8080")
  are read as "no name of its own" when they match exactly
  (`connections/ConnectionMigration.kt`, `readConnections`), unless another
  connection to the same port already shows that default; all other names
  stay as they are.
- `connections.json` is written in the new format (`custom_name`) on the
  first change. A build older than this one cannot read it: going back to
  one loses the list of connections (the file is kept aside as
  `connections.corrupt.json`, nothing else is lost).
- Theme: System (default), Light, Dark, applied at once and kept in
  `settings.json` (`theme`; an older file without it, or a value a newer
  build wrote, reads as System). Compose takes the palette from it, and
  `AppCompatDelegate.setDefaultNightMode` gives the same to the window, the
  system's dialogs and the web view; AppCompat keeps that per process only,
  so the app sets it again at every start (`ui/Theme.kt`). The terminal's
  bars stay dark in both themes.
- Unlock with fingerprint: off by default. Turning it on asks for the
  phone's fingerprint or screen lock first (BiometricPrompt,
  `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`; Android 10 does not take that
  pair, so there it is `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`). A phone
  without a screen lock says so and the switch stays off. When on, the app
  shows a lock screen and asks again on a cold start and when it comes
  back after more than 30 s out of sight (`lock/LockPolicy.kt`); a
  cancelled prompt leaves the lock screen with "Unlock". Only the screen is
  locked: tunnels, the service and the notification's "Disconnect all" go
  on, and the screens stay underneath (an open web page or terminal is
  where it was) but take no input: the focused view lets go, the keyboard
  is hidden and keys other than Back and volume are dropped. A prompt that
  ends while the app is away (the owner left with it up) counts the
  absence from then, so the 30 s rule still holds. If the screen lock is
  removed later, the next prompt turns the setting off rather than lock
  the owner out, and says so.
- Hide in recents (off by default, apart from the lock): Recents shows no
  picture of the app, `setRecentsScreenshotEnabled(false)` on Android 13+
  and `FLAG_SECURE` before that. `FLAG_SECURE` blocks screenshots, and so
  does the Android 13+ call on some phones; with it off, screenshots work.
- Version: the app's and frpc's, and updates (see [Updates](#updates)).
- Components and licenses: every component in the APK (the libraries,
  frpc, the viewer's grammars), with its version and licenses; a tap shows
  the full license text, with a switch when there are several, and the
  link to the sources (in a browser). The list is made at build time by the
  [AboutLibraries](https://github.com/mikepenz/AboutLibraries) Gradle
  plugin (Apache-2.0, 11.6.3, only the plugin: the app reads its
  `res/raw/aboutlibraries.json` itself) from the dependencies' POMs, no
  network; `app/aboutlibraries/` adds what Gradle cannot see (frpc, tm4e
  inside Sora, the grammars), names Termux's and Sora's modules and points
  them at the sources of the versions used. The license texts are in
  `app/src/main/assets/licenses/`; `ComponentsTest` fails when a release
  component has a license without a text there.
- Settings are kept in `settings.json`; "Forget this phone" keeps them.

## Web ports

"Open" on a connected web connection shows `http://127.0.0.1:<local port>/`
(`https://` on 443 or with the HTTPS flag) in an in-app WebView. An HTTPS
certificate (self-signed or not, it never matches 127.0.0.1) is shown with its SHA-256
fingerprint and accepted only once the owner trusts it; it is then pinned
per (profile, device, target port) in `web_certs.json`. A different
certificate later asks again, showing both fingerprints. Files of an HTTPS
connection are not handed to the system downloader, which would not trust
the pinned certificate; the app says so.

When an HTTPS page gets a plain HTTP answer (`ERR_SSL_PROTOCOL_ERROR`, and
no certificate question or refusal in that load), the screen says the
device answers this port over HTTP and offers "Open over HTTP": it opens
http and clears the HTTPS flag of the profile's web connections to that
device and port. On 443, which always opens over HTTPS, it opens http for
this time only and says so. A device that closes the connection on a TLS
handshake instead of answering in HTTP gets WebView's own error page.

The web view: JavaScript and DOM storage on, cookies kept, Back walks the
page history. The top bar is a thin one (44 dp) with the page's title,
"Full screen" and "⋮" (the address, which a tap copies; Reload; "Open in
browser"). Full screen hides the bar and the system bars; a small round
button, which can be dragged aside, and Back leave it. The choice is kept
for the next page. Only loopback pages stay in the app; links to other hosts (and
`mailto:`, `tel:`, …) go to other apps. Downloads go to the system
DownloadManager with the page's cookies; files a page makes itself (`blob:`)
cannot be handed over, use "Open in browser" for those. WebSockets to the
same origin work, so homeui's MQTT over WS shows live values.

Leaving the web view (Back) closes it, but the app remembers, in memory
for as long as it runs, the last page of each tunnel (profile, device,
target port and local port; `web/WebPageMemory.kt`): "Open" on the same
tunnel again reloads that page instead of `/`, as a browser restores a
tab, when it is a page of that tunnel with the same scheme. Only pages
that loaded without an error are kept, and the in-page routes after them
(homeui's `#!/…`); "⋮ › Start page" goes to `/`. Forgetting a profile drops
its pages, with or without its data. Cookies are kept as above. When the
tunnel goes away while the page is shown (Disconnect here or elsewhere,
the server, a rebind to another local port), the page is hidden and the
screen says the tunnel is no longer there, with Back, instead of
WebView's error page; Back then leaves the screen. If the tunnel comes
back meanwhile, the page loads again.

Requests a page makes to another loopback port (another tunnel, another
app's server) get a 403, but WebSockets cannot be filtered: WebView passes
them to no hook. So a page whose device is compromised can open
`ws://127.0.0.1:<port>` to other tunnels or other apps' servers that are up,
and talk to any that serves HTTP or WebSocket.

Every tunnel is a plain TCP port on `127.0.0.1`, and any app on the phone
may connect to it while it is up, just as this app does. SSH still asks for
its login; a device web UI without a password of its own is open to them.
Give device web UIs a password, and disconnect tunnels you no longer use.

## SSH console

"Terminal" on a connected SSH connection opens the session already open to
that device and port (the last live one among the tabs, else the last
ended one, with Reconnect), so leaving the terminal and coming back loses
nothing; a new session is "+" on the tab row. With none open it asks for
the user (the connection's, `root` by default; the method is remembered
per device and port) and Key or Password, then opens a session to
`127.0.0.1:<local port>`. With none open, a usable login remembered for
that device and port (the first time nothing is, and the dialog asks)
connects at once, without the dialog: a key (unless it was just refused
for that user) or a saved password of the remembered user (unless it was
just refused or cannot be read); "Files" does the same (`connectsDirectly`
in `ssh/LoginRefusal.kt`). The dialog shows when nothing usable is saved,
after a refusal, or from "Change login" in the connection's "⋮" menu (with
the tunnel down it is brought up first); refusals are kept per login while
the app runs, shared by the terminal and the file screens, and cleared by
a login that works or a new password; a saved password shows there as
"•••••••• saved", and typing replaces it. The SSH row shows the sessions
open on its device and port: "1 session" by the address, or with a red dot
when one of them has ended (TalkBack: "2 sessions, 1 ended"), and the main
button reads "Terminal · 2" from two on (`sessionsThrough` in
`tunnel/OpenThrough.kt`). The login dialog works with password managers
(Android autofill; Bitwarden and the like): the user field is marked as a
user name and the password field as a password, in every use of it
(Terminal, Files, Change login, the password of "Use key login"). Connect
with a typed password lets the manager offer to save it (the dialog closes
on Connect, so before the login is known to work); Cancel saves nothing. A
field showing a saved password takes a fill only once it is tapped, so
filling in the user name leaves the saved password alone.

Settings → Terminal → History lines selects 500, 1000 (default), 3000 or
10000 total main-buffer rows, including the visible screen. Only new or
explicitly replaced tabs take the new limit; existing tabs and automatic
reconnects keep their buffer and text; see the
[history setting](docs/terminal-panel-contract.md#terminal-history-setting).

- A dropped connection reconnects by itself (`ssh/SshReconnect.kt`): a
  shell gone without an exit status or signal (a read error, the
  connection closing, or the connection failing mid-login) keeps the
  tab and its text, and the bar above the snippets reads "Connection lost
  · reconnecting (try N)…" with Now and Close (Close as closing the tab,
  with Undo; while that Undo is on screen, or the tunnel's, it does not
  try, and Undo resumes the tries); keys and snippets are not sent
  meanwhile. It tries at once,
  then after 2, 4, 8 and 15 s and every 30 s on, and at once whenever the
  default network comes back or changes; after 10 minutes it ends as
  before, with Reconnect, which starts the tries again. The same login is
  reused without a dialog; a refused login or a host key to decide stops
  the tries and shows the usual flows. `exit`, a closed tab and a
  disconnected tunnel are not retried. Back, the shell is a new one (no
  tmux yet): the terminal leaves any full-screen program's screen, writes
  "[New shell: the previous one ended with the connection]" under the old
  text, and the bar says the same until the owner types.
- Keys: the app makes one ed25519 key on first use; Settings › "SSH keys"
  shows its `authorized_keys` line with Copy / Share, and the same for the
  imported key. "Import private key" takes an
  OpenSSH (or PEM) private key file and its passphrase; it is tried before
  the app's key. Private keys, passphrases and remembered passwords are
  sealed with a Keystore AES-GCM key of their own (`frpjump-ssh`), so
  re-enrolling the phone keeps them; forgetting the last profile wipes them.
- Password: "Remember on this phone" is ticked by default (sealed as
  above); unticking it forgets the remembered one once the login works. A
  remembered password that is refused is kept, not dropped: the session
  ends with "The saved password didn’t work", and "Change login" next to
  Reconnect (and in an ended tab's long-press menu) opens the login dialog
  with the session's user and method; the new session takes that tab (its
  number too, when the user stays the same), and a new password typed with
  Remember ticked replaces the old one. A remembered password that cannot
  be unsealed on this phone (the Keystore key went) says so and asks for
  it again, rather than "wrong password".
- "Use key login" (in the "⋮" menu of a saved SSH connection and in a
  session tab's long-press menu, while that login is by password) moves it
  to a key, as `ssh-copy-id` does: in one tap with one key; with an imported
  key as well as the phone's, a dialog first asks which one to add (the
  phone's is chosen). It runs over the
  open session as that user when there is one, else over a password login
  (the remembered password, or the dialog asks once; a remembered one that
  is refused is kept and the dialog asks; the tunnel is brought up if it
  is down). The chosen key is read and loaded before anything is written;
  if that fails, or the key was removed or replaced in Settings meanwhile,
  nothing is written (not even a connection or tunnel) ("Could not read the chosen key. Nothing was
  changed."). One fixed `sh` script on one line (`ssh/KeyInstall.kt`, so csh
  login shells take it too) reads the key line from stdin (checked first:
  a known type, a base64 key, no control characters). When the same key is
  in `~/.ssh/authorized_keys` already it ends there and changes nothing;
  otherwise it makes `~/.ssh` and the file if they are missing, makes them
  private (700 / 600, not through a symlink, a chmod that fails does not
  stop it) and appends the key. A script still running after 30 s is
  closed and reported as timed out; Cancel in the progress dialog closes
  the connection. Then a fresh login with the chosen key only (not the
  other one) must succeed; only then the remembered method for that
  device and port becomes Key and the remembered password for the user is
  forgotten ("Key installed, key login works"; should forgetting the
  password fail, it says so). Otherwise nothing in the app changes and a
  dialog says why, with Retry: the key was refused (sshd forbids keys, or
  reads them from another `AuthorizedKeysFile`), the command failed (the
  first line it wrote to stderr), or the connection failed. What may be
  left on the device then: `~/.ssh` and `authorized_keys` made or made
  private, and the key line appended (whenever the script got that far:
  after a refused or failed check, a timeout, a Cancel after the script, or a
  failed save of the new method). Host keys are asked about as for the terminal.
- Host keys are pinned per (profile, device name, target port) on first use, shown as
  OpenSSH `SHA256:` fingerprints. A different key blocks the connection and
  shows both fingerprints; "Forget the old key" drops the pin and asks again.
- The terminal requests `xterm-256color` and sends `window-change` when the
  view or the font size changes. Below it, one row of keys: ^C, Paste,
  ← ↑ ↓ →, ⌫ (DEL), ⏎ (CR) and ⌨, which shows and hides the keyboard (a
  tap on the terminal shows it too). Paste is the selection menu's paste
  and is dimmed while the clipboard has no text. Either way trailing line
  breaks and blank lines are dropped, so a copied line never runs by itself. With
  bracketed paste on (the remote side's DECSET 2004, read from the
  emulator) the text goes as is; several lines without it ask first
  ("You are pasting N lines"): Paste (as is, the lines run) or Remove line
  breaks (lines trimmed, blank ones dropped, a space between); ✕ or a
  swipe down cancels. Joining is plain text
  work: it does not know shell syntax, so a line ending in a `\`
  continuation keeps that `\` in the middle of the joined line. Under
  tmux the flag is not trusted (tmux keeps bracketed paste on toward the
  app and strips it for a pane that did not ask, as `sh`), so several
  lines are always asked about there. A multiplexer started by hand in a
  plain-shell tab (typing `tmux` or `screen`) can't be seen, so there the
  same caveat applies without the sheet. A clipboard of only spaces and line
  breaks pastes nothing and says so. Additional rows start collapsed; the
  small ⋯ above the main row opens/closes Esc, Tab, Ctrl, Alt, Shift, ^D ^Z ^R, Home End PgUp PgDn
  and `| ~ / -` (one line when they all fit, as in landscape; even lines
  when narrow). Ctrl, Alt and Shift stay held, lit, until the next key, and apply
  to ⌫ ⏎ and the arrows as to a hardware keyboard (Shift+Tab is back-tab; Shift
  is used up, not sent, with PgUp / PgDn, so they never scroll the screen);
  the next typed character goes through Termux's own Shift (letters become
  capitals; digits and most symbols do not change), `| ~ / -` stay as they are
  and use Shift up; ^C ^D ^Z ^R send
  their control byte as is and, like a snippet, use up a held Ctrl / Alt / Shift.
  The arrows and ⌫ repeat while held (after 400 ms, then about 15 a
  second), with every repeat taking the Ctrl / Alt / Shift held at the press.
  Long-press selects text (Copy / Paste), pinch or A− / A+ changes the font
  size.
- Tap the command line to move the cursor there (`ui/ssh/TerminalTap.kt`,
  counting in `ui/ssh/TapToCursor.kt`, tmux answers in
  `ui/ssh/TmuxTapGate.kt`). The terminal cannot move the shell's cursor,
  so the app sends that many ← or → (the emulator's arrow codes for its
  cursor-key mode, no Ctrl / Alt / Shift, at most 1000, written in pieces of 64
  whole arrows so a key typed meanwhile never lands inside one) and the
  line editor moves it. Until their echo changes the cursor's line (or
  400 ms pass), further taps on the command line are dropped
  (`TapEchoHold`): counted from the old screen they would be off. The count runs from the cursor's
  cell to the tapped one over the rows the emulator wrapped at the margin
  (its line-wrap flags; tmux keeps them when it redraws, as after the
  keyboard shows), one per character, so a wide character counts once and
  a blank at a wrap left by a wide character that did not fit is skipped;
  past the end of the text it stops at the end. Rows outside that wrapped
  line (a real line break in the command, output, the empty screen) keep
  the plain tap. The tap is taken in `TerminalInput` before the Termux
  view sees its lift (the view gets a cancel), so it neither counts as a
  tap nor sends a mouse click; the keyboard shows as for any tap. Not
  while TalkBack explores by touch.
  - Plain shell: only while the emulator is on its normal screen; whatever
    reads input there gets the arrows (a `read` or password prompt too).
  - tmux: the outer screen is always tmux's alternate one, so one exec
    asks tmux for the pane's `alternate_on`, `pane_in_mode`,
    `window_panes`, `window_zoomed_flag` and `pane_current_command`
    (`tmuxTapStateCommand`, `parseTapToShell`). Three outcomes: a shell on
    its own screen gets the arrows, if the cursor's line (its text and the
    cursor's place in it, `cursorLineState`) is unchanged since the tap;
    any other answer within 2 s gets the click the view would have sent;
    no answer, a failed or a late one gets nothing. One exec at a time (a
    tap meanwhile is dropped; a question open 2.5 s counts as no answer
    and shows the keyboard), and an answer stands 400 ms for the same
    line. A `read` prompt inside `bash` is `bash` to tmux (without
    `read -e` it shows the arrows as `^[[D`). The keyboard shows after
    the answer, not at the tap: coming up it resizes the terminal and
    tmux redraws, which would otherwise change the line under the
    question. Line-wrap flags survive that redraw (seen on tmux 3.x).
  - zsh's RPROMPT and an autosuggestion right of the cursor read as text:
    a tap on them sends → past the typed end, which the shell stops at
    or, for fish and zsh-autosuggestions, takes as accepting the
    suggestion. A shell that starts tmux or screen by hand in a plain tab
    is on the alternate screen and keeps the plain tap.
- Full screen (the corners icon in the bar) hides the bar and the system
  bars; the terminal, the session tabs (when there are several), the
  snippets and the keys stay, and a thin line says what a session that is
  not open yet is doing. The small round button (drag it aside) or Back
  leaves it, a second Back leaves the terminal. The terminal remembers it
  separately from the web pages. Landscape with the keyboard up hides the
  bar anyway, and the session tabs too while there is only one session;
  hide the keyboard to reach the icon.
- Settings → Terminal → Direct input is on by default. Existing settings
  files without this value also get direct input; an explicitly stored
  choice is preserved. Direct input sends composing changes immediately
  and requests no suggestions. Turn it off to let the keyboard buffer a
  word and offer suggestions before sending it. The choice is saved
  for all terminals. With it off, sticky Ctrl/Alt/Shift applies when the keyboard
  commits text; hardware key events work in either mode.
- Short ⌨ shows/hides the system keyboard. Hold ⌨ or use ⋮ → Text input
  to open the visible multiline editor; Settings → Terminal explains both.
  There is no separate Keys/Text selector. Text hides all terminal-key and
  command-chip rows, so
  the keyboard can compose words and offer corrections without sending
  anything to SSH. Expand opens the same draft full screen; collapse or
  Back returns to the compact editor. Enter in the editor adds a newline.
  Insert uses the normal paste checks and does not add terminal Enter;
  multiline text without bracketed paste still asks first. An accepted
  insertion clears only the submitted draft revision, closes the editor
  and restores the main terminal keys with additional rows collapsed.
  Canceling or a failed insertion keeps the draft and editor. Hold Insert to
  explicitly paste and send one Enter. The return glyph marks this secondary
  action, as the pencil on ⌨ marks the editor action. Unsafe multiline input
  still asks, with Enter shown on both confirmation choices. Pending sends
  retain the exact client/output generation; execute is canceled on tab change.
  The >_ action returns to terminal keys without
  submitting or discarding the draft; additional keys are collapsed again.
  Drafts and selections are separate
  per SSH session, kept only in process memory, and released when the
  session is closed or replaced. They are not restored after process death.
- Snippets: a row of saved commands above the keys. Tap types a command
  without Enter (to finish it first), long press types it and presses
  Enter; the manager says so. An empty list shows no row. The last + chip
  or the terminal's ⋮ → Commands opens the manager: add, change, delete
  (with Undo, as connections),
  ↑ / ↓ to reorder. One list per
  phone, for every profile and device, in `snippets.json`
  (`snippets/SnippetStore.kt`; a file that does not parse is kept as
  `snippets.corrupt.json`). Sent only into an open session; otherwise the
  app says the session is not open. Line breaks are sent as CR, as Enter
  is. A held Ctrl / Alt / Shift does not apply to a snippet: it is typed as saved,
  and sending it releases the hold. A write that fails keeps the list as it
  was and says so (as a setting that cannot be saved does).
- Sessions live in the app, not in the screen: several at once; the
  Sessions tab leads back. A session ends when its tunnel goes (Disconnect,
  Disconnect all, Forget); "Reconnect" starts a new one with the same login.
  When the session shown goes that way, the terminal says "The tunnel was
  closed." and shows the next one (or leaves when none is left).
- Session tabs: a thin row between the bar and the terminal, shown with one
  session too (`ui/ssh/SessionTabs.kt`). A tab has the profile's colour
  dot and "user · device" (":port" when not 22); a second and third
  session to the same user, device and port read "· 2", "· 3", in the
  order they were opened, kept while they live (closing one renumbers
  nothing; the next one counts on from the highest open one). A small
  spinner and a dimmed name while connecting, a red dot next to the
  profile's once it ended or failed. Tap switches (no swipes: the terminal
  uses them to select text); the row scrolls and brings the selected tab
  into view. Long press: Close session, and Reconnect once it has ended
  (never on a live shell). Close does not ask: the tab goes at once with
  "Closed: 1 · Undo"; the shell ends when the notice goes, and Undo brings
  the tab back with the same live session, selected. Closing the tab shown
  shows its left neighbour. "+" at the end opens another session to the
  selected one's device and port with the same login, at once, and selects
  it. A login the device refused, or a remembered password forgotten since,
  asks with the login dialog instead; a session that went meanwhile says
  "The session is gone";
  long press on "+" opens the login dialog for that device and port, to log
  in as another user.
- "Open in external app" sends `ssh://<user>@127.0.0.1:<port>` to an SSH app
  (Termius, JuiceSSH, …).

Connecting or disconnecting another port does not restart frpc: the app
rewrites `frpc.toml` and calls frpc's admin API (`GET /api/reload`, on
127.0.0.1 with a random port, user and password made for each frpc run),
and frpc swaps only the visitors that changed. Open SSH sessions and web
sockets of the other tunnels stay up. frpc is restarted (dropping them)
only when the reload fails or something frpc reads only at start changes:
the server, the device's TLS material or token.

The other end still restarts: a connect or disconnect changes what the
target device exposes, and its Linux agent restarts its own frpc on any
config change. So a port connected or disconnected on the same device
drops that device's other open sessions (seen on a WB controller: its frpc
restarted 2 s after the phone connected port 80). Tunnels to other devices
and phone-only changes (a moved local port) keep their connections.

## Files

"Files" in the "⋮" menu of a saved SSH connection (device card and
Connections tab) asks for the login as Terminal does (the same dialog,
remembered method, pinned host key) and opens the device's files over
SFTP; the folder icon in the terminal's bar does the same for the session
shown, with its login. A connection that is down is connected first; the
screen waits for the tunnel. Files use an SSH connection of their own
(`files/SftpBrowser.kt`), so a transfer and an open terminal do not touch
each other; both log in through `ssh/SshConnector.kt`.

- It opens in the user's home folder. The path bar on top: tap a part to
  go there, tap the last part to type a path (absolute, relative, `~`).
  Back goes up a folder and leaves at `/`; the arrow in the bar leaves at
  once. Leaving while files are being transferred asks first ("N
  transfers in progress": Stay, or Leave and cancel); should they all
  finish meanwhile, the screen leaves, and should one fail, it stays on
  the failure. The path shown is always the folder's real one (links
  resolved), so relative link targets in it are shown right.
- Folders first, then files, by name; size and modified time. Dot names
  only with "⋮ › Show hidden files", remembered in `settings.json`.
- Symlinks carry a link badge and their target (`→ /mnt/data/etc`); a link
  to a folder opens at its target, a broken one (nothing at the target)
  says so. A target the user may not look at, or a loop, is not "broken":
  it can still be downloaded, the device says whether it serves it. A
  link's card has "Go to the target" (the target folder, or the folder its
  target is in). Links are looked into eight at a time.
- Tap a folder: it opens. Tap a file, or the small "⋮" at the end of any
  row: its card, a bottom sheet like "New connection" — name, path, a
  link's target, size, modified, permissions (`rwxr-xr-x  755`) and owner
  (SFTP gives the uid and gid as numbers, so numbers are shown). Nothing
  is transferred until an action is tapped: Open, and for files Download
  and Share; a folder's card has Open only (folders are not downloaded
  yet). A transfer of that file shows in the card with its bar and ✕; the
  card closes when the file is handed to another app.
- Long press starts selecting: rows get a checkbox, taps add and remove,
  the bar shows the count, "Select all", and Download and Share while a
  file is among the picked (folders and special files are left out, and a
  notice says how many). Back or ✕ ends it, as does going to another
  folder. The actions come from `ui/files/FileSelection.kt`, where stage 2
  adds Copy, Move, Rename, Delete. Several files shared at once are
  downloaded to the cache, then shared together.
- Open hands the file to another app after downloading it to the app's
  cache ("Open with", through the FileProvider). Download writes into a
  phone folder chosen once with the system folder picker (kept with a
  persistable grant; "⋮" changes it, and losing access to it asks for it
  again); a name that is there already becomes `name (1).ext`. A download
  that fails or is cancelled is deleted, never left half written under its
  name. Downloads, Open with and Share run two at a time; the others wait
  on their rows ("Waiting…", ✕ drops one). When a batch loses access to
  the download folder, the picker is asked once and those files are
  downloaded again into the folder picked; a picker cancelled from the
  selection keeps the selection.
- "+" uploads files picked with the system picker into the folder shown,
  one at a time, each written to a hidden `.name.frpjump-part` (a long
  name is cut to fit 255 bytes, with a short hash) and renamed at the
  end, so a half upload never replaces a file. A part file there already
  is replaced when it is over ten minutes old (an interrupted upload),
  else the upload takes the next name (another upload may be writing
  it); a failed or cancelled upload removes the part file it made, and
  only that one, before the connection closes. A taken name becomes
  `name (1).ext`; names being uploaded to are held, so two uploads of one
  name get two names, and a name taken just before the rename moves the
  upload to the next one.
- Progress shows on the row, with ✕ to cancel just that transfer (its half
  copy or part file is removed as on any cancel; an upload waiting its turn
  is dropped, the others go on); a failure stays there, in plain words,
  with Retry and Dismiss. A refused login offers "Change login" (the login
  dialog again) instead of Retry; a host key to decide on asks as the
  terminal does, also when a transfer meets it.
- Pull to refresh. With the tunnel down, or SSH failing, each folder shows
  as last listed (kept per profile, device, port and folder in the app's
  cache, `files-listings/`, at most 5000 entries a folder, which the screen
  then says; removed when the profile is forgotten), marked "No
  connection", with Retry (which connects the tunnel when it is down);
  nothing can be downloaded or uploaded then.
- Transfers belong to the screen in this version: leaving it stops them,
  which is why leaving with transfers going asks first.
  Files handed to other apps (`files-open/<profile>/`) stay a while, as a
  share target may read them later: closing a file screen removes those
  older than two hours, the app's start those older than a day, and
  forgetting the profile all of its own. Closing waits up to 15 s for
  cancelled transfers to clean up, then closes the connection anyway.

## Third-party libraries

The app lists them too, with the full license texts: Settings ›
Components and licenses.

| Library | Version | License |
| --- | --- | --- |
| [frp](https://github.com/fatedier/frp) `frpc`, built into the APK | 0.70.0 | Apache-2.0; the Go standard library (Go 1.25.3) and the Go modules in it: see below |
| [sshj](https://github.com/hierynomus/sshj) | 0.41.2 | Apache-2.0 |
| [BouncyCastle](https://www.bouncycastle.org/) bcprov / bcpkix (via sshj) | 1.84 | MIT (Bouncy Castle licence) |
| [Termux](https://github.com/termux/termux-app) terminal-emulator / terminal-view (JitPack) | v0.118.3 | Apache-2.0 |
| slf4j-api, asn-one (via sshj) | 2.0.17, 0.6.0 | MIT, Apache-2.0 |
| [CameraX](https://developer.android.com/jetpack/androidx/releases/camera) camera-camera2 / camera-lifecycle / camera-view | 1.4.1 | Apache-2.0 |
| [ZXing](https://github.com/zxing/zxing) core | 3.5.3 | Apache-2.0 |
| [AboutLibraries](https://github.com/mikepenz/AboutLibraries) Gradle plugin (build time only) | 11.6.3 | Apache-2.0 |
| [jsoup](https://jsoup.org/) static HTML parser | 1.24.1 | MIT |
| [desugar_jdk_libs](https://github.com/google/desugar_jdk_libs) Android core-library support | 2.1.5 | GPL-2.0 with Classpath Exception; Apache-2.0 portions; OpenJDK licensing/assembly notices |
| [Sora Editor](https://github.com/Rosemoe/sora-editor) editor / language-textmate ([sources of 0.24.6](https://github.com/Rosemoe/sora-editor/tree/0.24.6)) | 0.24.6 | LGPL-2.1 |
| [Eclipse tm4e](https://github.com/eclipse/tm4e) core and language configuration, a copy inside language-textmate ([its sources in the Sora 0.24.6 tree](https://github.com/Rosemoe/sora-editor/tree/0.24.6/language-textmate/src/main/java/org/eclipse/tm4e)) | Sora's copy | EPL-2.0 |
| [joni](https://github.com/jruby/joni), [jcodings](https://github.com/jruby/jcodings) (via language-textmate) | 2.2.7, 1.0.64 | MIT |
| [snakeyaml-engine](https://bitbucket.org/snakeyaml/snakeyaml-engine), [Gson](https://github.com/google/gson) (via language-textmate) | 3.0.1, 2.13.2 | Apache-2.0 |
| Eclipse JDT annotations (via language-textmate, compile-time annotations) | 2.4.100 | EPL-2.0 |
| TextMate grammars from [VS Code](https://github.com/microsoft/vscode)'s built-in extensions, in `app/src/main/assets/textmate/` | 1.142.0 (YAML 1.90.0) | MIT, TextMate Bundle License, Apache-2.0 (Dockerfile): see `NOTICE.md` there |

jsoup's exact MIT copyright/license and desugar_jdk_libs' GPL-2.0 + Classpath
Exception, additional licensing information and assembly exception are bundled
in `app/src/main/assets/licenses/` and shown in Components and licenses. The
unmodified desugar dependency's [2.1.5 source revision](https://github.com/google/desugar_jdk_libs/tree/73170c345e6a762fc6a1f0301bb15218850023ef)
contains `VERSION_JDK11.txt` = 2.1.5; Components links to that revision, not an
unrelated tag. Its Apache-licensed portions retain the bundled Apache text.
The desugaring configuration artifact is build-time data, not a separate runtime
library in the APK. No upstream `NOTICE` file exists at that source revision;
the two separately named OpenJDK notices above retain their text (trailing
whitespace is normalized in the additional licensing information).

termux-app as a whole is GPLv3, but its LICENSE.md lists terminal-emulator
and terminal-view as Apache-2.0 (derived from Jack Palevich's Terminal
Emulator for Android); only those two modules are used. The app drives
Termux's `TerminalSession` from the SSH stream instead of a local pty
through package-private members (`com.termux.terminal.RemoteTerminal`);
re-check that class when bumping the Termux version.

`frpc` is a static Go binary: besides frp it holds the Go standard library
and the 44 Go modules frp uses (golang.org/x, quic-go, kcp-go, pion,
wireguard-go, k8s.io and others: MIT, BSD-2/3-Clause, Apache-2.0, and
hashicorp/yamux under MPL-2.0). The app lists them under frpc in Settings ›
Components and licenses, each with its license files (and NOTICE files,
where a module has them) and the address of its source at the version built
in. yamux is built in unmodified, from frp's pinned fork
[fatedier/yamux@d0154be01cd6](https://github.com/fatedier/yamux/tree/d0154be01cd6).

The list is made from the binary itself: `scripts/build-frpc.sh` reads the
modules from frpc's build info (what `go version -m` prints) and their
license files from the module cache the build fills, into
`app/src/main/assets/licenses/frpc/` (`modules.json` and one file per
distinct license text, so each copyright line stays). That directory is
committed with the binary, so the app build needs no Go; `ComponentsTest`
checks that its frp version is `FRPC_VERSION` and that every module's
license has its text. `scripts/build-frpc.sh --licenses-only` remakes it
for the binaries already in `jniLibs` without rebuilding them.

Copyright of the viewer's components: Sora Editor (C) 2020-2026 Rosemoe;
tm4e (c) 2015-2017 Angelo ZERR, (c) 2022 Sebastian Thomschke, (c) 2023
Vegard IT GmbH and others, initially (C) Microsoft Corporation and (c) 2013
GitHub Inc.; joni and jcodings (c) JRuby Team; the grammars' holders are in
`app/src/main/assets/textmate/NOTICE.md`. The full license texts (LGPL-2.1,
EPL-2.0, MIT, Apache-2.0, the TextMate bundle license) ship in the APK, in
`app/src/main/assets/licenses/`.

Sora Editor is LGPL-2.1: the app uses it unchanged, as a library from
Maven Central, and the release build keeps its classes (and tm4e's, joni's,
jcodings') whole and under their own names (`app/proguard-rules.pro`), so a
build with another version of the library can replace it. The app's sources
being open, rebuilding it with a modified Sora is the other way.

Android's built-in "BC" provider lacks ed25519 and curve25519, so the app
replaces it with the full BouncyCastle provider at startup (appended, so TLS
and the Keystore keep their providers).

## Build

Needs the Android SDK (platform 36, NDK 26.3 for frpc), a JDK 17+ with `javac`,
and Docker for the frpc build.

```sh
scripts/build-frpc.sh        # upstream frpc 0.70.0 -> app/src/main/jniLibs/<abi>/libfrpc.so
./gradlew :agent-core:test :agent-openai:test :app:testDebugUnitTest :app:assembleDebug
```

The optional [LLM assistant](docs/agent-contract.md) keeps working when you leave the chat; while the chat is off screen a quiet
notification (fixed text, no content) shows that it works, with Stop, and how it ended; a tap opens the chat. It uses the separate
`agent-core` JVM module and `agent-openai` protocol adapter. Its Settings
switch is off by default. Settings provides secure provider setup, explicit
model discovery and memory-only text chat. Requests start only with Send or
Fetch models. Tools has independent default-off switches for best-effort free
DuckDuckGo search, static public HTTPS page reading and optimistic same-model
JPEG/PNG inspection, plus private profile/device/connection information across all
profiles through the same API as Devices and Connections. That information tool
performs one ordinary device-list refresh only when invoked. No JavaScript/browser
execution, tunnel control or automatic app-data upload. A fifth default-off SSH
command switch permits one noninteractive command on a saved SSH connection from
any profile through an already ready tunnel, with existing login/host-key policy;
no terminal is required. FULL SSH ACCESS can read/change the remote system and
files within account rights. Commands/output may contain secrets and are sent to
the configured model. Stop owns only this command’s client and waits for actual
cleanup; timeout is not proof of remote stop and commands are not automatically
retried. Stdout/stderr capture is bounded with honest exit/unknown status. Queries go to
DuckDuckGo; selected public text/images and explicitly requested private profile
information go to the configured model, with normal token charges. See the assistant contract for
limits, public-only URL policy and truthful failure/provenance behavior.

The APK builds without `libfrpc.so` too, but tunnels then cannot start.
If Gradle reports that the toolchain has no `JAVA_COMPILER`, point `JAVA_HOME`
at a full JDK, e.g. `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`.

`./gradlew installMinified` installs the release as R8 makes it (shrunk and
renamed), signed with the debug key and with x86_64 too, over a debug build:
the way to check the R8 rules (`app/proguard-rules.pro`) on a phone or the
emulator before a release.

## Release

The release build carries frpc for arm64-v8a only (phones; the debug build
also has x86_64 for the emulator), is minified with R8 and shrinks resources
(`app/proguard-rules.pro` says what is kept and why; the mapping for stack
traces is `app/build/outputs/mapping/release/mapping.txt`, keep it with the
release). It is signed with the release key, which never goes into the
repository. Put its location and passwords in `~/.gradle/gradle.properties`
(or the environment, same names):

```properties
FRPJUMP_RELEASE_STORE_FILE=/path/to/frp-jump-release.jks
FRPJUMP_RELEASE_STORE_PASSWORD=...
FRPJUMP_RELEASE_KEY_ALIAS=...
FRPJUMP_RELEASE_KEY_PASSWORD=...
```

Without all four, `./gradlew assembleRelease` still builds, says so, and
leaves an unsigned `app-release-unsigned.apk` that cannot be installed; the
debug build never needs them. Every release must be signed with the same
key: Android installs an update only over an app with the same signature,
so a phone that has a debug build (or one signed with another key) has to
uninstall it once before the first release goes on.

Releases are built and published by GitHub Actions
(`.github/workflows/release.yml`), which holds the key in the secrets of the
GitHub environment `release`, open only to `main` and `v*` tags:
`FRPJUMP_RELEASE_KEYSTORE_B64` (the PKCS#12 file, base64) and
`FRPJUMP_RELEASE_STORE_PASSWORD` (store and key password, alias `frpjump`).
To publish a version:

1. Raise `versionName` and `versionCode` in `app/build.gradle.kts` and add
   the release notes as `docs/releases/<versionName>.md`; merge to `main`.
2. Tag that commit and push the tag:

   ```sh
   git tag v0.2.0 && git push origin v0.2.0
   ```

The workflow builds frpc and the APK, runs the unit tests, then
`scripts/release.sh --publish`. Running the workflow by hand on `main`
(Actions › Release › Run workflow) builds and checks the same signed APK
without publishing; on any other branch it refuses. Either way the APK, its
`.sha256` and the R8 mapping are kept as the run's artifact for 90 days
(public, as the repository is); download and keep the mapping of each
published release.

`scripts/release.sh` does the same on this machine:

```sh
scripts/release.sh                                   # dist/frp-jump-android-<version>.apk, .apk.sha256, -mapping.txt
scripts/release.sh --publish --notes-file notes.md   # also GitHub release v<version> with the APK and .sha256
```

`--publish` refuses unless the tree is clean and on `origin/main`, there is no
`v<version>` release yet and no `v<version>` tag other than on this commit,
versionCode is above that of every other `v*` tag, and apksigner and aapt2
are there; the built APK must say the versionName and versionCode of
`app/build.gradle.kts`. With `FRPJUMP_RELEASE_CERT_SHA256` set (CI sets it
to the release certificate,
`1ae85a21696641cf9cb167abab8846b9b2705d5e2e36f79c61e6b921f3352336`), an APK
signed with any other key is refused.

The release is published as a normal one, not a pre-release, even for a
version such as `0.2.0-beta2`: the app asks GitHub for the latest release,
which skips pre-releases and drafts. The notes file is what the app shows
under "What's new".

## Updates

The app looks for a newer release in this repository's GitHub Releases
(`releases/latest`, no token): when it is opened and a day has passed since
GitHub last answered, and whenever the owner taps the version row in
Settings. The answer's ETag is kept with the release it described, so an
unchanged release costs a `304 Not Modified`, which GitHub does not count
against the 60 requests an hour it allows without a token
(`update/Updater.kt`, `update.json` in the app's files).

- Versions compare as semver, a pre-release before its release:
  0.2.0-beta1 < 0.2.0-beta2 < 0.2.0 (`update/AppVersion.kt`).
- A newer release shows in Settings as "Update available: x.y.z" with an
  "Update" button, and once per version as a snackbar on the other tabs.
- "Update" opens the release notes and "Download and install". The APK is
  the release's `.apk` file (`frp-jump-android-<version>.apk` when there are
  several); it is downloaded into the app's cache with the progress in the
  sheet and checked against the SHA-256 in `<apk>.sha256`. A release without
  that file, or a download that does not match it, is not installed.
- Then the APK itself is read (`update/ApkCheck.kt`): it must be this app's
  package, with a higher versionCode, versionName the release's version, and
  exactly the installed app's signing certificates. Anything else is
  deleted and the sheet says why.
- What each check protects: the SHA-256 only shows the file arrived as it was
  published (no truncated or swapped download); it comes from the same
  release, so it does not protect against a release someone else published.
  The signature check does: only an APK signed with the release key passes,
  which Android's installer would insist on anyway, but the owner then
  learns why before the installer opens. Downloads go only to GitHub
  (`github.com`, `api.github.com`, `*.githubusercontent.com`, https only, no
  redirect elsewhere) and only from this repository's release files.
- The checked APK goes to the system installer, which asks the owner. If
  Android does not yet let the app install apps, a dialog says so and opens
  "Install unknown apps" for it; back with it allowed, installation goes on.
  Nothing is installed without the owner's taps.

## Install

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Enroll

On a laptop that is already enrolled:

```sh
frp-jump-client devices add-token --name phone --qr
```

It prints the enroll line and, below it, a QR code of the same line drawn
with block characters. In the app, "Add profile" (or the first screen):

- "Scan QR code" opens the camera, asking for the permission at that tap.
  A code that is an enroll line ticks, closes the scanner and fills the
  line field, which is then read as a paste is; any other code says "This
  QR is not a frp-jump enroll line" and scanning goes on. The torch button
  helps with a dim screen. The terminal draws light modules as glyphs, so
  on a light terminal the code comes out inverted; the scanner reads both.
  Refused once, a line says what the camera is for; refused for good, a
  line offers "Open settings". Pasting works either way.
- "From gallery" (under "Scan QR code", and on the scanner beside the
  torch) reads a picture of the code instead: a screenshot, or the code
  sent as an image to this same phone, which cannot scan its own screen. It opens the system photo picker, images only, with no
  storage permission. An enroll line fills the field as a scan does; a
  picture without a code says "No QR code found in this picture", another
  code says it is not an enroll line, and the scanner stays. On the form
  that line goes once the enroll line changes.
- Or paste the printed `frp-jump-client enroll https://… <token> --name phone`
  line as is; line breaks from a narrow terminal are fine. A bare
  `<url> <token>` works too. Without `--name` on the laptop the line ends in
  `--name <pick-a-name>`: that placeholder is ignored, and the app asks for
  the phone's name when the server wants one.

Either way the app shows "Server: <host>"; name and colour the profile and
tap "Connect phone". The token is single-use.

Frames are decoded with ZXing (`enroll/QrDecoder.kt`: QR only, try harder,
also inverted) on one background thread, the newest frame only, from
CameraX's analysis stream; no Google Play Services. A picture is loaded
upright and scaled to at most 2000 px a side, transparent pixels as white,
and decoded with the same hints, first with ZXing's hybrid binarizer, then
its global-histogram one (`enroll/QrPicture.kt`).

## License

[MIT](LICENSE), as [frp-jump](https://github.com/aadegtyarev/frp-jump).
The bundled components keep their own licenses, see
[Third-party libraries](#third-party-libraries).
