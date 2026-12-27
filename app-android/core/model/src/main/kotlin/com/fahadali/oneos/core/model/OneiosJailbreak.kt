package com.fahadali.oneos.core.model

/** Files in the stopped, default iKernel iOS root. These are installation facts, not proof of a successful boot. */
data class OneiosJailbreak(
    val bootstrap: Boolean,
    val sileo: Boolean,
    val marker: Boolean,
    val tweaksMarker: Boolean,
    val safeMode: Boolean,
) {
    enum class Option(val key: String) {
        ENVIRONMENT("ikernel-jailbreak"),
        TWEAKS("ikernel-tweaks");

        fun supported(catalog: OneiosConf.Catalog?): Boolean = catalog?.rules?.get(key)?.let {
            it.where == OneiosConf.Where.CONF && it.kind == OneiosConf.Kind.BOOL && !it.many
        } == true

        // Unsetting a default zero would let a marker turn the option back on.
        fun change(on: Boolean) = OneiosConf.Change.Put(key, if (on) "1" else "0")
    }

    /** Keep the saved tweak preference visible even when the parent gate or Safe Mode suppresses it. */
    data class Setting(val on: Boolean, val fromMarker: Boolean, val canChange: Boolean)

    fun setting(option: Option, show: OneiosConf.Show): Setting {
        val value = show.set[option.key]
        val inherited = value == null && (if (option == Option.ENVIRONMENT) marker else tweaksMarker)
        val on = if (value == null) inherited else OneiosConf.truthy(value) == true
        val environment = show.set[Option.ENVIRONMENT.key]?.let { OneiosConf.truthy(it) == true } ?: marker
        val canEnable = bootstrap && (option == Option.ENVIRONMENT || (environment && !safeMode))
        return Setting(on, inherited, on || canEnable)
    }

    /** xnuhost passes tweaks=0 unless jailbreak is explicitly on. A marker can already have enabled
     * the environment in the guest. In that case the tweaks dialog asks to save both choices together. */
    fun enable(option: Option, show: OneiosConf.Show): List<OneiosConf.Change.Put> {
        if (!bootstrap) return emptyList()
        if (option == Option.ENVIRONMENT) return listOf(option.change(true))
        val environment = setting(Option.ENVIRONMENT, show)
        if (!environment.on || safeMode) return emptyList()
        return buildList {
            if (environment.fromMarker) add(Option.ENVIRONMENT.change(true))
            add(option.change(true))
        }
    }

    companion object {
        /** Reserved even if a future catalog promotes these keys into generic switch rows. */
        val keys: Set<String> = Option.entries.mapTo(mutableSetOf()) { it.key }

        fun parse(json: String): OneiosJailbreak? = runCatching {
            val obj = JsonRead.parse(json) as Map<*, *>
            OneiosJailbreak(
                obj["bootstrap"] as Boolean, obj["sileo"] as Boolean,
                obj["marker"] as Boolean, obj["tweaks"] as Boolean, obj["safeMode"] as Boolean,
            )
        }.getOrNull()
    }
}
