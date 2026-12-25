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

Connect your controller over USB, launch QuPath, and choose *Extensions > Controller > Controller layout...*

If QuPath is already running, click the *Refresh* button in the controller layout window.
Recently received axis and button inputs are outlined in orange in the layout,
including inputs whose actions are disabled. Inputs appear in the controller's
declared order unless you sort the table by a column.


## Compatibility

| Controller | macOS | Windows |
| :---: | :---: | :---: |
| DualSense (PS5) | ✅ | ✅ |
| Xbox 360 | ✅ | ❌ |
| SpaceMouse | Untested | Untested |

> Game controllers are USB only. SpaceMouse USB and wireless receiver support
> is included but has not yet been verified across models or operating systems.

SpaceMouse translation defaults to panning on X/Y and continuous zoom on Z;
its buttons and rotation axes can be configured in the controller layout.
Map an axis such as yaw to *SpaceMouse rotate (analog)* to rotate the view.
Map a button to *Rotate 90 degrees clockwise* to advance to the next clockwise
multiple of 90 degrees, whether or not analog rotation is enabled.
Panning follows the screen axes even when the viewer is rotated.
Map a button to *Toggle pixel classification overlay* to show or hide the
pixel-classification overlay without changing annotations or detections.
Map buttons to *Toggle SpaceMouse rotation* and *Toggle SpaceMouse zoom* to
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
The numbered buttons represent HID bit positions, not physical button labels.

For troubleshooting, enable *Log HID diagnostics* in the layout window and
reproduce the issue. Entries prefixed `[Controller HID]` appear in QuPath's
log. Logging is off by default and records device IDs, report timing, motion
and button data, but not device serial numbers. It stays enabled when the
layout window is closed; uncheck it after collecting the relevant entries.

For an experiment with automatic HID scanning disabled, build with
`-PmanualHidScanTest=true`. In this build, use *Refresh* to detect newly
connected controllers; ordinary builds retain automatic scanning. Read-error
recovery may still trigger a one-off scan.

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