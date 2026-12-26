package com.fahadali.oneos.ui

import androidx.annotation.StringRes
import com.fahadali.oneos.R
import com.fahadali.oneos.core.model.ImageRef
import com.fahadali.oneos.core.model.OneiosSystem
import com.fahadali.oneos.core.root.OnemacosSteps
import com.fahadali.oneos.session.AndroidRomPolicy

/** Platforms with their own setup screens are independent of the optional Android image catalogue. */
internal enum class Platform(@StringRes val tabLabel: Int) {
    IOS(R.string.app_name),
    MACOS(R.string.onemacos_name),
}

internal data class CatalogEntry(
    val name: String,
    val image: ImageRef?,
    val art: Int,
    val supported: Boolean,
    val platform: Platform? = null,
) {
    val key: String = platform?.name ?: requireNotNull(image).family.name
}

internal object SystemCatalog {
    fun cards(
        offer: OneiosSystem.Offer,
        macosSupported: Boolean,
        androidRoms: Boolean = AndroidRomPolicy.DEFAULT,
        androidCards: () -> List<CatalogEntry>,
    ): List<CatalogEntry> = buildList {
        // Keep both platforms discoverable. An iOS offer alone never enables macOS setup.
        if (offer != OneiosSystem.Offer.UNAVAILABLE) {
            add(CatalogEntry(OneiosSystem.NAME, null, R.drawable.os_oneios, true, Platform.IOS))
            add(CatalogEntry(OnemacosSteps.NAME, null, R.drawable.os_onemacos, macosSupported, Platform.MACOS))
        }
        if (androidRoms) addAll(androidCards())
    }

    /** Resolve only against visible cards. An old OneOS family is a hint, never an opt-in. */
    fun selected(cards: List<CatalogEntry>, remembered: String?): Int? {
        if (cards.isEmpty()) return null
        return cards.indexOfFirst { it.key == remembered && (it.platform == null || it.supported) }.takeIf { it >= 0 }
            ?: cards.indexOfFirst { it.platform == Platform.IOS }.coerceAtLeast(0)
    }
}
