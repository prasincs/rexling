package dev.shulhi.rex

import org.junit.Assert.*
import org.junit.Test

class SessionCatalogTest {
    private val linux=ServerProfile.create("Linux","https://linux","a")
    private val mac=ServerProfile.create("Mac","https://mac","b")
    @Test fun serverBoundariesArePartOfOneOrderedStrip() {
        val targets=SessionCatalog.collect(listOf(linux,mac),mapOf(
            "a" to AppState(phase="connected",sessions=listOf(SessionItem("1","first"),SessionItem("2","second"))),
            "b" to AppState(phase="connected",sessions=listOf(SessionItem("1","other host")))))
        assertEquals(listOf("Linux · first","Linux · second","Mac · other host"),targets.map {it.stripItem.label})
        assertEquals(3,targets.map {it.key}.toSet().size)
        assertEquals("b",targets[targets.indexOfFirst {it.session.id=="2"}+1].server.id)
        assertNotEquals(sessionKey("a","bc"),sessionKey("ab","c"))
    }
    @Test fun disconnectedHostsAreExcludedAndCurrentLoadingLocationIsPreserved() {
        val current=SessionTarget(linux,SessionItem("","connecting"))
        val targets=SessionCatalog.collect(listOf(linux,mac),mapOf(
            "a" to AppState(phase="paused",sessions=listOf(SessionItem("old","stale"))),
            "b" to AppState(phase="connected",sessions=listOf(SessionItem("1","shell")))))
        assertEquals(listOf("b"),targets.map {it.server.id})
        assertEquals(listOf(current.key,targets.single().key),SessionCatalog.strip(targets,current).map {it.id})
        assertEquals(1,SessionCatalog.strip(targets,targets.single()).size)
    }
    @Test fun attachmentAndCountsAreTakenFromTheCorrectHost() {
        val targets=SessionCatalog.collect(listOf(linux,mac),mapOf(
            "a" to AppState(phase="connected",sessions=listOf(SessionItem("same","Linux")),selectedSession="same",windows=listOf(WindowItem("w","tab",listOf(BlockItem("p","shell"))))),
            "b" to AppState(phase="connected",sessions=listOf(SessionItem("same","Mac")),sessionDetails=mapOf("same" to SessionDetail("on laptop",3,4)))))
        assertEquals(SessionDetail("this device",1,1),targets[0].detail)
        assertEquals(SessionDetail("on laptop",3,4),targets[1].detail)
    }
    @Test fun groupsPutCurrentServerThenCurrentSessionFirst() {
        val targets=listOf(SessionTarget(linux,SessionItem("1","shell")),SessionTarget(mac,SessionItem("1","other")),SessionTarget(mac,SessionItem("2","editor")))
        val groups=SessionCatalog.sidebarGroups(listOf(linux,mac),targets,targets[2].key,"")
        assertEquals(listOf("b","a"),groups.map {it.server.id})
        assertEquals(listOf("2","1"),groups[0].sessions.map {it.session.id})
    }
    @Test fun sessionSortRespectsHostGroupingAndHandlesMissingActivity() {
        val alpha=SessionTarget(linux,SessionItem("1","alpha"))
        val zebra=SessionTarget(linux,SessionItem("2","Zebra"))
        val beta=SessionTarget(mac,SessionItem("1","Beta"))
        val groups=SessionCatalog.sidebarGroups(listOf(linux,mac),listOf(beta,zebra,alpha),zebra.key,"")
        val latest=mapOf(alpha.key to 100L,beta.key to 200L)
        fun rows(grouped: Boolean,sort: SidebarSort)=SessionCatalog.sidebarSections(groups,grouped,sort,latest).map {it.sessions}
        assertEquals(listOf(listOf(alpha,zebra),listOf(beta)),rows(true,SidebarSort.LATEST))
        assertEquals(listOf(listOf(beta,alpha,zebra)),rows(false,SidebarSort.LATEST))
        assertEquals(listOf(listOf(alpha,beta,zebra)),rows(false,SidebarSort.ALPHABETICAL))
        assertEquals(listOf(listOf(zebra,alpha),listOf(beta)),rows(true,SidebarSort.DEFAULT))
    }

    @Test fun sidebarSearchMatchesTabNamesAndDirectoriesOnOtherHosts() {
        val current=SessionTarget(linux,SessionItem("same","Local"),tabItems=listOf(SessionTab("tab","Shell","pane")))
        val remote=SessionTarget(mac,SessionItem("same","Remote"),tabItems=listOf(
            SessionTab("tab","Build","pane",title="Compile nightly",directory="~/projects/rexling"),
            SessionTab("other","Shell","other-pane"),
        ))
        for(term in listOf("Build","compile nightly","rexling")) {
            val groups=SessionCatalog.sidebarGroups(listOf(linux,mac),listOf(current,remote),current.key,term)
            assertEquals(mac,groups.single().server)
            assertEquals(listOf(remote.tabItems!!.first()),groups.single().sessions.single().tabItems)
        }
        assertTrue(SessionCatalog.sidebarGroups(listOf(linux),listOf(current,remote),current.key,"rexling").isEmpty())
    }
    @Test fun groupSearchMatchesServersAndDropsEmptyGroups() {
        val targets=listOf(SessionTarget(linux,SessionItem("1","shell")),SessionTarget(mac,SessionItem("1","editor")))
        assertEquals(listOf("b"),SessionCatalog.sidebarGroups(listOf(linux,mac),targets,"","Mac").map {it.server.id})
        assertEquals("editor",SessionCatalog.sidebarGroups(listOf(linux,mac),targets,"","editor").single().sessions.single().session.label)
        assertTrue(SessionCatalog.sidebarGroups(listOf(linux,mac),targets,"","missing").isEmpty())
    }

}
