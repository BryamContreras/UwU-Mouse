# UwU Mouse changelog

The complete historical notes in Spanish are preserved in [CHANGELOG.es.md](CHANGELOG.es.md).

## 0.3.23+75 — 2026-12-22

Changes since the public 0.3.8 release.

- Camera turns retain fractional movement during sustained input. Capture and injection do less work, and the mapper handles incoming events while Android queries game windows.
- The standard Free Fire camera retains horizontal compensation. New tests cover return accuracy, reversals and sensitivity. Diagnostics measure capture, queueing and injection acknowledgements separately.
- Session recovery after a window or focus change checks that previous contacts have been released before mapping resumes.
- Profiles can be duplicated, values can be adjusted one step at a time and mapped keys work with the cursor visible. Bubble placement has improved on DeX.

To update from 0.3.4 or later with the same signing certificate, close the session and the engine, install the matching APK over the existing app and reactivate the engine. For older versions, see the [migration guide](docs/MIGRATION_0_3_4.md).

## 0.3.14+53 — unreleased

- Add an opt-in “Optimización Mejorada FreeFire” camera setting to each profile. Its horizontal positional compensation uses application density and preserves fractional motion without temporal filtering. The existing camera path and precision aim retain their behavior.
- Add −/+ controls to editor and bubble sliders for single-step changes, preserving bounds and save semantics.
- Make physical keyboard text mode an explicit bubble choice. Showing the cursor leaves it off; hiding the cursor, stopping or changing context clears it.
- Retain the manual keyboard choice across the menu's own cursor rearm and capture replacement. Genuine capture loss or held physical input clears that choice.

## 0.3.13+51 — unreleased

- Rename the camera controller, policy, helpers and diagnostics consistently for UwU Mouse. Preserve the camera calculations, event ordering and saved profile format.

## 0.3.12+50 — unreleased

- Admit ordinary gameplay keys and mouse buttons directly to the ordered mapper queue when their capture, session and pointer ownership are current. Menu, cursor, modifier and complex-action transitions retain their main-thread barriers.
- Submit an already available camera MOVE and following contact edge in one bounded Binder call. Android still receives two ordered events and each event retains its own worker acknowledgment, focus admission and recovery checkpoint. Joystick MOVE boundaries remain unchanged.
- Share a recent positive focus observation only within that two-event operation; slow queries and changed window metadata force fresh admission. Pausing cancels the next unsent progress checkpoint without waiting for the active call's monitor.
- Replace the absolute 30-minute session cutoff with 30 minutes of inactivity since the last accepted input. Background heartbeats do not extend it, and expired or closed sessions cannot be revived by late acknowledgments.
- Add an isolated InputLab workload and separate composite-operation measurements. Synthetic timestamps are labeled explicitly and are not physical mouse latency.

## 0.3.11+49 — unreleased

- Share one immediately scheduled, bounded main-thread drain for native callbacks that require UI ownership. Preserve native event order, button/key barriers and capture checks while avoiding a Handler message for every deferred sample.
- Preserve recent physical sample timing between firing presses when precision aim is enabled. Reset its gain and direction on each button edge; sparse starts retain the previous nominal interval and pause or invalid input clears timing history.
- Add repeatable physical camera/click measurement windows and an offline analyzer separating original input timing from synthetic composition and injection ACKs. Report retained-ring coverage, observed click rate and contaminated workload labels explicitly.

These changes retain the synchronous injection path. An ACK does not establish game processing or display presentation. See [camera measurement](docs/PVP_LATENCY.md) for the protocol and limitations.

## 0.3.10+48 — unreleased

- Adapt confirmed calibration to the game's current verified window in memory, so moving, maximizing and resizing desktop windows do not require rewriting the saved profile.
- Recover an interrupted playing session in neutral cursor mode after the same game returns with stable, admitted geometry and verified released contacts. Explicit pause, stop/edit, lock, display loss and a different backend cancel automatic recovery; held actions are never replayed.
- Keep Android's mouse available when a combined USB receiver cannot provide optional keyboard-only shortcut capture. Independent keyboard nodes remain usable, and full mapping can capture both roles normally. Unsupported optional requests wait for an input inventory change instead of retrying continuously.
- Wait for held physical keys and buttons before reacquiring input, retaining native release checks. Capture acquisition retries at most once a second for 30 seconds and confirms native mouse ownership before marking automatic return complete.

Validation on a physical Samsung S25 Ultra running Android 17 in DeX covered repeated small/maximized window changes, return from Sound settings and the app, the floating volume panel, explicit pause and closure. Original profiles and volume were preserved, and each return started with a neutral cursor and no contacts. Local validation passed 104 Flutter and 1018 JVM tests; sustained held-input acquisition waits are covered by regression tests. These checks do not certify every firmware or multi-hour gaming session.

## 0.3.9+47 — unreleased

- Recognize Android 16/17 idle mouse hover and retained empty display entries when confirming global contact release. Pressed contacts, pilfered pointers, incomplete inventories and unknown formats still block closure.
- Keep repeated auxiliary WindowManager summaries out of the primary window inventory so newer firmware does not invalidate otherwise complete game context.
- Preserve game-exit tracking after external display removal. Repeated fresh global task absence can close a session even when window metadata is unavailable; minimizing or moving a live game continues to pause it.
- Exercise the observed firmware formats with JVM regressions and an Android framework regression on every supported API.
- Expose bounded on-request lifecycle diagnostics to distinguish unknown task queries, preparation, stale samples and window vetoes without adding a per-input task or background process.

Validation on a physical Samsung S25 Ultra running Android 17 covered active and paused game exit in mirroring and DeX, and session closure from Home on the phone and external display. The phone laboratory also reproduced blocked-contact recovery. Original profiles were preserved. The standalone production-parser probe passed 15 checks on Android's regex implementation; local validation passed 104 Flutter and 984 JVM tests. These checks do not certify every firmware or multi-hour gaming session.

## 0.3.8+46 — 2026-11-10

- Configure custom resolution directly in the System panel: the switch unlocks the width and height fields, and the check and reset icons sit on the same row. Turning the switch off or resetting restores the previous display setting.
- Keep the System panel available while editing or after applying a display change, without authorizing game input or retaining exclusive capture while the session is stopped.
- Separate the wireless debugging and overlay permission cards in landscape.
- Add icons to System, appearance, editor, profile and activation controls; correct the close, refresh and settings glyphs. Center icons with their labels in editor and profile buttons.
- Remove the separate resolution activity and release physical input capture while editing resolution fields.

## 0.3.7+45 — 2026-11-10

- Add custom logical resolution for the game's display, including mirrored HDMI, with orientation conversion, verification and restoration of the previous override.
- Stop mapping and release capture before display changes. Preserve profiles, check the result and journal recovery after backend restart without a permanent polling process.
- Add framework coverage for changing and restoring one virtual display without changing another. Mirroring can also change the phone image; results depend on device and adapter capabilities.

## 0.3.6+44 — 2026-11-10

- Integrate Free Fire camera compensation reversibly, consume the first sample after contact confirmation and renew only the camera contact when its finite range is exhausted.
- Route individual motion samples directly and batch consecutive samples under load while preserving sample times and control barriers. Discard physical camera samples older than 100 ms and expose bounded diagnostics.
- Add synthetic InputLab checks for reversals, batches, stale samples and camera renewal with joystick input. Large turns may feel different; equal touch coordinates do not guarantee equal in-game orientation.

## 0.3.5+43 — 2026-11-10

- Fix session closure in Samsung DeX when Android reports an idle hybrid touchscreen/mouse cursor, retaining the checks for actual contacts and stopped producers.
- Allow confirmed automatic closure without a focused desktop app. Minimizing, changing focus or moving a game preserves the paused session.
- Obtain geometry from the requested display and expand main/external display and Android 14–17 framework coverage.

## 0.3.4+42 — 2026-11-09

- Change the Android application ID to `dev.uwumouse.app`. Android treats it as a new installation: export profiles first, import them into the new app and grant permissions again. See the [migration guide](docs/MIGRATION_0_3_4.md).
- Add toggleable repeat loops and an optional 0–86400 second timer while retaining the previous hold-to-repeat default and 30–5000 ms interval.
- Make session closure available from Home during active, blocked or pending sessions; automatically close after the game task and window are confirmed gone.
- Improve permission status, connection settings, cursor styles, Do Not Disturb, editor and bubble presentation.
- Reduce unnecessary capture, drawing and background work; bound latency buffers and monitor polling. These code changes do not by themselves establish a measured improvement in end-to-end latency or long-session stability.
