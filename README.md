# QuPath Controller Extension

A [QuPath](https://github.com/qupath/qupath) extension for viewing and annotating images with a game controller.

## Installation

Requires **QuPath 0.7.0**.

1. Open QuPath and choose *Extensions > Manage extensions*
2. Click *Manage extension catalogs*
3. Click *Add* and enter this URL:
```
https://github.com/camlloyd/qupath-camlloyd-catalog
```
4. Click the `+` button next to *QuPath Controller extension*
5. Restart QuPath

> On macOS, QuPath may need accessibility and input-monitoring permissions before keyboard and mouse actions work. Grant these in *System Settings > Privacy & Security*.


## Usage

Connect your controller, launch QuPath, and choose *Extensions > Controller > Controller layout...*

Controllers are detected when the extension starts. Click *Refresh* in the
controller layout window after connecting, disconnecting, or changing a controller.
Use the controller dropdown to choose the active device. Refresh retains the
selection while it remains connected; if it disconnects, select another device.
Only the selected device is opened and polled. When switching devices, you can
keep the current profile, load an existing one, or create one from the current
layout. The controller's displayed name is suggested as an editable profile
name; profiles are not loaded automatically.
The list reflects the last scan; if a disconnected controller cannot be opened,
click *Refresh* to update it.
HID controller labels use an unambiguous platform-specific database name when
available, preserving a more detailed matching device-reported name. Otherwise,
manufacturer and product strings or the vendor and product IDs are shown.
Names can be generic or absent depending on the device and connection.
Database names do not add support for new input formats.

Loading or restoring a profile, resetting settings, and overwriting or deleting
a saved profile require confirmation. Before a change, controller layouts are
backed up as JSON in `controller-profile-backups` under the QuPath user
directory. Backups are retained until you remove them. In the Profiles tab,
choose *Restore backup...* and select a `current-` or `saved-` JSON file to
restore it as the current layout. Restoring does not overwrite a saved profile;
use *Save current layout as* afterward if you want to keep it as a named profile.
Backups created by this version cannot recover settings that were lost before
the backups existed.
On Windows, auxiliary HID interfaces are hidden when a preferred interface
belongs to the same physical device. If Windows cannot identify the device
container, interfaces remain visible rather than risking hiding a controller.
Recently received axis and button inputs are outlined in orange in the layout,
including inputs whose actions are disabled. Inputs appear in the controller's
declared order unless you sort the table by a column.


## Compatibility

| Controller | macOS | Windows |
| :---: | :---: | :---: |
| DualSense (PS5) | ✅ | ✅ |
| Xbox 360 | ✅ | XInput (testing) |
| 8BitDo SN30 Pro | Untested | USB X-input / Bluetooth D-input (testing) |
| XInput-compatible gamepads | Existing HID drivers only | USB / wireless XInput (testing) |
| SpaceMouse | Untested | ✅ |

> DualSense and the existing Xbox 360 HID driver support USB only. SpaceMouse
> USB and wireless receiver support has been tested on Windows, but not across
> all models or connection types.

Windows XInput gamepads use the existing Xbox positional layout, including
independent triggers. The layout's A/B and X/Y names describe Xbox positions,
so they may differ from a controller's physical labels. Standard XInput does
not expose the Guide button. The SN30 Pro's Bluetooth D-input mode shares this
layout. Bluetooth X-input and wireless adapters have not been tested; a
connection works through XInput only when Windows exposes it as an XInput
controller.

Only one controller is active at a time. Recognized non-Xbox HID devices,
including the SpaceMouse, take priority over XInput during initial selection.
When any XInput device is available, Xbox 360 HID entries are hidden to avoid
duplicate views; other recognized controllers can be selected in the dropdown.
This can also hide a separate legacy Xbox HID device until XInput devices are
disconnected. XInput reports a slot number rather than a reliable model name,
so those entries are labeled "XInput controller 1", etc.; the database cannot
associate an XInput slot with a physical controller.

SpaceMouse defaults to panning on X/Y, continuous zoom on Z, and continuous
rotation on yaw (initially disabled). Default buttons are 2: zoom to fit,
3: show overlay, 5: toggle fast/precise navigation, 6: toggle analog zoom
(initially enabled), 9: rotate 90 degrees clockwise, 13/14: previous/next
tool, 15: show annotations, 16: show detections, and 27: toggle analog
rotation (initially disabled). Other buttons, pitch, and roll are disabled.
Button numbers are HID bit positions and may differ from physical labels.
These defaults apply on first use or Reset; existing mappings and saved profiles
are not automatically replaced. Reset affects all controllers and sensitivities
and overwrites the saved Default profile, after confirmation and backup.
*Analog zoom*
and *Analog rotation* each have a *Normal* or *Inverted* Value that reverses
the selected input's direction. This also lets two one-way triggers operate
in opposite directions. When using an analog trigger, disable its corresponding
digital trigger action if you do not want both actions to fire.
Map a button to *Rotate 90 degrees clockwise* to advance to the next clockwise
multiple of 90 degrees, whether or not analog rotation is enabled.
Panning follows the screen axes even when the viewer is rotated.
Map a button to *QuPath show overlay* to show or hide the
pixel-classification overlay without changing annotations or detections.
Map buttons to *Toggle analog rotation* and *Toggle analog zoom* to
enable or disable those analog actions independently. Each toggle's Value
selects *Initially enabled* or *Initially disabled*; the default applies on connection and
when that toggle binding or its default changes. Without a toggle binding,
the corresponding action starts enabled. If multiple inputs toggle the same
action, the first in the controller's default input order determines its default.
Map a button to *Toggle fast/precise navigation* and choose *Initially fast* or
*Initially precise* in its Value column. In the Advanced tab, set normal speeds
and precision slowdown factors independently for pointer, pan, touch pad, zoom
and continuous rotation. Slowdown sliders run from 1 to 5 in steps of 0.25;
a factor of 1 leaves speed unchanged, while 5 makes it five times slower.
Changes apply immediately in both modes. The 90-degree
rotation command is unchanged. The initial mode applies on connection and when
that toggle binding or its initial setting changes. Without a speed toggle,
navigation starts fast.
To prevent runaway movement after lost reports, SpaceMouse motion stops after
500 ms without a fresh report for that axis group. A sustained movement may
therefore stop if a device only sends reports when its position changes.

For troubleshooting, enable *Log HID diagnostics* in the layout window and
reproduce the issue. Entries prefixed `[Controller HID]` appear in QuPath's
log. Logging is off by default and records device IDs, report timing, motion
and button data, but not device serial numbers. It stays enabled when the
layout window is closed; uncheck it after collecting the relevant entries.

Periodic HID scanning is disabled because it has been associated with
SpaceMouse hangs on Windows. Read-error recovery may still trigger a one-off
scan.

## Credits

Controller names include data from the community-maintained
[SDL GameControllerDB](https://github.com/mdqinc/SDL_GameControllerDB)
(revision `70f82c2cf9390c3f0add552eb36b60d360c4f91d`). Thank you to its
maintainers and contributors. The unmodified database and its zlib license
are included in the extension JAR.

## Building

The extension uses Java's foreign-function API with hidapi 0.16.0 instead of
hid4java. Build with JDK 25; the QuPath runtime must allow native access
(`--enable-native-access=ALL-UNNAMED`). The bundled library supports Windows
x86-64, macOS x86-64 and ARM64, and Linux x86-64 and ARM64. Linux uses hidraw
and requires appropriate device permissions. Controller compatibility varies
by platform; see the table above.

The Windows DLL is included in the repository. CI builds the macOS universal
library and both Linux libraries from the verified hidapi 0.16.0 source and
packages them in the extension JAR. For a full local build, place those
libraries in `build/hidapi-native/macos/libhidapi.dylib`,
`build/hidapi-native/linux-x86_64/libhidapi.so`, and
`build/hidapi-native/linux-aarch64/libhidapi.so`, then run `./gradlew build`.
The license and provenance are bundled with the libraries.

For a Windows-only local test JAR without the generated libraries, use
`./gradlew build -PwindowsOnlyHidTest=true`. This test build is not suitable
for distribution on macOS or Linux.

## Versioning and releases

Local and branch builds use the version in `VERSION`. A GitHub tag beginning
with `v` supplies the build version without the `v`. Pushing such a tag runs
the native-library build and tests, then creates a GitHub release with the
built JARs. The tag must match the version in `VERSION` without `-SNAPSHOT`;
prerelease suffixes such as `-rc1` and `-beta1` are also accepted and marked
as prereleases. Like the extension template, pushes to `main` do not start a
build; pull requests to `main` and manual workflow dispatch still do.

For example, with `0.1.0-SNAPSHOT` in `VERSION`:

```
git tag -a v0.1.0 -m "Release version 0.1.0"
git push origin v0.1.0
```

To tag the version in `VERSION` and push it using PowerShell:

```powershell
$version = (Get-Content VERSION -Raw).Trim() -replace '-SNAPSHOT$', ''
git tag -a "v$version" -m "Release version $version"
if ($LASTEXITCODE -eq 0) { git push origin "v$version" }
```

Update `VERSION` for the next development cycle after releasing.

## Default layout (DualSense)

| Input | Action |
| --- | --- |
| Left joystick | Move mouse pointer |
| Right joystick | Pan viewer |
| Cross | Left click |
| Square | Right click |
| Triangle | Shift + right click |
| Circle | Close open window (hold 1 s to undo) |
| Left bumper (L1) | Zoom out |
| Right bumper (R1) | Zoom in |
| Left trigger (L2) | Previous tool |
| Right trigger (R2) | Next tool |
| Left stick click (L3) | Zoom to fit |
| Right stick click (R3) | Toggle fast / precise navigation |
| D-pad up | Show/hide annotations |
| D-pad down | Fill/unfill annotations |
| D-pad left | Show/hide detections |
| D-pad right | Fill/unfill detections |
| Options | Save as |
| Create | Screenshot |
| Mute | Freeze/unfreeze controller input |
| Touch pad left | Show analysis pane |
| Touch pad bottom | Show detection measurements |
| Touch pad right | Show slide overview |
| Touch pad swipe | Pan viewer |