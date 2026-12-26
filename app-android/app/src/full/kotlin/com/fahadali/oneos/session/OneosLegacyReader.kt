package com.fahadali.oneos.session

import com.fahadali.oneos.core.model.OneiosHostDevices
import com.fahadali.oneos.core.root.RootShell
import java.util.Base64

/** The only privileged part of package migration. No writes, directory walks or caller-supplied file names. */
internal object OneosLegacyReader {
    const val LEGACY = "com.fahadali.oneos"
    const val TARGET = "com.akshaynexus.oneios"

    // The app's own data directory and both UIDs come from Android for the calling user.
    fun trustedDirectory(targetDir: String, legacyDir: String): Boolean {
        val parent = targetDir.substringBeforeLast('/')
        return (parent.matches(Regex("/data/user/[0-9]+")) || parent == "/data/data") &&
            targetDir == "$parent/$TARGET" && legacyDir == "$parent/$LEGACY"
    }

    private val inputs = buildMap {
        for (name in OneosLegacyData.preferences) put("shared_prefs/$name.xml", 512 * 1024)
        put("files/" + OneiosHostDevices.STAGED_NAME, OneiosHostDevices.MAX_BYTES)
        put("files/" + OneiosHostDevices.STAGED_AGE_NAME, 32)
    }

    /** Pin each directory and the opened file. Compare lstat with the open descriptor before streaming any bytes. */
    fun command(directory: String, uid: Int): String {
        require(trustedDirectory(directory.substringBeforeLast('/') + "/$TARGET", directory) && uid > 0)
        return $$"""
            PATH=/system/bin
            export PATH
            [ "$(id -u)" = 0 ] || exit 1
            base='$$directory'
            owner=$$uid
            enter() {
                [ ! -L "$1" ] && [ -d "$1" ] && [ -r "$1" ] && [ -x "$1" ] &&
                    cd -P "$1" && [ "$(pwd -P)" = "$1" ] && [ "$(stat -c %u .)" = "$owner" ] || exit 1
            }
            enter "$base"
            read_one() (
                dir="$base/$1"
                file="$2"
                [ ! -L "$dir" ] || exit 1
                if [ ! -e "$dir" ]; then echo missing; exit 0; fi
                enter "$dir"
                [ ! -L "$file" ] || exit 1
                if [ "$1" = shared_prefs ]; then
                    [ ! -L "$file.bak" ] && [ ! -e "$file.bak" ] || exit 1
                fi
                if [ ! -e "$file" ]; then echo missing; exit 0; fi
                [ -f "$file" ] || exit 1
                fmt='%u:%h:%d:%i:%f:%s:%Y:%Z'
                before=$(stat -c "$fmt" "$file") || exit 1
                case "$before" in "$owner:1:"*) ;; *) exit 1 ;; esac
                exec 3< "$file" || exit 1
                fd=/proc/self/fd/3
                [ "$(readlink "$fd")" = "$dir/$file" ] && [ -f "$fd" ] &&
                    [ "$(stat -Lc "$fmt" "$fd")" = "$before" ] || exit 1
                size=$(stat -Lc %s "$fd") || exit 1
                [ "$size" -gt 0 ] && [ "$size" -le "$3" ] || exit 1
                printf '%s ' "$size"
                head -c "$size" <&3 | base64 | tr -d '\n'
                echo
                [ "$(stat -Lc "$fmt" "$fd")" = "$before" ] && [ "$(stat -c "$fmt" "$file")" = "$before" ] || exit 1
            )
        """.trimIndent() + "\n" + inputs.entries.joinToString("\n") { (path, limit) ->
            "read_one " + path.replace('/', ' ') + " $limit || exit 1"
        } + "\necho complete"
    }

    fun read(shell: RootShell): Map<String, ByteArray> {
        val lines = mutableListOf<String>()
        val end = shell.run(null, { if (lines.size <= inputs.size + 1) lines.add(it) }, { 5_000 }, 15_000)
        check(end.exitCode == 0 && end.error == null && lines.size == inputs.size + 1 && lines.last() == "complete")
        return buildMap {
            inputs.entries.forEachIndexed { index, (path, limit) ->
                val line = lines[index]
                if (line == "missing") return@forEachIndexed
                val size = line.substringBefore(' ').toInt()
                check(size in 1..limit && line.length <= limit * 4 / 3 + 16)
                val bytes = Base64.getDecoder().decode(line.substringAfter(' '))
                check(bytes.size == size)
                put(path, bytes)
            }
        }
    }
}
