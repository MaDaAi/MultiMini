<p align="center">
  <img src="docs/images/readme-banner.svg" alt="MultiMini - Many windows. One screen." width="560">
</p>

<p align="center">
  <a href="https://github.com/MaDaAi/MultiMini/releases/latest"><img src="https://img.shields.io/github/v/release/MaDaAi/MultiMini?label=release&color=29abe2" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-2e3192" alt="License: MIT"></a>
  <img src="https://img.shields.io/badge/Java-25-e76f00" alt="Java 25">
  <img src="https://img.shields.io/badge/Python-3.14-3776ab" alt="Python 3.14">
  <img src="https://img.shields.io/badge/platform-Windows%2010%2F11-0078d4" alt="Platform: Windows 10/11">
</p>

# MultiMini

A Windows desktop multitasking utility that combines windows, games, displays, and images into configurable layers. Arrange sources, adjust visibility, and switch which source receives your input.

# Why I decided to create this app

I was behind on lecture videos and I wanted to play minecraft in the background, but I needed to see what was happening on the video. I was in a single player world on minecraft and I know I am not going to be completely focused on minecraft, so I wanted to watch the lecture videos overlayed on my Minecraft and have the visibility turned down. Thats what this app specializing in. The whole purpose of this app is to help users multitask just like I did. This app has many features for multitasking. This app can solve multitasking issues and help make multitasking easier on a single monitor setup.

## Features

- Window, display, image, and WGC game-window capture.
- Layer positioning, resizing, opacity, visibility, and alignment snapping.
- Multiple views with rename, duplicate, and delete controls.
- Multitask overlay with input switching and configurable shortcuts.
- Full-view and rectangular screenshots, clipboard copying, and a local gallery.
- Dark and light themes, accent colors, saved workspaces, and remembered sidebar widths.

Capture stays local. MultiMini does not record video or stream. Game-window capture uses Windows Graphics Capture compatibility; the controlled DX11 renderer is for testing only. Universal game graphics hooks are not implemented, and protected or exclusive fullscreen applications may be unsupported.

## Install

Download the recommended **Windows x64 portable ZIP** from [Releases](https://github.com/MaDaAi/MultiMini/releases). Extract the entire ZIP and run `MultiMini.exe`; keep the `app` and `runtime` folders beside it. Java, Python, and capture dependencies are bundled. No separate runtime installation is needed.

**Windows only (64-bit).** Linux and macOS support are coming soon; those versions are not available yet. Releases and support are public. The Windows app is currently unsigned.

## Use

Add sources to a view, arrange them in the preview, then start multitasking. Right-click a view tab to rename, duplicate, or delete it; at least one view remains. The mouse icon beside a source includes it in input switching. Hold Alt while dragging to bypass alignment snapping.

Default multitask shortcuts:

| Shortcut | Action |
| --- | --- |
| Right Ctrl | Switch input source |
| Pause | Swap visual layers |
| End | Exit multitask mode |
| Insert | Save the full multitask view |
| Ctrl+Shift+F12 | Select a screenshot region |

Change shortcuts and appearance in Settings. Screenshot shortcuts work only in multitask mode. Region capture offers Copy, Save, Copy and Save, and Cancel.

## Screenshots and saved data

Gallery provides previews, Copy, Keep, Delete, and Open file location. Unkept screenshots expire after seven days when cleanup runs; Keep prevents automatic deletion.

- Workspaces and preferences: `%APPDATA%\MultiMin`
- Screenshots: `%LOCALAPPDATA%\MultiMin\screenshots`

Views, sources, transforms, and settings are saved automatically. Keep original image files available and reselect window targets if they cannot reconnect uniquely. Updates and uninstalling preserve user data. Read the [Privacy Notice](PRIVACY.md) and [User Agreement](TERMS.md).

## Updates

Windows builds check for updates on launch. When a newer public release is available, choose Update and MultiMini downloads and verifies it, saves your workspace, replaces the app files, and relaunches. You do not need to download or handle checksum files. Saved views, sources, settings, agreement acceptance, and screenshots remain in your user data folders.

Only regular public releases are offered automatically. Portable ZIP releases are recommended for new users. Versions through 1.0.3 only update from installer releases; users on those versions need a one-time manual move to a portable release before receiving ZIP updates. Offline checks fail quietly. GitHub credentials are not embedded in the app.

## Development

Developers need a JDK and Python with the dependencies in `python/requirements.txt`. See [Windows packaging](docs/WINDOWS_INSTALLER.md) and [native development](native/README.md) for toolchain requirements.

```powershell
.\scripts\run.ps1 -DevelopmentGameCapture
```

The regular build is available as a safety fallback. Capture performance depends on hardware, monitor configuration, source behavior, and Windows permissions; native FPS and zero latency are not guaranteed.

## Support and license

Publisher: Mansoor Alakoozai, Canada. Report problems through [GitHub Issues](https://github.com/MaDaAi/MultiMini/issues). Remove private captures, personal data, and credentials before sharing reports.

MultiMini uses the [MIT License](LICENSE). Third-party dependencies retain their own licenses. Inno Setup is used to build optional Windows installer releases. MultiMini does not include OBS source code.


## Linux preview

Windows and Linux share the interface and application models in this repository.
The Linux beta includes local Flatpak packaging, X11/XWayland
window input, and optional KDE integration for native Wayland windows. Desktop
permission prompts and game compatibility vary; this is not a universal game hook.
See [Linux build and installation](docs/LINUX.md).
