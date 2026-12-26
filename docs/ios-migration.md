# Moving from OneOS to OneiOS

Android installs **OneiOS** (`com.akshaynexus.oneios`) alongside **OneOS** (`com.fahadali.oneos`).
Keep OneOS installed, close it, and open OneiOS in the same Android user or work profile.
Complete onboarding and grant OneiOS root access when the normal phone check asks.
An Android root grant belongs to the individual app. The old grant cannot transfer.

Open the iOS page and check the selected engine, installed runtime and iOS version. Check your
settings before switching. Reopen Home to see an imported interface style. If access was denied,
grant it in your root manager, then return to Home or use **Check again** on the iOS page.
The next successful check retries. You can keep OneOS installed. Avoid running setup, a switch
or cleanup from both apps at once.

## What stays on the phone

- Both packages use the existing `/data/local/tmp/oneios` stage. Its iOS image, hosted Data volume,
  iKernel root, runtime, backups and `config/xnuhost.conf` stay in place. The Android guest stage
  at `/data/local/tmp/oneos` also stays in place. Migration never moves, duplicates or deletes them.
  A change made to the shared stage from either app is visible to both.
- OneiOS imports the saved iKernel or Hosted XNU response, Gunyah picker choice, validated runtime
  and image staging records, and the offline device table belonging to that runtime. A record
  describes a previous install. The root status check still determines what is present.
- Local choices include interface style, carousel family, download source and mirror, verbose boot,
  Google apps, media chip, Samsung IMS and the guest enterprise-service stub. Usage and reporting
  opt-outs carry over. The launch usage check-in waits while a trusted import is pending unless
  you've already chosen a usage setting in OneiOS.
- New choices always take precedence. Either engine picker can supersede the old choice. Migration
  never queues an install, changes the runtime configuration or grants a safety acknowledgement.

The new app asks again for onboarding, safety decisions, sharing permissions and file-picker access.
Credentials, private identifiers, report history, logs, pending jobs, update state, test codes,
downloaded archives, partial downloads and caches remain with OneOS. Files you saved outside either
app remain where you put them. Keep the old app if you need any local-only files. Removing an app
through Android deletes its private data.

## Trust and retries

Only the full edition attempts this import. It checks the exact installed packages, the same unlocked
Android user, distinct app UIDs, matching nonempty sets of current APK signers and sibling Android
data directories. A differently signed build cannot import private settings. The existing shared
stage is still available through the usual root checks. There is no cross-user search or fallback
to user 0.

After a successful root check, a read-only command streams only named preference XML files and
the staged runtime's `oneios-devices-runtime.json` and `oneios-devices-runtime.age`. It checks
ownership, directory and file identities, file type, link count and sizes. It refuses symlinks,
in-progress preference backups, incomplete output and files that changed while being read.
The app rechecks the source identity and parses the snapshot in memory. Only supported fields
are written under OneiOS's own UID. Migration never logs preference values or shell output.

Existing files are preserved. The new app verifies persisted preferences and newly installed
files before creating its private `no_backup/oneos-import-v1` completion marker. If interrupted,
it fills remaining gaps on a later check. An unreadable or inconsistent source stays untouched.
If the old app was interrupted while saving settings, open it once to finish recovery, close it,
and retry in OneiOS.

## Validation

From `app-android/` run `./gradlew :app:testFullDebugUnitTest --tests '*OneosMigrationTest'`.
The host suite uses synthetic data and runs the reader through an unprivileged local shell.
It covers identity checks, filtering, conflicts, link rejection, denied reads and retry behavior.
No phone was booted. Android PackageManager, root-manager prompts, SELinux and actual Android
preference persistence still need device validation.
