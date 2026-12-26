# iOS updates and the selected engine

The Systems badge, iOS checklist and automatic update queue use the same engine as Switch.
The installed iOS versions are shown separately. Updating iKernel to iOS 27.3 (`24C69`)
leaves the Hosted XNU image and any pending kernel build in place. With iKernel selected,
neither creates an update prompt, kernel build or activation. App and runtime updates still appear.

Selecting **Hosted XNU** restores its image and kernel checks. If its image was removed,
make or import one before switching. An explicit `engine=xnu` remains selected even after
the app loses its preferences. The optional `engine-explicit 1` status line records an engine
setting in the staged configuration.

For iKernel, initial preparation still needs an image. Once the verified runtime tool identifies
an installed native `24B156` or `24C69` root, [removing the inactive image](ios-storage.md)
does not require another import. Native `24B156` remains eligible for the 27.3 upgrade.
Switch still requires a successful preflight. If an older switch script requires a missing
hosted image, update the runtime and check again.

## Verification

From `app-android`, run `./gradlew :core:model:test :core:root:testDebugUnitTest`.
Host tests use a temporary stage and a stand-in switch script. No phone was booted.
On a phone, stage the matching runtime and app, then check for `engine ikernel 1 1`,
`native 24C69` and `ready 1` in status with the hosted image retained or absent.
The iOS page should offer Switch without a hosted update.
