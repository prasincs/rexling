package dev.shulhi.rex

/** IDs are local to a server. Only actual session IDs are sent over the wire. */
internal data class SessionTarget(val server: ServerProfile,val session: SessionItem,val detail: SessionDetail?=null,
    val tabItems: List<SessionTab>?=detail?.tabItems) {
    val key: String get()=sessionKey(server.id,session.id)
    val stripItem: SessionItem get()=SessionItem(key,"${server.label} · ${session.label}")
}
internal data class SidebarTabTarget(val session: SessionTarget,val tab: SessionTab)
internal fun sessionKey(serverId: String,sessionId: String): String="${serverId.length}:$serverId$sessionId"

internal data class SessionGroup(val server: ServerProfile,val sessions: List<SessionTarget>)
internal enum class SidebarSort(val label: String) {
    DEFAULT("Default order"), LATEST("Latest activity"), ALPHABETICAL("Alphabetical")
}
internal data class SidebarSection(val host: ServerProfile?, val sessions: List<SessionTarget>)

internal object SessionCatalog {
    fun sidebarSections(groups: List<SessionGroup>, grouped: Boolean, order: SidebarSort,
        latest: Map<String,Long>): List<SidebarSection> {
        val byName=compareBy<SessionTarget,String>(String.CASE_INSENSITIVE_ORDER) {it.session.label}
            .thenBy(String.CASE_INSENSITIVE_ORDER) {it.server.label}.thenBy {it.key}
        fun sorted(rows: List<SessionTarget>)=when(order) {
            SidebarSort.DEFAULT -> rows
            SidebarSort.ALPHABETICAL -> rows.sortedWith(byName)
            SidebarSort.LATEST -> rows.sortedWith(compareByDescending<SessionTarget> {latest[it.key]}.then(byName))
        }
        return if(grouped) groups.map {SidebarSection(it.server,sorted(it.sessions))}
        else listOf(SidebarSection(null,sorted(groups.flatMap {it.sessions})))
    }

    fun latestActivity(sources: List<ActivitySource>): Map<String,Long> = buildMap {
        for(source in sources) for(record in source.items) {
            val key=sessionKey(source.server.id,record.session)
            if(record.timestamp>(get(key) ?: 0L)) put(key,record.timestamp)
        }
    }

    fun sidebarGroups(hosts: List<ServerProfile>,targets: List<SessionTarget>,current: String,query: String): List<SessionGroup> {
        val sessions=targets.groupBy {it.server.id}
        val currentHost=targets.firstOrNull {it.key==current}?.server?.id
        return hosts.sortedBy {if(it.id==currentHost) 0 else 1}.mapNotNull {host->
            val hostMatches=host.label.contains(query,ignoreCase=true)
            val matching=sessions[host.id].orEmpty().mapNotNull {target->
                if(hostMatches || target.session.label.contains(query,ignoreCase=true)) target
                else {
                    val tabs=target.tabItems.orEmpty().filterIndexed {index,tab->
                        val terms=listOf(tab.displayTitle(index+1),tab.label,tab.title,tab.directory)
                        terms.any {it.contains(query,ignoreCase=true)}
                    }
                    target.copy(tabItems=tabs).takeIf {tabs.isNotEmpty()}
                }
            }.sortedBy {if(it.key==current) 0 else 1}
            if(hostMatches || matching.isNotEmpty()) SessionGroup(host,matching) else null
        }
    }
    fun collect(servers: List<ServerProfile>,states: Map<String,AppState>): List<SessionTarget> = servers.flatMap {server->
        val state=states[server.id]
        if(state?.connected!=true) emptyList() else state.sessions.map {session->
            val detail=if(session.id==state.selectedSession)
                SessionDetail("this device",state.windows.size,state.windows.sumOf {it.blocks.size}) else state.sessionDetails[session.id]
            val tabs=if(session.id==state.selectedSession) state.windows.map {window->
                val panes=window.visiblePanes()
                val block=panes.firstOrNull {it.id==state.selectedBlock} ?: panes.firstOrNull()
                val cached=state.sessionDetails[session.id]?.tabItems?.firstOrNull {it.id==window.id && it.block==block?.id}
                SessionTab(window.id,window.label,block?.id.orEmpty(),block?.label.orEmpty(),
                    state.programs[block?.id]?.takeUnless {it.pending} ?: cached?.program ?: ProgramIdentity.Terminal,
                    state.titles[block?.id].orEmpty().ifBlank {cached?.title.orEmpty()},
                    state.directories[block?.id].orEmpty().ifBlank {cached?.directory.orEmpty()},window.blocks.map {it.id})
            } else detail?.tabItems
            SessionTarget(server,session,detail,tabs)
        }
    }
    fun strip(targets: List<SessionTarget>,active: SessionTarget): List<SessionItem> =
        (if(targets.none {it.key==active.key}) listOf(active.stripItem) else emptyList())+targets.map {it.stripItem}
}
