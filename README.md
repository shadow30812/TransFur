<img src="desktop/src/main/resources/transfur.png" alt="Sleeping fox with an arrow in its tail" width="104">

# TransFur

Copy files and folders between Android and Linux over a local connection. The phone can send files or pick up files the PC has shared. Neither side needs an online account.

**Version 1.0** supports Android 10 or newer and x86-64 Linux. Download the [signed release](https://github.com/shadow30812/TransFur/releases/tag/v1.0). Make the AppImage executable and open it, or extract the portable archive and launch TransFur. The Flatpak needs the Freedesktop 26.08 runtime. Use the AppImage or archive for NetworkManager and Bluetooth integration.

The signed Android package `app.transfur.release` installs alongside development builds. Pair it separately. Export and verify your files before removing an older installation. Uninstalling erases its private inbox, Sync folder and unfinished transfers.

Run these checks from the folder containing all four packages and both checksum files. Use the public key from a trusted checkout.

```sh
openssl pkeyutl -verify -rawin -pubin -inkey /path/to/TransFur/packaging/release.pub -in SHA256SUMS -sigfile SHA256SUMS.sig
sha256sum -c SHA256SUMS
```

## In-app help and tray shortcuts

In version 1.0.1, choose **Help** beside the Android app title or in the Linux sidebar. On Linux you can also press **F1**. Both apps include the same offline guide. Search by task, button label or port number. Try “manual pairing” to connect without a camera or “49496” for PC-initiated transfers.

Right-click the fox in a supported Linux system tray to open TransFur, share files, open the inbox, pause or resume, pair a phone, read Help or quit. The pause command reflects the current desktop transfer state.

## Connect

### PC connects (no inbound Linux firewall rule)

Install the updated app on both devices. The PC starts the TCP connection. The phone still verifies the PC certificate before sending any pairing or file data.

1. On the same private network, open **Devices → Show phone addresses** on Android. In Linux TransFur, choose **PC connects** and enter the phone address for that network.
2. Choose **Connect and pair**. On Android, choose **Scan PC code** and scan the new code. For an existing pairing, choose **Connect** on Linux and **Connection method → PC connects to this phone** on Android.
3. Send or receive files as usual. Linux retries the selected phone address while this mode is on. Android listens on TCP 49496 only while waiting for a request. The network must allow the PC to reach the phone.
4. To stop retries, select **PC connects → Turn off**. Switch Android back to Wi-Fi under **Connection method**. If addresses change, update the phone address on Linux and the PC address under **Enter pairing details** on Android.

### Wi-Fi Direct

On Android, use **Devices → Connection method → Create a Wi-Fi Direct group**. If group creation fails, turn off the personal hotspot and leave Wi-Fi on. Switching Wi-Fi networks may interrupt internet access.

On Linux, choose **Wi-Fi Direct**, select the group and enter the password shown on Android. Leave the phone address blank. TransFur creates a temporary connection through NetworkManager (`nmcli`) and reads the phone address from the network. If detection fails, enter the address shown on Android and try again.

Creating a group selects **PC connects** automatically. Scan the PC code the first time you pair. If you already paired, you can start a transfer as soon as Linux joins the group. Without NetworkManager, join in system Wi-Fi settings and use **PC connects** above.

Choose **Leave group** on Linux to remove the temporary profile and try to reconnect to the previous network. On Android, choose **Wi-Fi Direct · details or disconnect**, then **End group**. If Android kills the process, the group can outlive the app.

### Phone connects to Linux

1. Put both devices on the same private IPv4 network. A phone hotspot, Ethernet to the same router or USB tethering also works when the devices can reach each other.
2. Open TransFur on Linux. If prompted, select the address on that network. Permit inbound TCP 49494 only on the trusted interface. Guest networks may block connections between devices.
3. Choose **Pair phone**. On Android, open **Devices → Scan PC code**. The code expires after two minutes, after one use or when you close the dialog. Keep it private.
4. If the address changes, use **Find paired PC** or enter the new local IP under **Enter pairing details**. Initial manual pairing needs the full string in the desktop dialog. Discovery uses mDNS. The app verifies the saved certificate before sending a credential.
5. To revoke a phone, use **Devices and clipboard → Paired phones** on Linux. Revocation interrupts active connections. Other paired phones can resume.

For Bluetooth, pair in the system settings first. Enable **Accept paired Bluetooth connections** on Linux and select the paired computer under **Connection method** on Android. The optional Linux bridge needs BlueZ, Python 3, dbus-python and PyGObject. It carries the same TLS connection over RFCOMM. If no LAN is available, start Linux in loopback mode and choose Bluetooth on the phone before scanning.

## Transfer and recover

- **Phone to PC.** Choose **Send files** or **Send folder**, or share from another Android app. Approve the incoming file on Linux. **Open inbox** opens `~/.transfur/Inbox`.
- **PC to phone.** Drop files or folders into the desktop window. Every paired phone can read the displayed files until you stop sharing or exit. On Android, choose **Receive from PC**, select files, then confirm.
- **Destination copies.** Under **Files → Where to save received files**, pick a writable folder for additional verified copies. Copies use the file name without parent folders. Providers may rename duplicates or leave partial copies if interrupted. Incoming Android files stay in the app's private inbox. Export the files you want to keep outside the app. Android removes private files, sync data and recovery records if you uninstall or clear storage.
- **Pause and resume.** Use Pause on either side. If you paused the PC, enable Resume there first. Use Resume on the phone to restart its saved queue. Network interruptions trigger bounded retries. After a PC restart, share the same source paths again.
- **Conflicts.** Keep both copies, skip, or explicitly back up and replace. The last option moves the old file to a sibling named `Previous-…` after the new content passes verification. An identical file needs no second copy.
- **Folder sync.** Under **Sync rules**, select both directions or one direction, a relative subfolder and optional suffixes to ignore. **Preview changes** lists up to 100 changes before you confirm. The PC must enable its dedicated Sync folder. Add files to Sync on Android, then compare the two folders. Sync copies missing items both ways and leaves conflicting contents alone. Deleting on one side can cause a file to return from the other side. Automatic sync is off by default and runs while the app is visible.
- **Clipboard.** Share a text snapshot explicitly. The receiving user decides whether to copy it. Clear any shared desktop text when finished.
- **Performance.** Run the Android connection test, adjust parallel files or set a per-connection speed limit on Linux. Bluetooth uses one file at a time. The test shows encrypted network throughput and separate local write, read with SHA-256 and AES-GCM measurements. Desktop history reports actual transfer rates.

### Browse a phone folder

Choose **Let PC browse a folder** on Android and select a folder in the system picker. Linux can request items from that one list for two minutes. Confirm the selection on Android. No device can delete files through the browser. For large collections, select subfolders of up to 10,000 entries.

### Scheduled backups

Choose **Schedule folder backup** for each source folder, such as Camera. Android checks roughly every six hours while charging on unmetered Wi-Fi, subject to system scheduling. The PC certificate is pinned. An unmetered network can still be public. Scheduled jobs use the exclusion suffixes saved when you enrol the folder.

Enable **Folder sync** on Linux. For unattended receipt, also enable **Accept new files in Sync/Backups** for this session. This allows any paired phone to add files there. Each backup must fit within half the available space for automatic acceptance. Other files require approval. All paired phones can read the shared Sync folder.

The PC stores versions under `Sync/Backups`, grouped by folder, content hash and file name. Monitor space as versions accumulate. Manage backups on Android to see the last run or cancel a schedule. Regular sync skips pulling the backup archive.

## What survives an interruption

TransFur checks a SHA-256 manifest for the source and saves incoming data in hidden partial files. It verifies each 4 MiB block, flushes the file and only then acknowledges progress. Up to four blocks can be in flight. On retry the receiver hashes saved ranges and requests missing or damaged blocks. An interrupted block may travel again. A different source manifest starts a separate partial file.

The receiver checks the whole file before publication. On Linux the inbox needs a filesystem with hard-link support. Android serializes no-replace moves inside private storage. Both clients skip symlinks and reject unsafe paths. Keep the inbox and private state under your own control.

The protocol currently accepts up to 4 TiB per file and 100,000 entries per sync manifest. File and folder transfers retain empty directories. Sync tracks files only. Ownership and permissions do not transfer. Android stages outgoing documents in private storage, so allow room for a local copy. Exports need additional space. A temporary Android Share grant can expire before staging finishes. Reselect the original document if necessary.

## Build from source

From the repository root, run one command after editing the code. You can build uncommitted changes.

```sh
./rebuild.sh          # Android APK, AppImage, Flatpak and portable Linux archive
./rebuild.sh android  # Debug APK only
./rebuild.sh linux    # All three Linux packages
```

Each run prints its output folder under `build/local-tests/`. Folder names include the Git revision, local time and a unique suffix. The `dirty` marker means the working tree had changes. Each folder contains a README, the licence and SHA-256 checksums. Run `sha256sum -c SHA256SUMS` inside that folder to check the files again.

The script runs shared tests and the checks for your chosen platforms. Linux builds include the large-file test, which needs 6 GiB free in the temporary directory. Android builds run lint, build the test APK and verify the app signature. Run emulator tests separately using the instructions below. Rebuilding never publishes the app.

### GNOME launcher

To add TransFur to your application menu, install the launcher once with `bash packaging/launcher.sh install BUILD_DIRECTORY`. Replace `BUILD_DIRECTORY` with the folder printed by a successful Linux or full rebuild. This step requires `desktop-file-utils`.

Future full and Linux rebuilds from this checkout update the launcher’s private AppImage copy after verification. Android-only builds leave it alone. If TransFur is running, quit and reopen it to use the update. You can remove old build folders without breaking the launcher.

To opt in to GNOME startup or Nautilus integration, run `bash packaging/gnome.sh autostart` or `bash packaging/gnome.sh nautilus` after installing the launcher. Nautilus exposes **Scripts → Send with TransFur**. The command `TransFur --send FILE...` also queues a local selection. Open the desktop app to approve sharing. On desktops with a tray, closing the window leaves the receiver running. Quit from the tray menu.

On Android, add TransFur through the Quick Settings editor. Notifications provide Pause and Resume. Use **Devices → Background transfer settings** if Realme limits activity with the screen locked.

### Build tools

The script checks your environment variables first. It also recognises a local tool directory at `~/.local/share/transfur-build/` or `$TRANSFUR_TOOLS`. The directory layout is `jdk/`, `sdk/`, `appimagetool` and `type2-runtime`. The Gradle wrapper downloads Gradle and dependencies on first use if needed.

Use a JDK 17 with `JAVA_HOME` set. The Android build needs SDK platform 35 and build tools 35.0.0. Set `ANDROID_HOME` to the SDK directory. Android 10 or newer is required.

```sh
./gradlew -PdesktopOnly :core:test :desktop:test :desktop:run
./gradlew :android:assembleDebug :android:assembleDebugAndroidTest :android:lintDebug
```

The debug APK is in `android/build/outputs/apk/debug/`. For a portable Linux archive run `bash packaging/linux.sh`. The bundle includes a Java runtime and uses the host display libraries. Set `TRANSFUR_THEME=dark` or `light` to override GNOME's colour preference.

Run `bash packaging/formats.sh appimage` with `APPIMAGETOOL` and `APPIMAGE_RUNTIME` set to verified local executables. Run `bash packaging/formats.sh flatpak` with the matching Freedesktop Platform installed. Set `FLATPAK_BRANCH` if needed. Flatpak limits share selection to Documents and Downloads and may lack the Bluetooth helper dependencies. Outputs go to `desktop/build/distributions/`.

## Tests

```sh
./gradlew :core:test :desktop:test :desktop:installDist :android:assembleDebug :android:assembleDebugAndroidTest :android:lintDebug
./gradlew -PdesktopOnly :desktop:largeTransferTest
bash packaging/test-emulator.sh emulator-5580
```

The large-file test needs 6 GiB free in the temporary directory. Use only a disposable emulator for the last command. It installs debug packages, grants notification permission and runs a temporary loopback fixture. Set the serial to match the emulator. The tests use generated files and temporary directories. They check process termination between flush and acknowledgement, corrupt data, conflicts, traversal, revoked credentials, parallel downloads and encrypted round trips.

Hardware behaviour varies. Test with disposable copies before relying on unattended backups. A process kill and a simulated full disk do not reproduce every power failure.

Maintainers can run `bash packaging/release.sh` from a clean checkout after testing. Signing needs the private Android PKCS12 keystore, its password file and the Ed25519 release key in the owner-only signing directory. The script checks signatures and hashes locally. It does not publish. Never commit the private keys.

## Licence

[MIT](LICENSE). Third-party components retain their own licences.
