## Plain English
- MultiMini has a new logo. It shows in the app window, the taskbar, the Start menu and desktop shortcuts, the installer, the Linux app menu and the macOS Dock.
- The project page on GitHub has a new header with the logo and quick facts about the app.
- No other changes to how the app works. The multitask fixes from 1.11.3 are unchanged.

## Detailed
- The publisher-supplied SVG is now the master logo (`multimin-logo.svg`). It is rendered once to a 512x512 PNG with transparent corners, and every other icon is made from that PNG: the Windows `.ico` files (16 to 256 px), the installer wizard images, the Flatpak icon and the macOS `.icns`.
- The in-app logo used to be drawn from shapes hard-coded for the old design. It now draws the bundled logo image, scaled down in halving steps and cached per size, so small window and taskbar icons stay smooth.
- The Windows release is built from the previous release's runtime. Its `MultiMini.exe` launcher icon is now replaced with the new icon during packaging, so Explorer, shortcuts and pinned taskbar icons match.
- `MultiMini.exe --check-updates` (a diagnostic command; in-app updates on Windows use the separate PowerShell updater and were not affected) crashed on Windows: the bundled runtime has no `java.net.http` module. The release lookup now uses `HttpURLConnection` from `java.base`, error descriptions no longer reference `java.net.http` classes, and on Windows the command now reports the Windows ZIP instead of the Linux asset. Full Windows packaging also adds `java.net.http` to the runtime, matching macOS. Linux and macOS update checks behave as before.
- The README has a banner (`docs/images/readme-banner.svg`) and badges for the latest release, license, Java and Python versions and platform.
