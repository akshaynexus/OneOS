package com.fahadali.oneos.session

import com.fahadali.oneos.core.model.DownloadSources
import com.fahadali.oneos.core.model.Images
import com.fahadali.oneos.core.model.Json
import com.fahadali.oneos.core.model.OneiosHostDevices
import com.fahadali.oneos.core.model.OneiosIkernelPrompt
import com.fahadali.oneos.core.model.OneiosKind
import com.fahadali.oneos.core.model.OneiosManifests
import com.fahadali.oneos.core.model.OneiosStaged
import com.fahadali.oneos.core.model.OneiosSystem
import com.fahadali.oneos.core.model.SystemFamily
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import javax.xml.parsers.SAXParserFactory

/** Data the new package understands. Never install an old preference file or replay a pending action. */
internal class OneosLegacyData private constructor(
    snapshot: Map<String, ByteArray>,
    val settings: Map<String, Map<String, Any>>,
) {
    constructor(snapshot: Map<String, ByteArray>) : this(snapshot, preferences.mapNotNull { name ->
        val bytes = snapshot["shared_prefs/$name.xml"] ?: return@mapNotNull null
        name to parse(name, bytes)
    }.toMap())

    // Only the offline device table from a staged runtime, never the fetched cache or arbitrary JSON fields.
    val runtimeFiles: Map<String, ByteArray> = buildMap {
        if (settings["oneios"]?.get("runtime") == null) return@buildMap
        val name = OneiosHostDevices.STAGED_NAME
        val age = OneiosHostDevices.STAGED_AGE_NAME
        val json = snapshot["files/$name"]
        val time = snapshot["files/$age"]
        if (json == null && time == null) return@buildMap
        require(json != null && time != null)
        val at = time.decodeToString(throwOnInvalidSequence = true).trim().toLong()
        require(at >= 0)
        val rows = OneiosSystem.hostDevicesOf(json.decodeToString(throwOnInvalidSequence = true))
        require(!rows.isNullOrEmpty())
        val devices = rows.map { row ->
            mapOf(
                "name" to row.name, "models" to row.models, "socs" to row.socs, "takeover" to row.takeover,
                "tested" to row.tested, "note" to row.note, "images" to row.images,
            )
        }
        val data = Json.write(mapOf("devices" to devices)).toByteArray()
        require(data.size <= OneiosHostDevices.MAX_BYTES)
        put(name, data)
        put(age, at.toString().toByteArray())
    }

    companion object {
        // Skip never reads the old package. Keep the daily check-in off unless OneiOS already has a choice.
        fun skipped() = OneosLegacyData(emptyMap(), mapOf("oneos_usage" to mapOf("enabled" to false)))

        const val IKERNEL = "oneios_ikernel_prompt"
        const val GUNYAH = "oneios_gunyah"
        val preferences = listOf(
            IKERNEL, GUNYAH, "oneios", "oneos", "oneos_navigation", "download_source", "download_mirror",
            "oneos_usage", "oneios_reporting",
        )

        private fun supported(name: String, key: String, value: Any): Boolean = when (name) {
            IKERNEL -> key == "choice" && value is String && OneiosIkernelPrompt.Choice.parseOrNull(value)?.word == value
            GUNYAH -> key == "choice" && (value == "conf" || value == "gunyah")
            "oneios" -> {
                val record = (value as? String)?.takeIf { it.length <= 8192 }?.let(OneiosStaged::decode)
                record != null && record.kind.word == key && record.files in 1..OneiosManifests.MAX_FILES &&
                    record.bytes > 0 && (record.kind == OneiosKind.RUNTIME || record.kernelPath == null && record.kernels.isEmpty()) &&
                    record.kernelPath?.let(::kernelPath) != false && record.kernels.all { kernelPath(it.path) }
            }
            "oneos" -> when (key) {
                "ui_style" -> value == "classic" || value == "new"
                "hide_gms", "sec_ims", "edm_stub", "verbose_boot" -> value is Boolean
                else -> value is Boolean && key.startsWith("guest_feature|") && Images.ALL.any {
                    key == "guest_feature|" + it.id + "|google_apps" || key == "guest_feature|" + it.id + "|media_chip"
                }
            }
            "oneos_navigation" -> key == "last_card_family" && SystemFamily.entries.any { it.name == value }
            "download_source" -> key == "source" && value is String && DownloadSources.normalize(value) == value
            "download_mirror" -> key == "last" && value in listOf("sourceforge", "drive", "gofile")
            // Carry refusals forward. The new app needs its own consent for uploads.
            "oneos_usage" -> key == "enabled" && value == false
            "oneios_reporting" -> key in setOf("shareTelemetry", "shareUpgradeFailures", "offerPrivateZip") && value == false
            else -> false
        }

        private fun kernelPath(path: String) = path.startsWith("kernel/") && OneiosManifests.validPath(path)

        /** Read only direct map entries, with strict UTF-8 and no DTD, entities, external reads or nested maps. */
        fun parse(name: String, bytes: ByteArray): Map<String, Any> {
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            require("<!" !in text)
            val result = mutableMapOf<String, Any>()
            val handler = object : DefaultHandler() {
                private var depth = 0
                private var key = ""
                private var string: StringBuilder? = null
                private var inSet = false

                override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                    when (++depth) {
                        1 -> require(qName == "map")
                        2 -> {
                            key = requireNotNull(attributes.getValue("name"))
                            inSet = qName == "set"
                            when (qName) {
                                "string" -> string = StringBuilder()
                                "boolean" -> accept(requireNotNull(attributes.getValue("value")).toBooleanStrict())
                            }
                        }
                        3 -> require(inSet && qName == "string")
                        else -> error("Nested preferences")
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    string?.append(ch, start, length)
                }

                override fun endElement(uri: String, localName: String, qName: String) {
                    if (depth-- == 2) {
                        string?.let { accept(it.toString()) }
                        string = null
                    }
                }

                private fun accept(value: Any) {
                    if (supported(name, key, value)) require(result.put(key, value) == null)
                }
            }
            SAXParserFactory.newInstance().newSAXParser().parse(InputSource(text.reader()), handler)
            return result
        }
    }
}
