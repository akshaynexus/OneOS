# Choosing platforms in OneiOS

Wherever OneiOS offers iOS, **Classic** and **New look** show both OneiOS and
OneMacOS. Swipe to change cards. On the Galaxy S24 Ultra (`SM-S928*`), tap
OneMacOS to open macOS setup. On other phones, **Not available** explains
the device requirement without starting a download. If a saved OneMacOS
selection is unavailable or a OneOS card is hidden, the app starts on iOS.

## Optional Android ROMs

Open **Settings › Platforms › Enable Android ROMs** to add the Android catalogue,
downloads, setup, switching and guest management tools. This setting starts off
on a new install and after [importing OneOS settings](ios-migration.md).
Only an explicit choice in OneiOS enables it.

Turn the switch off to hide those cards and tools again. Finish any running ROM
setup, switch or data operation first. Turning it off keeps your downloaded
images, installed Android guests, saved copies, apps and preferences. Turn it
back on to manage them. Opening an old Android setup notification or restoring
an old task cannot start a ROM operation while the setting is off.

**Settings › Free up space** and Android’s **Manage space** shortcut still open
[iOS storage](ios-storage.md). App updates, the way back to One UI and **Restore
One UI’s settings** after an interrupted switch remain available.

## Verification

From `app-android/`, run the focused JVM tests with
`./gradlew :app:testFullDebugUnitTest --tests '*SystemCatalogTest'`.
They cover device eligibility, an empty catalogue, saved and imported selections,
opt-in and opt-out, and access to recovery and app updates. Host-tested only.
The layouts and navigation have not been tested on a phone.
