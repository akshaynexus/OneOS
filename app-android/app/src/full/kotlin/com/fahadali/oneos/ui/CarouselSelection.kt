package com.fahadali.oneos.ui

import android.content.Context
import com.fahadali.oneos.core.model.ImageRef

internal object CarouselSelection {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("oneos_navigation", Context.MODE_PRIVATE)
    fun selected(ctx: Context, cards: List<CatalogEntry>): Int? =
        SystemCatalog.selected(cards, prefs(ctx).getString("last_card_family", null))

    fun remember(ctx: Context, image: ImageRef) = remember(ctx, image.family.name)
    fun remember(ctx: Context, key: String) { prefs(ctx).edit().putString("last_card_family", key).apply() }
}
