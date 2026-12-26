# Choosing platforms in OneiOS

Wherever OneiOS offers iOS, **Classic** and **New look** show both OneiOS and
OneMacOS. Tap a platform name above the cards or swipe between them. On the
Galaxy S24 Ultra (`SM-S928*`), tap the OneMacOS card to open macOS setup.
On other phones, **Not available** explains the device requirement without
starting a download. If a saved OneMacOS selection is unavailable or a OneOS
card is hidden, the app starts on iOS.

## Optional Android ROMs

Open **Settings › Platforms › Enable Android ROMs** to replace the two tabs
with the full carousel and add the Android catalogue, downloads, setup,
switching and guest management tools. This setting starts off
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
They cover platform labels and order, device eligibility, an empty catalogue,
saved and imported selections, opt-in and opt-out, and access to recovery and
app updates. Host-tested only.

On a phone, check that both tabs are visible with Android ROMs off. Tap
**OneMacOS**, swipe back to **OneiOS** and repeat in the other interface style.
Confirm that tapping the Mac card opens setup on a Galaxy S24 Ultra and shows
the device requirement on other phones.
The layouts and navigation have not been tested on a phone.
