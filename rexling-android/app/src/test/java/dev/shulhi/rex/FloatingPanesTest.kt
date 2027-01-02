package dev.shulhi.rex

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class FloatingPanesTest {
    private val window=WindowItem("tab","Tab",listOf(BlockItem("a","Editor"),BlockItem("f","Float"),BlockItem("b","Shell")),
        listOf(PanePlacement("f",0f,0f,1f,1f,floating=true)))
    @Test fun onlyCornersOnTheFloatingLayerPerimeterAreRounded() {
        val layer=PaneBounds(.1f,.2f,.8f,.6f)
        val radius=18.dp
        fun shape(x: Float,y: Float,w: Float,h: Float)=
            floatingPaneShape(PanePlacement("pane",x,y,w,h,floating=true),layer,radius)
        assertEquals(RoundedCornerShape(radius,0.dp,0.dp,radius),shape(.1f,.2f,.4f,.6f))
        assertEquals(RoundedCornerShape(0.dp,radius,0.dp,0.dp),shape(.5f,.2f,.4f,.3f))
        assertEquals(RoundedCornerShape(0.dp,0.dp,radius,0.dp),shape(.5f,.5f,.4f,.3f))
        assertEquals(RoundedCornerShape(0.dp),shape(.3f,.4f,.1f,.1f))
        assertEquals(RoundedCornerShape(radius),shape(.1f,.2f,.8f,.6f))
    }

    @Test fun floatingPanesAreExcludedFromLoopingSwipesButStillOpenIndividually() {
        assertEquals(listOf("f"),window.floatingPanes().map {it.id})
        assertEquals(listOf("a","b"),window.carouselPanes(true,"a").map {it.id})
        assertEquals(listOf("f"),window.carouselPanes(true,"f").map {it.id})
        assertEquals(window.blocks,window.carouselPanes(false,"a"))
        val navigation=WorkspaceNavigation()
        val filtered=listOf(window.copy(blocks=window.tiledPanes()))
        assertEquals("b",navigation.neighbour(filtered,"a",-1))
        assertEquals("a",navigation.neighbour(filtered,"b",1))
        assertNull(navigation.neighbour(filtered,"f",1))
    }
    @Test fun swipesWrapWithinTheActivePaneGroup() {
        val tab=window.copy(blocks=listOf("one","two","f","three").map {BlockItem(it,it)})
        val minimized=tab.copy(layout=tab.layout.map {it.copy(minimized=true)})
        val navigation=WorkspaceNavigation()
        fun step(tab: WindowItem,selected: String,direction: Int,docked: Boolean): String? {
            val panes=tab.carouselPanes(docked,selected)
            return navigation.neighbour(listOf(tab.copy(blocks=panes)),selected,direction)
        }
        for(docked in listOf(false,true)) {
            assertEquals("three",step(minimized,"two",1,docked))
            assertEquals("one",step(minimized,"three",1,docked))
            assertEquals("two",step(minimized,"three",-1,docked))
        }
        assertNull(step(tab,"f",1,true))
        val group=tab.copy(blocks=tab.blocks+BlockItem("g","Logs")+BlockItem("h","Shell"),
            layout=tab.layout+tab.layout.single().copy(id="g",minimized=true)+tab.layout.single().copy(id="h"))
        assertEquals("g",step(group,"f",1,true))
        assertEquals("h",step(group,"f",-1,true))
        assertEquals("f",step(group,"h",1,true))
        assertEquals("three",step(group,"f",1,false))
        assertEquals("two",step(tab,"three",-1,true))
    }
    @Test fun minimizingReturnsToLastTiledPanePerSessionAndTab() {
        val navigation=FloatingPaneNavigation()
        navigation.remember("one",window,"b")
        navigation.remember("one",window,"f")
        assertEquals("b",navigation.returnPane("one",window))
        assertEquals("a",navigation.returnPane("two",window))
        assertEquals("a",navigation.returnPane("one",window.copy(id="other")))
        assertEquals("a",navigation.returnPane("one",window.copy(blocks=window.blocks.filterNot {it.id=="b"})))
    }
    @Test fun serverMinimizedLayerStaysInDockButIsSkippedBySwipesAndWorkspaceRestore() {
        val minimized = window.copy(layout = window.layout.map { it.copy(minimized = true) })
        assertEquals(listOf("f"), minimized.floatingPanes().map { it.id })
        assertEquals(listOf("a", "b"), minimized.carouselPanes(false, "a").map { it.id })
        assertEquals(listOf("a", "b"), minimized.carouselPanes(true, "f").map { it.id })
        val navigation = WorkspaceNavigation().apply { remember("one", listOf(window), "f") }
        val state = AppState(phase = "connected", selectedSession = "one",
            sessions = listOf(SessionItem("one", "One")), windows = listOf(minimized))
        assertEquals(WorkspaceTarget("one", "a"), navigation.target(state, "one"))
        assertFalse(NavigationRequest(block = "f", id = 1).acknowledge(state.copy(navigationId = 1)).pending)
    }
    @Test fun workspaceRestoreAndFloatingLayersRespectTheSetting() {
        val navigation=WorkspaceNavigation().apply {remember("one",listOf(window),"f")}
        val state=AppState(phase="connected",selectedSession="one",sessions=listOf(SessionItem("one","One")),
            windows=listOf(window))
        assertEquals("a",navigation.target(state,"one",dockFloating=true)?.block)
        assertEquals("f",navigation.target(state,"one",dockFloating=false)?.block)
        assertTrue(window.visibleFloatingPlacements(true,"a").isEmpty())
        assertEquals("f",window.visibleFloatingPlacements(true,"f").single().id)
        assertEquals("f",window.visibleFloatingPlacements(false,"a").single().id)
    }

    @Test fun optimisticMinimizeHidesOnlyItsLayerAndWaitsForFocus() {
        val first=window.layout.single().copy(layerId="one")
        val tab=window.copy(layout=listOf(first,first.copy(id="sibling"),first.copy(id="other",layerId="two")))
        val request=PendingFloatingMinimize("session",tab.id,"f","one")
        val preview=request.preview(tab)
        assertEquals(listOf(true,true,false),preview.layout.map {it.minimized})
        assertFalse(tab.layout.any {it.minimized})
        assertFalse(request.confirmed(tab,"a"))
        assertFalse(request.confirmed(preview,"sibling"))
        assertTrue(request.confirmed(preview,"a"))
    }

    @Test fun cachedRestoreProjectsOnlyTheRequestedLayer() {
        val first=window.layout.single().copy(layerId="one",minimized=true)
        val original=window.copy(layout=listOf(first,first.copy(id="sibling"),first.copy(id="other",layerId="two")))
        val preview=original.previewFloatingRestore("f")
        assertEquals(listOf(false,false,true),preview.layout.map {it.minimized})
        assertEquals(listOf(true,true,true),original.layout.map {it.minimized})
        assertSame(original,original.previewFloatingRestore(null))
    }
    @Test fun unknownGeometryStaysSwipeableAndFloatingOnlyTabsCanMinimizeToEmpty() {
        assertEquals(window.blocks,window.copy(layout=emptyList()).tiledPanes())
        val only=window.copy(blocks=window.blocks.filter {it.id=="f"})
        assertTrue(only.tiledPanes().isEmpty())
        assertNull(FloatingPaneNavigation().returnPane("one",only))
        assertEquals(only.blocks,only.carouselPanes(true,"f"))
    }
}
