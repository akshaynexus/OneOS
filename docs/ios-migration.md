# Moving from OneOS to OneiOS

Android installs **OneiOS** (`com.akshaynexus.oneios`) alongside **OneOS** (`com.fahadali.oneos`).
Finish any setup or running session, close OneOS and open OneiOS in the same Android user or work
profile. Complete onboarding in OneiOS. If it finds a trusted OneOS installation, the launcher
offers an import. No phone check starts an import on its own.

- **Copy and keep OneOS** is selected by default. Tap **Continue** to copy supported settings
  and offline device information. Both apps stay installed.
- **Move and review removing OneOS** makes the same verified copy. Review what will be lost
  before tapping **Review uninstall**. Android asks for your confirmation or opens OneOS app
  details if the uninstall screen is unavailable. **Keep OneOS** or cancel in Android to keep
  both apps and the copy. You can retry from the review after cancelling in Android.
- **Skip** records a decision on this installation without reading OneOS private files. Daily
  usage sharing stays off unless you already chose otherwise in OneiOS. To decide later, use
  **Back** instead. The launcher asks again the next time it opens.

OneiOS needs its own root grant to import. If root was denied, allow OneiOS in your root manager
and tap **Try again**. No approval to remove an app survives process death. After an import, check
the selected engine, runtime and installed system on the iOS page before switching. Reopen Home
to see an imported interface style. Avoid running setup, a switch or cleanup in both apps at once.

## What stays on the phone

- Both apps use the existing `/data/local/tmp/oneios` stage. The downloaded runtime, iOS image,
  hosted Data volume, native `ikernel-root` and `ikernel-macos-root`, backups, kernel caches,
  build files and `config/xnuhost.conf` stay in place. The Android and Gunyah stages also stay
  in place. Changes to shared files made in either app remain visible to both.
- OneiOS imports the saved iKernel or Hosted XNU response, Gunyah picker choice, validated runtime
  and image staging records, and the offline device table belonging to that runtime. A record
  describes a previous install. The root status check still determines what is present.
- Local choices include interface style, carousel family, download source and mirror, verbose boot,
  Google apps, media chip, Samsung IMS and the guest enterprise-service stub. Android ROM controls
  require a separate opt-in in OneiOS. Usage and reporting opt-outs carry over. The daily usage
  check-in waits while an import is pending unless you chose a usage setting in OneiOS.
- OneiOS settings take precedence. Either engine picker can supersede the old choice. The import
  never queues an install, changes the runtime configuration or grants a safety acknowledgement.

**Uninstalling OneOS deletes its private data.** Keep OneOS until you have saved anything you need.
The import excludes credentials, private identifiers, report history, logs, pending jobs, update
state, test codes, private Android downloads, partial downloads and caches. OneiOS asks separately
for sharing permissions and file access. Files picked outside either app stay where you saved them.
The runtime downloader removes its temporary archive after staging. Picked iOS images stream into
the shared stage. Neither path needs a second copy of the installed system.

## Trust and retries

Only the full edition offers this import. It checks the exact installed packages, the same unlocked
Android user, distinct app UIDs, matching nonempty sets of current APK signers and sibling Android
data directories. A differently signed build cannot import private settings. The shared stage is
still available through the usual root checks. There is no cross-user search or fallback to user 0.

After **Continue**, a read-only root command streams only named preference XML files and the
staged runtime's `oneios-devices-runtime.json` and `oneios-devices-runtime.age`. It checks ownership,
directory and file identities, file type, link count and sizes. It refuses symlinks, in-progress
preference backups, incomplete output and files that changed while being read. OneiOS rechecks
the source package before and after reading and after writing. Only supported fields are written
under the OneiOS UID. Migration never logs preference values or shell output.

OneiOS checks persisted preferences and files before creating `no_backup/oneos-import-v1`.
A retry fills missing entries without replacing local files. Skip uses a separate
`no_backup/oneos-import-skipped-v1` marker. Failed, empty or conflicting imports never offer
uninstall. OneiOS checks the package identity again when you request the Android confirmation.
If the old app was interrupted while saving settings, open it once to finish recovery, close it
and retry in OneiOS.

## Validation

From `app-android/` run `./gradlew :app:testFullDebugUnitTest --tests '*OneosMigrationTest'`.
The host suite exercises the reader in an unprivileged shell with synthetic data, including
identity checks, filtering, conflicts, link rejection, denied reads, retries and the conditions
for offering removal. No phone was booted. Android PackageManager, root prompts, SELinux,
preference persistence, rotation, uninstall and cancellation still need device validation.
