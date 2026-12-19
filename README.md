# TransFur

**Project plan · No application code yet**

TransFur will copy files in either direction between an Android phone and a Linux PC. You can pause a transfer on either device, lose the connection or restart both devices and still pick up where you left off.

## Proposed first release

The proposed setup uses a shared local network or a phone hotspot. The PC can use Ethernet. No internet connection, account or cloud storage is required. Bluetooth and transfers across the internet are outside the initial scope.

1. Launch the portable Linux app. It opens a local control page in the default browser and displays a pairing QR code.
2. Scan the code in the Android app. Confirm the matching device details on both screens. If scanning fails, enter the PC address and compare a verification code on both screens.
3. On either device, choose **Send**, select files or folders and review the total size. The receiver sees the sender, item list and required space, chooses a destination and taps **Accept**.
4. Both screens show the current file, overall progress and **Pause** or **Resume**. If the network drops, the app explains what happened and shows how much data is safe. Reconnecting makes Resume available. Paused jobs wait for a tap.

Start with one active transfer between two devices. Queue additional batches and preserve folder structure, including empty folders. Skip symbolic links and special files with a visible summary. Folder sync and remote filesystem browsing are out of scope.

## Proposed design

- **Linux.** Ship a self-contained Go executable for x86-64 and ARM64 with embedded browser assets. Avoid distribution-specific packages, root access and system services. Bind the control page to loopback only. Check the host, origin and session token for control requests. Closing the tab leaves the transfer running while the process stays open.
- **Android.** Target Android 10 and newer initially. Use Kotlin and the [system file picker](https://developer.android.com/training/data-storage/shared/documents-files). Retain access grants where available. Use [user-initiated transfer jobs](https://developer.android.com/develop/background-work/background-tasks/uidt) where supported and a compatible foreground service on older supported releases. Show progress in a notification. If Android stops the job, restore it from disk.
- **Connection.** The phone initiates an encrypted connection to the PC for both directions. Use a separate TLS listener on the selected local interface. The QR code contains the address, certificate fingerprint and a short-lived, single-use pairing secret. Bind manual verification to the handshake, limit failed attempts and require confirmation before sharing file details. Remember paired keys until revoked. Require receiver approval for each new batch.
- **Network troubleshooting.** Show the selected address and port. If a firewall or guest network blocks the connection, suggest allowing that port on the private network or switching to a hotspot. Never disable the firewall.
- **Storage.** Validate paths after normalization, reject absolute paths and parent traversal, and prevent symlink escapes. Check destination size limits and available space before accepting. On Android, stage incoming data in persistent app storage when the destination lacks reliable random writes. Budget for both copies during export. Keep staging until the exported file passes verification. A failed export can retry locally without another network transfer.

## What Resume guarantees

Suppose the phone receives 1.2 GiB of a 3 GiB video and Wi-Fi drops. The phone keeps the partial file. After reconnection, **Resume** asks the phone which bytes it has saved. The PC sends only missing data. The same rule applies when the PC receives a file.

For a manual pause, seal the bytes already sent as a shorter block before showing "Paused" when the link is available. The progress bar counts verified bytes saved on the receiver. Bytes still in transit may need to travel again. A lost acknowledgement must never cause a second copy or reset the progress bar to zero.

### How both devices recover

1. **Identify the transfer.** Save a random transfer ID, the paired device identity, direction, destination and file list on both devices. Give each file an ID, relative path, 64-bit length and SHA-256 digest. Compute these digests before sending so a changed source cannot silently produce a mixed file. Show this initial read as "Preparing".
2. **Save progress.** Stream one file at a time in blocks of up to 4 MiB. Check the offset, length and block digest before accepting a block. Persist the expected block digest and offset before writing to a private partial file. Flush the file to durable storage, then commit the verified range and digest in a local SQLite transaction. Only then acknowledge it. Bound memory use independently of file size.
3. **Pause safely.** Either device can pause. Stop scheduling blocks, finish saving any complete block and show the saved byte count. On timeout, app exit or reboot, keep the journal and partial file. Reopen interrupted jobs as "Waiting for device" or "Paused". Never expire them silently.
4. **Reconcile on Resume.** Authenticate the same peer even if its address changed. Check the source against its original digest and recheck stored ranges on the receiver. Recover any complete, verifiable block written just before a crash. Request only missing or damaged ranges. Acknowledge duplicate blocks without appending them.
5. **Finish once.** Verify the full length and SHA-256 before publishing the file. Use an atomic move that cannot replace an existing file where supported. Persist the final path and completion receipt. If either device crashes during this step, reconcile the destination against the pending record before retrying. Replay the receipt if the final acknowledgement went missing.

### When something goes wrong

| Situation | What the user sees |
| --- | --- |
| Storage fills up | Show space needed and keep saved ranges. Resume after freeing space. |
| Source disappears or access expires | Offer to locate the original or grant access again. Check its content before continuing. |
| Source changed | Keep the partial copy. Offer to restore the original source or start a separate transfer. |
| Destination name exists | Suggest a numbered name or let the user skip. Never overwrite silently. |
| A checksum fails | Retry the damaged range a limited number of times, then pause with an explanation. Never mark a failed file complete. |
| User wants to stop | Pause keeps progress. A separate **Discard partial data** action shows the space it will free and requires confirmation. |

The app always copies. It never deletes source files or completed files. Uninstalling the app, clearing its data or losing the storage device can destroy local recovery data.

## Delivery and acceptance tests

Each milestone ends with a test on real devices. These are proposed tests. No implementation or test results exist yet.

1. **Prove recovery first.** Transfer a file larger than 4 GiB each way. Pause mid-file, disconnect Wi-Fi mid-block and drop an acknowledgement after a successful write. Confirm the original and result have identical digests. Inspect requested ranges to prove that saved blocks stayed skipped.
2. **Test crash recovery.** Kill each process before and after a journal commit, during final publication and before the last receipt. Reboot both devices, change the network address and press Resume. Require one correct final file and no lost verified ranges.
3. **Exercise storage failures.** Fill the destination, revoke permission, modify the source and corrupt one saved block. Check each recovery prompt and confirm that only the corrupt block needs retransmission when the source is unchanged.
4. **Test the complete workflow.** Include zero-byte files, Unicode names, duplicate names and a long queue interrupted halfway through. Completed items must stay complete. Reject expired pairing attempts, unauthorized peers and paths that escape the selected destination.
5. **Check portability.** Run on clean Linux systems from different distribution families, including a musl-based system. Test on the oldest supported Android release and a current device. Record architectures, storage providers and network configurations that pass before claiming support.
