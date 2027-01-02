package dev.shulhi.rex

import android.content.SharedPreferences

internal const val MINIMIZE_FLOATING_PANES="minimize_floating_panes"
internal fun SharedPreferences.minimizeFloatingPanes()=getBoolean(MINIMIZE_FLOATING_PANES,true)

/** Remembers the last tiled pane for tabs whose floating panes live in the dock. */
internal class FloatingPaneNavigation {
    private val lastTiled = mutableMapOf<Pair<String,String>,String>()
    fun remember(session: String,window: WindowItem,block: String) {
        if(window.tiledPanes().any {it.id==block}) lastTiled[session to window.id]=block
    }
    fun returnPane(session: String,window: WindowItem): String? {
        val tiled=window.tiledPanes()
        return tiled.firstOrNull {it.id==lastTiled[session to window.id]}?.id ?: tiled.firstOrNull()?.id
    }
}

internal fun WindowItem.floatingPanes(minimizedOnly: Boolean=false): List<BlockItem> {
    val ids=layout.asSequence().filter {it.floating && (!minimizedOnly || it.minimized)}.map {it.id}.toSet()
    return if(ids.isEmpty()) emptyList() else blocks.filter {it.id in ids}
}
internal fun WindowItem.tiledPanes(): List<BlockItem> {
    val floating=floatingPanes().mapTo(hashSetOf()) {it.id}
    return blocks.filterNot {it.id in floating}
}
internal fun WindowItem.visiblePanes(): List<BlockItem> {
    if(layout.none {it.minimized}) return blocks
    val minimized=layout.asSequence().filter {it.minimized}.map {it.id}.toSet()
    return blocks.filterNot {it.id in minimized}
}

internal fun WindowItem.visibleFloatingPlacements(docked: Boolean=false,selected: String=""): List<PanePlacement> {
    val visible=layout.filter {it.floating && !it.minimized && it.width>0f && it.height>0f}
    if(!docked) return visible
    val active=visible.firstOrNull {it.id==selected} ?: return emptyList()
    return visible.filter {it.layer==active.layer}
}

internal fun WindowItem.carouselPanes(docked: Boolean,selected: String): List<BlockItem> {
    val visible=visiblePanes()
    if(!docked) return visible
    val floating=floatingPanes()
    if(visible.any {it.id==selected} && floating.any {it.id==selected}) return floating
    val ids=floating.mapTo(hashSetOf()) {it.id}
    return visible.filterNot {it.id in ids}.ifEmpty {visible}
}


/** A display-only view of a layer that is being restored using a cached frame. */
internal fun WindowItem.previewFloatingRestore(id: String?): WindowItem {
    val target=layout.firstOrNull {it.id==id && it.floating && it.minimized} ?: return this
    return copy(layout=layout.map {pane->
        if(pane.floating && (pane.id==target.id || target.layerId.isNotBlank() && pane.layerId==target.layerId))
            pane.copy(minimized=false)
        else pane
    })
}

/** Display projection only. The connection keeps the authoritative layout and input target. */
internal data class PendingFloatingMinimize(val session: String,val window: String,val pane: String,val layer: String) {
    fun preview(tab: WindowItem): WindowItem {
        if(tab.id!=window) return tab
        return tab.copy(layout=tab.layout.map {
            if(it.floating && it.layerId==layer) it.copy(minimized=true) else it
        })
    }

    fun confirmed(tab: WindowItem,selected: String): Boolean {
        val members=tab.layout.filter {it.floating && it.layerId==layer}
        return members.all {it.minimized} && members.none {it.id==selected}
    }
}
