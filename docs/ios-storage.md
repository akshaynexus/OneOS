# Managing iOS storage

Return to Android, then open **iOS storage** from the iOS page or **Free up space**.
Both entry points read the current installation from root. The first measurement after a restart
can take a while because a native installation contains many small files.

Select the items you want to remove. Nothing starts selected. Tap **Review** to remeasure
your selection, read the list and confirm with **Free**. Cancel to keep everything.
The page refreshes after cleanup and reports the change in available space.

Sizes are allocated blocks on the phone. A sparse data volume can use much less space than
its capacity. A downloaded file may also be hard-linked into more than one installation.
Review counts the files you are keeping first, so the space that can be freed may be smaller
than the size originally shown. Other activity on the phone can affect the final free space.

## Which files to choose

| Selection | What it removes |
| --- | --- |
| Downloads and old build caches | Partial imports, cached image inputs and unfinished downloads. A canceled download will need to start over. |
| Old iOS builds and kernel caches | Replaced image and runtime directories left by staging, and cached kernel inputs for inactive builds. |
| Old replaced iOS copy | The previous native installation, including its copy of your data, and old firmware downloads. Check your apps and files in the new installation first. |
| Old kernel backup | The fallback used by **Restore kernel**. |
| Hosted XNU image | The hosted system and its staging records. You will need to make or import an image again to use Hosted XNU or repair from that image. |
| Unused Hosted XNU apps and data | Only the hosted writable volume at `data/data.img`. Hosted XNU starts fresh next time. |
| Unused iKernel iOS copy | The inactive native installation with its own apps and data. This loses the data in that copy. |
| Gunyah or macOS | The selected inactive guest and its own data. |

### Keeping native iOS and removing the hosted image

With **iKernel** selected and a verified native iOS 27.2.1 (`24B156`) or 27.3 (`24C69`)
installation, select only **Hosted XNU image**. The native root, disk, scratch files,
configuration, runtime, SAPD kit and hosted apps and data stay on the phone.
The hosted image and the earlier native copy are independent choices.

The image remains protected if the installed switch requires it, native preparation is
incomplete, a custom root is selected, or a legacy `xnuhost.conf` is inside the image.
The app checks the selected engine, build and readiness again after confirmation.
Root verifies the image identity, the installed runtime tools, the default native root
and its APFS disk before detaching `image/`, `image.conf`, `image.ids` and `image.sha256`.
If deletion stops after detaching the image, use **Old iOS builds and kernel caches** to finish.

Select iOS before removing a macOS installation. Both the storage picker and root reject
removing macOS while it is selected. If you select it again later, prepare macOS again first.

Cleanup is unavailable during a session, a build or a restore. Root also refuses a mounted
stage or unfinished native exchange. A missing native installation does not make an
orphaned Data tree safe to delete. Keep it for recovery.

## Changing native capacity

For a prepared native iOS installation select **Change how much space iOS can use**.
Automatic leaves 2 GiB available for Android. Custom takes a total in whole GiB within the
displayed range. Saving checks the available space again and verifies the returned limit.
The new reported capacity takes effect at the next start. This does not delete files, reserve
physical storage or resize the hosted data volume.

## Host verification

From `app-android/`, run the focused storage tests against temporary stages.

```sh
./gradlew :core:root:testDebugUnitTest --tests '*OneiosUsageTest' --tests '*OneiosStorageTest' \
  --tests '*OneiosScriptTest.storage*'
```

Host-tested only. No phone boot or removal on a real device was performed for this change.
