package dev.shulhi.rex

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable internal fun ManagePanesDrawer(
    window: WindowItem?,selectedBlock: String,programs: Map<String,ProgramIdentity>,
    titles: Map<String,String>,directories: Map<String,String>,enabled: Boolean,canCreatePane: Boolean,
    onPane: (String)->Unit,onNewPane: (String,PaneSplit)->Unit,onClosePane: (BlockItem)->Unit,onClose: ()->Unit,
    onMovePane: (String,String,String?)->Boolean={_,_,_->false},reorderKey: String="",
    onRenamePane: (String,String,String)->Boolean={_,_,_->false},
    onFloatPane: (String,String)->Boolean={_,_->false},
    onDockPane: (String,String,String,PaneSplit)->Boolean={_,_,_,_->false},
    working: Set<String> = emptySet(),sessionLabel: String="",error: String="",hazeState: dev.chrisbanes.haze.HazeState?=null,onAllPanes: (()->Unit)?=null,
    onOpenFiles: (()->Unit)?=null,
) {
    val selectedWindow=window?.id.orEmpty()
    val panes=window?.blocks.orEmpty()
    val placements=window?.layout.orEmpty().associateBy {it.id}
    val tiledCount=window?.tiledPanes().orEmpty().size
    var rename by remember(reorderKey,selectedWindow) {mutableStateOf<TerminalRenameTarget?>(null)}
    var dock by remember(reorderKey,selectedWindow) {mutableStateOf<String?>(null)}
    if(dock==null) {
        var openRow by remember(selectedWindow) {mutableStateOf<String?>(null)}
        WorkspaceMenu(if(isUnfoldedFullScreen()) 531.dp else androidx.compose.ui.unit.Dp.Infinity,onClose) {
            val ids=panes.map {it.id}
            val move: ((String,String?)->Boolean)?=if(enabled) ({id,before->onMovePane(selectedWindow,id,before)}) else null
            key(reorderKey,selectedWindow) {
                ReorderMenuList(ids,Modifier.weight(1f,fill=false),move,openRow) { id,_,options ->
                    val block=panes.first {it.id==id}
                    val isBrowser=window?.fileBrowsers.orEmpty().any {it.id==block.id}
                    val program=if(isBrowser) ProgramIdentity.Files else programs[block.id] ?: ProgramIdentity.Terminal
                    val title=if(isBrowser) block.label.ifBlank {"Files"} else program.displayNameForTitle(program.paneTitle(block.label,titles[block.id].orEmpty()))
                    val active=block.id==selectedBlock
                    val floating=placements[block.id]?.floating==true
                    val actions=listOf(
                        splitRowAction(PaneSplit.RIGHT,canCreatePane){onNewPane(block.id,it)},
                        splitRowAction(PaneSplit.BELOW,canCreatePane){onNewPane(block.id,it)},
                        SwitcherRowAction("Rename pane",ChromeIcon.EDIT,enabled){rename=TerminalRenameTarget(selectedWindow,block.id,false,block.label)},
                        if(floating) SwitcherRowAction("Dock pane",ChromeIcon.SPLIT,enabled && tiledCount>0){dock=block.id}
                        else SwitcherRowAction("Float pane",ChromeIcon.FLOAT,enabled && tiledCount>1){onFloatPane(selectedWindow,block.id)},
                        SwitcherRowAction("Close pane",ChromeIcon.CLOSE,enabled,destructive=true){onClosePane(block)}
                    )
                    WorkspaceMenuRow(title,active,openRow==block.id,{openRow=if(it) block.id else null},
                        {if(enabled) onPane(block.id)},actions,icon={FannedPrograms(listOf(program),0,it,block.id in working,active)},
                        options=options,dragReorder=move!=null,
                        trailing={PanePositionMap(window?.layout.orEmpty(),block.id,Modifier.size(34.dp,24.dp).testTag("Pane position: ${block.id}"),
                            ink=MaterialTheme.colorScheme.onSurface,showOutline=false)})
                }
            }
            MenuFooter(buildList {
                add(splitRowAction(PaneSplit.RIGHT,canCreatePane){onNewPane(selectedBlock,it)})
                add(splitRowAction(PaneSplit.BELOW,canCreatePane){onNewPane(selectedBlock,it)})
                onOpenFiles?.let {add(SwitcherRowAction("Open Files",ChromeIcon.FOLDER,canCreatePane,run=it))}
                if(onAllPanes!=null) add(SwitcherRowAction("All panes",ChromeIcon.MULTI_PANE_LAYOUT,run=onAllPanes))
            })
        }
    }
    rename?.let {target->
        TerminalRenameSheet(target,enabled && panes.any {it.id==target.id},
            onSave={label->onRenamePane(target.window,target.id,label)},onClose={rename=null},hazeState=hazeState)
    }
    dock?.let {id->
        DockPaneSheet(window,programs,titles,enabled && window?.floatingPanes()?.any {it.id==id}==true,hazeState,
            onDock={anchor,split->onDockPane(selectedWindow,id,anchor,split)},onClose={dock=null})
    }
}
