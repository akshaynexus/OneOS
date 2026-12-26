package com.fahadali.oneos.session

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import com.fahadali.oneos.core.model.OneiosHostDevices
import com.fahadali.oneos.core.root.RootShell
import com.fahadali.oneos.session.OneosLegacyData.Companion.GUNYAH
import com.fahadali.oneos.session.OneosLegacyData.Companion.IKERNEL
import com.fahadali.oneos.session.OneosLegacyReader.LEGACY
import com.fahadali.oneos.session.OneosLegacyReader.TARGET
import com.fahadali.oneos.ui.BeforeYouStart
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.concurrent.FutureTask

/** Full edition only. Called on the existing check workers after root has already answered successfully. */
internal object OneosMigration {
    internal data class Source(val directory: String, val uid: Int, val installed: Long, val updated: Long)
    // Written in the same edit as a picker. A process death between the two files must not turn our first
    // write into evidence that the user superseded the second one.
    internal const val IMPORTED_CHOICE = "oneos_imported_choice_v1"

    internal fun <U, S> sameOwner(user: U, legacyUser: U, signers: Set<S>, legacySigners: Set<S>) =
        user == legacyUser && signers.isNotEmpty() && signers == legacySigners

    @Suppress("DEPRECATION")
    private fun source(app: Context): Source? {
        if (app.packageName != TARGET || app.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return null
        val pm = app.packageManager
        val old = pm.getPackageInfo(LEGACY, PackageManager.GET_SIGNING_CERTIFICATES)
        val info = old.applicationInfo ?: return null
        if (info.flags and ApplicationInfo.FLAG_INSTALLED == 0 || info.packageName != LEGACY || old.sharedUserId != null ||
            !Process.isApplicationUid(info.uid) || info.uid == Process.myUid() ||
            !OneosLegacyReader.trustedDirectory(app.dataDir.absolutePath, info.dataDir)) return null
        val mine = pm.getPackageInfo(TARGET, PackageManager.GET_SIGNING_CERTIFICATES)
        val trusted = sameOwner(
            Process.myUserHandle(), UserHandle.getUserHandleForUid(info.uid),
            mine.signingInfo?.apkContentsSigners?.toSet().orEmpty(), old.signingInfo?.apkContentsSigners?.toSet().orEmpty(),
        )
        if (!trusted) return null
        return Source(info.dataDir, info.uid, old.firstInstallTime, old.lastUpdateTime)
    }

    private fun marker(app: Context) = File(app.noBackupFilesDir, "oneos-import-v1").toPath()

    /** The launch check-in normally runs before onboarding, before an old usage opt-out can be read. */
    fun deferUsage(app: Context): Boolean = try {
        !Files.isRegularFile(marker(app), NOFOLLOW_LINKS) &&
            !app.getSharedPreferences("oneos_usage", Context.MODE_PRIVATE).contains("enabled") && source(app) != null
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        true
    }

    @Synchronized
    fun afterRootGranted(app: Context, idle: () -> Boolean = { true }) {
        try {
            if (!BeforeYouStart.isAcknowledged(app) || Looper.myLooper() == Looper.getMainLooper()) return
            migrate(
                marker(app), { source(app)?.takeIf { idle() } },
                { OneosLegacyReader.read(RootShell(OneosLegacyReader.command(it.directory, it.uid))) },
                { apply(app, it) },
            )
        } catch (_: Exception) {
            // Neither private data nor root's error text belongs in logs. The next successful check retries.
        }
    }

    internal fun migrate(
        marker: Path,
        source: () -> Source?,
        read: (Source) -> Map<String, ByteArray>,
        writeAndVerify: (OneosLegacyData) -> Unit,
    ) {
        if (Files.exists(marker, NOFOLLOW_LINKS)) return
        val old = source() ?: return
        val snapshot = read(old)
        if (snapshot.isEmpty() || source() != old) return
        val data = OneosLegacyData(snapshot)
        if (data.settings.values.all { it.isEmpty() }) return
        writeAndVerify(data)
        Files.createFile(marker)
    }

    internal fun additions(
        data: OneosLegacyData,
        existing: Map<String, Map<String, *>>,
    ): Map<String, Map<String, Any>> {
        // A new decision in either picker takes precedence over both parts of the legacy engine choice.
        val picked = listOf(IKERNEL, GUNYAH).any { name ->
            val current = existing[name].orEmpty()
            val choice = current["choice"]
            "choice" in current && (choice != current[IMPORTED_CHOICE] || choice != data.settings[name]?.get("choice"))
        } || existing[IKERNEL]?.keys?.any { it == "pending_ikernel" || it == "pending_latest" } == true
        return data.settings.mapValues { (name, entries) ->
            if (picked && (name == IKERNEL || name == GUNYAH)) emptyMap()
            else entries.filterKeys { existing[name]?.containsKey(it) != true }
        }.filterValues { it.isNotEmpty() }
    }

    @SuppressLint("ApplySharedPref")
    private fun apply(app: Context, data: OneosLegacyData) {
        val dir = File(app.dataDir, "shared_prefs").toPath()
        require(!Files.isSymbolicLink(dir))
        val prefs = OneosLegacyData.preferences.associateWith { name ->
            require(!Files.isSymbolicLink(dir.resolve("$name.xml")) && !Files.isSymbolicLink(dir.resolve("$name.xml.bak")))
            app.getSharedPreferences(name, Context.MODE_PRIVATE).also { it.all } // load off the UI thread
        }
        // Serialize the final missing-key check and in-memory edits with the pickers on the main thread.
        val merge = FutureTask {
            val changes = additions(data, prefs.mapValues { it.value.all })
            for ((name, entries) in changes) {
                val editor = prefs.getValue(name).edit()
                for ((key, value) in entries) when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                }
                if (name == IKERNEL || name == GUNYAH) editor.putString(IMPORTED_CHOICE, entries.getValue("choice") as String)
                editor.apply()
            }
            changes
        }
        check(Handler(Looper.getMainLooper()).post(merge))
        val changed = merge.get()

        for ((name, entries) in data.settings) {
            val pref = prefs.getValue(name)
            val current = pref.all
            check(changed[name].orEmpty().keys.all { it in current })
            val expected = entries.filter { (key, value) -> current[key] == value }
            if (expected.isEmpty()) continue
            // Wait for queued applies, then check durable contents. Android updates its memory cache even on IO failure.
            check(pref.edit().commit())
            check(Files.notExists(dir.resolve("$name.xml.bak"), NOFOLLOW_LINKS))
            val disk = OneosLegacyData.parse(name, regularBytes(dir.resolve("$name.xml")))
            check(expected.all { (key, value) -> disk[key] == value })
        }
        val runtime = data.settings["oneios"]?.get("runtime")
        if (runtime != null && prefs.getValue("oneios").all["runtime"] == runtime) {
            installFiles(app.filesDir.toPath(), data.runtimeFiles)
        }
    }

    private fun regularBytes(file: Path): ByteArray {
        check(Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) <= OneiosHostDevices.MAX_BYTES)
        return Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readBytes() }
    }

    /** Never overwrite an existing file. A matching first file from an interrupted pair can be reused. */
    internal fun installFiles(dir: Path, files: Map<String, ByteArray>) {
        if (files.isEmpty()) return
        require(files.keys == setOf(OneiosHostDevices.STAGED_NAME, OneiosHostDevices.STAGED_AGE_NAME))
        require(!Files.isSymbolicLink(dir))
        val targets = files.mapKeys { dir.resolve(it.key) }
        for ((path, bytes) in targets) {
            if (Files.exists(path, NOFOLLOW_LINKS) && !regularBytes(path).contentEquals(bytes)) return
        }
        for ((path, bytes) in targets) {
            if (!Files.exists(path, NOFOLLOW_LINKS)) {
                val temp = Files.createTempFile(dir, "oneos-import-", ".tmp")
                try {
                    temp.toFile().outputStream().use { it.write(bytes); it.fd.sync() }
                    Files.createLink(path, temp)
                } finally {
                    Files.deleteIfExists(temp)
                }
            }
            check(regularBytes(path).contentEquals(bytes))
        }
    }
}
