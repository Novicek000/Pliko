<p align="center">
  <img src="docs/icon.svg" width="112" alt="Pliko icon">
</p>

<h1 align="center">Pliko</h1>

<p align="center">
  A file manager for Android: as clear as the built-in "My Files",<br>
  plus network shares, cloud storage, archives, a private vault and access from your computer.
</p>

<p align="center">
  <a href="https://github.com/Novicek000/Pliko/releases/latest"><img src="https://img.shields.io/github/v/release/Novicek000/Pliko?label=download&color=2F80ED" alt="Download the latest version"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/languages-17-white" alt="17 languages">
</p>

<p align="center">
  <img src="docs/screenshots/01-home-files.png" width="200" alt="Home screen">
  <img src="docs/screenshots/13-home-dark.png" width="200" alt="Dark mode">
  <img src="docs/screenshots/07-split-view.png" width="200" alt="Split view">
</p>

## Inspiration

Pliko's look and behaviour are modelled on the **My Files** file manager that comes with OnePlus phones (OxygenOS / ColorOS). Pliko is an independent project, written from scratch, and is not affiliated with or endorsed by OnePlus or OPPO. It uses its own name, icon and code.

## Download

The latest APK is always under **[Releases](https://github.com/Novicek000/Pliko/releases/latest)**. Download `Pliko-x.y.z.apk` to your phone and install it (Android will ask you to allow installs from that source).

**Android TV / Google TV:** the same `Pliko-x.y.z.apk` works on TVs. On a TV, Pliko switches to its remote-control interface by itself (Settings → Appearance → "TV interface (remote)" turns it on or off by hand): every button can be reached with the arrows, OK opens, holding OK selects files, the Menu key opens the ⋮ menu, and in the players Left/Right jump 10 seconds. Most TVs have no "All files access" screen; Pliko then turns the access on through Shizuku or root, or shows the one ADB command to run from a computer. Until 2.5.5 the TV had a separate app (`app.pliko.tv`); Pliko 2.6 offers to uninstall it.

Pliko checks for new versions by itself and offers to update (each version updates from its own APK). With Shizuku it can also update itself in the background (Settings → Updates).

## Languages

Polish, English, German, French, Spanish, Portuguese, Italian, Dutch, Czech, Ukrainian, Turkish, Indonesian, Arabic, Hindi, Chinese, Japanese and Korean. Pliko follows your phone's language by default, and you can pick another one in Settings → Appearance → Language.

## Features

**Files on your phone**
- Categories: photos, videos, audio, documents, APKs and archives. APK files show their app's icon
- Recent and Labels tabs, search, sorting, list and grid view
- Copy, move, rename, share and file details
- **Save as…** in Android's share window: save a file from Word, a browser or any other app in a folder you choose, on the phone, a network drive or in the cloud
- **Drag and drop**: selected files follow your finger like a stack of cards. Drop them on another folder or in the other pane and choose whether to move or copy
- **Split view** with a draggable divider: top/bottom in portrait, side by side in landscape. The second pane starts at the home screen, network and cloud included, and you can also open it from the home screen menu
- The arrow goes up one folder, the house icon takes you straight home
- Trash with restore and a retention time you set with a slider (1 to 90 days). Emptying it is instant: files are deleted in the background with a progress bar in the notifications
- **Private vault** protected by a password or fingerprint
- **Photo and video cleaner**: swipe left or right, with a full-screen preview
- View and edit text and HTML files

**Built-in viewer and players**
- **Photos**: full screen, swipe through the folder, pinch or double tap to zoom. JPG, PNG, WEBP, HEIC, AVIF, animated GIF, SVG, BMP, RAW (DNG) and even TIFF, PSD or TGA
- **Videos**: playback with a seek bar, 10 s jumps, screen rotation and next/previous video. In landscape: double tap to jump, swipe for brightness and volume, pinch to fill the screen. MP4, MKV, WEBM, AVI, MOV, WMV, FLV, MPG, RMVB and more
- **Music**: a small player card at the bottom of the screen that you can send to the background, with a media notification and lock screen controls. The other songs of the folder play next. MP3, FLAC, M4A, OGG, OPUS, WAV, WMA, APE, AC3, DTS and more
- Plays straight from FTP, SFTP, SMB, WebDAV and the cloud with a large buffer, so a slow network doesn't interrupt playback
- Formats the phone can't decode itself are converted on the fly
- In Settings you choose for photos, videos and music separately: Pliko's own viewer or another app

**Convert files**
- Images: JPG, PNG, WEBP, HEIC, AVIF, GIF and BMP to JPG, PNG, WEBP, BMP, HEIC, or several images into one PDF
- Audio: to MP3, M4A, WAV, FLAC and OPUS
- Video from any common format (MP4, MKV, MOV, WEBM, AVI, FLV, WMV, MPG, OGV and more) to MP4 (H.264 or H.265), MKV, MOV, WEBM, AVI, 3GP, FLV, WMV, MPG, OGV, GIF or sound only
- Word, Excel and PowerPoint to PDF; PDF to Word (editable text), PowerPoint (a slide per page) or images; text files to PDF

**Archives**
- Open and extract ZIP, 7z, RAR, TAR, GZ and ISO, password-protected ones too, right inside Pliko
- Create ZIP, 7z, TAR, GZ and ISO archives
- Change ZIP, 7z and TAR archives in place: add, edit, rename, move and delete files without unpacking them
- Every operation has an animated progress bar. **In background** hides the dialog so you can keep browsing, with progress on a small bar and in a notification

**Network and cloud**
- FTP, SFTP, SMB and WebDAV servers, with discovery of servers on your local network
- Dropbox, Google Drive, OneDrive and ownCloud/Nextcloud
- Stream videos and music straight from a server or the cloud
- Automatic folder sync

**Access from your computer**
- **Web Access**: browse, download (several files or a whole folder as ZIP), upload and edit your phone's files in a browser on your computer. Deleted files go to the phone's trash. It switches itself off after 2 hours of inactivity
- **Phone as a network drive** over WebDAV or FTP, with your own password
- Quick settings tiles for Web Access and the network drive

**Tools**
- Storage analysis: what takes the most space, duplicate finder
- USB drives and SD cards: detection, safe eject and formatting
- The whole `Android` folder (data, obb, media), editable with Shizuku or root
- Browse system folders, and edit them on a rooted phone
- Light, dark or system theme, accent color and several animation styles
- Layout adapted to landscape and tablets
- Automatic updates with a "What's new" screen; an optional GitHub token avoids error 403 on busy networks; silent updates in the background through Shizuku
- Settings in sections, with a search over every option

<p align="center">
  <img src="docs/screenshots/24-archive-browse.png" width="200" alt="Browsing an archive">
  <img src="docs/screenshots/25-network-drive.png" width="200" alt="Phone as a network drive">
  <img src="docs/screenshots/32-analysis.png" width="200" alt="Storage analysis">
  <img src="docs/screenshots/15-drag-drop.png" width="200" alt="Dragging files">
</p>

<p align="center">
  <img src="docs/screenshots/17-drop-choice.png" width="200" alt="Move or copy">
  <img src="docs/screenshots/16-background.png" width="200" alt="Working in the background">
</p>

## Good to know

- **Cloud**: to sign in to Dropbox, Google Drive or OneDrive, enter the key of your own app from that provider's developer console on the Cloud screen. ownCloud and Nextcloud work right away.
- **Shizuku**: to access the `Android` folder (data, obb) without root you need the [Shizuku](https://shizuku.rikka.app/) app. Turn it on with the switch in Settings and Pliko will ask Shizuku for permission.
- **Root**: editing system files requires a rooted phone. After enabling root in Settings, approve the request in your root manager. Without root, system folders are read-only.
- **Phone as an SMB drive** isn't possible without root, so Pliko shares storage over WebDAV and FTP instead. Windows Explorer supports WebDAV.

## Privacy

Pliko doesn't collect any data and doesn't send it anywhere. It only connects to the servers and clouds you add yourself, and to GitHub to check for updates.

---

<sub>Website: [novicek000.github.io/Pliko](https://novicek000.github.io/Pliko/) · For developers: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) · Changelog: [docs/changelog](docs/changelog/)</sub>
