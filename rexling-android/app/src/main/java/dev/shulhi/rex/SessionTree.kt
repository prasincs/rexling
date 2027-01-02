package dev.shulhi.rex

internal data class SessionTreeActions(
    val refreshTabs: (SessionTarget)->Unit,
    val openTab: (SessionTarget,SessionTab)->Unit,
    val newTab: ((SessionTarget)->Unit)?=null,
    val newSession: ((ServerProfile)->Unit)?=null,
    val tabActions: (SidebarTabTarget)->List<SwitcherRowAction> = {emptyList()},
    val moveTab: ((SidebarTabTarget,String?)->Boolean)?=null,
    val renameSession: ((SessionTarget)->Unit)?=null,
    val closeSession: ((SessionTarget)->Unit)?=null,
)

internal fun sidebarTabKey(target: SessionTarget,tab: SessionTab)="tab:${target.key}:${tab.id}"
