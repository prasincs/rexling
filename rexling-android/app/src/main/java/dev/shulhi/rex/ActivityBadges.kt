package dev.shulhi.rex

/** Unread presentation only; never marks records seen or changes notification delivery. */
internal data class ActivityBadges(val tabs: Map<String,Int> = emptyMap(),val elsewhere: Int=0,val panes: Map<String,Int> = emptyMap()) {
    fun outsideTab(currentTab: String) = elsewhere + tabs.entries.sumOf { (tab,count) -> if(tab==currentTab) 0 else count }
}
internal data class SidebarTabActivity(val unread: Int,val working: Boolean,val progress: TerminalProgress?)

internal object ActivityBadgePolicy {
    fun sidebarTabs(sources: List<ActivitySource>): Map<ServerProfile,Map<Pair<String,String>,SidebarTabActivity>> =
        sources.filter {it.connected}.associate {source->
            source.server to source.items.asSequence().filter {it.window.isNotBlank()}
                .distinctBy {it.key}.groupBy {it.session to it.window}.mapValues {(_,records)->
                    val progress=records.filter {it.terminalProgress?.busy==true}.maxByOrNull {it.timestamp}?.terminalProgress
                    SidebarTabActivity(records.count {it.notifiable && it.key !in source.seen},
                        records.any {it.state==ActivityState.WORKING} || progress!=null,progress)
                }
        }

    fun route(sources: List<ActivitySource>,server: ServerProfile,session: String,windows: List<WindowItem>,visibleBlocks: Set<String> = emptySet()): ActivityBadges {
        val panes=windows.flatMap {w->w.blocks.map {it.id to w.id}}.toMap()
        val counts=mutableMapOf<String,Int>();val paneCounts=mutableMapOf<String,Int>();var elsewhere=0
        for(source in sources.filter {it.connected}) {
            val local=source.server.id==server.id && source.server.endpoint==server.endpoint
            for(record in source.items.distinctBy {it.key}.filter {it.notifiable && it.key !in source.seen}) {
                val inSession=local && session.isNotBlank() && record.session==session
                if(inSession && record.block in visibleBlocks) continue
                val tab=if(inSession) panes[record.block] else null
                if(tab!=null) {
                    counts[tab]=(counts[tab] ?: 0)+1
                    paneCounts[record.block]=(paneCounts[record.block] ?: 0)+1
                } else elsewhere++
            }
        }
        return ActivityBadges(counts,elsewhere,paneCounts)
    }
}

internal fun activityPaneCandidates(chosen: String,tiles: List<PanePlacement>?,floating: List<PanePlacement>,zoomed: String): List<String> {
    if(tiles==null) return listOfNotNull(chosen.takeIf {it.isNotBlank()})
    val panes=tiles+floating
    return if(panes.any {it.id==zoomed}) listOf(zoomed) else panes.map {it.id}
}
