# BenchScope

An Android app that turns a Galaxy S26 Ultra (or any recent Android phone) into a bench microscope for micro soldering. It can send a clean full-screen feed to an HDMI monitor while the controls stay on the phone.

## Features
- **Lens picker:** "Auto" lets the phone choose the lens. If the phone exposes its physical lenses to apps, you can also **pin** one (for example the 5x periscope) so it can't switch away when you get close. Each entry shows the lens's closest focus distance.
- **Zoom:** slider (log scale), 1/3/5/10/20× quick buttons, and pinch-to-zoom.
- **Focus:** tap the image to focus *and lock* (it won't hunt when the iron enters the frame). There's also a manual focus slider with an approximate distance in cm.
- **Exposure:** EV slider plus an exposure lock, so shiny solder and the hot tip don't make the picture pump.
- **Reticle:** crosshair, grid, or off.
- **Rotate** (90° steps) and **mirror**, to match however the phone is mounted.
- **Freeze frame** to inspect a joint, and **Snapshot** to save a full-resolution photo to Pictures/BenchScope.
- **External monitor:** when the phone is mirroring to HDMI, the monitor gets the full-quality feed with an optional info bar. The phone switches to a low-res copy you can still tap and pinch.
- Keeps the screen on and remembers your settings.

## Monitor setup (S26 Ultra)
1. Use a USB-C → HDMI cable or hub that supports video (DisplayPort Alt Mode).
2. When you plug in, choose **screen mirroring rather than Samsung DeX** (or turn off DeX auto-start in its settings). BenchScope then takes over the monitor with a control-free feed.
3. If DeX starts anyway, the app still works. It just runs as a window on the monitor.
4. If the monitor image is sideways or upside down, tap **Rotate**.

## Building

### Option A: no PC (GitHub Actions)
1. Create a new GitHub repository and upload this whole folder, including `.github/workflows/build.yml`.
2. Each push builds the app automatically. Go to **Actions → Build APK → latest run → Artifacts** and download **BenchScope-apk**.
3. Unzip it on the phone, open `app-debug.apk`, and allow "Install unknown apps" for your browser or file manager when asked.

### Option B: Android Studio
1. Open the folder in Android Studio (Ladybug or newer). If it asks, let it create the Gradle wrapper.
2. Turn on USB debugging on the phone and press **Run**.
   Or use **Build → Build APK(s)**; the APK goes to `app/build/outputs/apk/debug/`.

## Tips
- Mount the phone 25–40 cm above the board and pick the 5x lens (pinned, if it's listed). Macro mode focuses far too close to leave room for the iron.
- Tap the joint once to lock focus, then lock exposure.
- Use diffuse lighting. The phone's own light is harsh; it's mainly useful for quick checks.
