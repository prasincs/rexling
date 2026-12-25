package dev.shulhi.rex

import androidx.compose.runtime.Composable
import dev.chrisbanes.haze.HazeState

@Composable internal fun SessionCloseSheet(target: SessionTarget,enabled: Boolean,
    hazeState: HazeState?,onCancel: ()->Unit,onConfirm: ()->Unit,nested: Boolean=false,error: String?=null) {
    ConfirmationDrawer("Close session?","Cancel closing session",subject=target.session.label,
        message="All tabs and panes in this session on ${target.server.label} will close, ending their running programs.",
        confirmLabel="Close session",enabled=enabled,hazeState=hazeState,onCancel=onCancel,onConfirm=onConfirm,
        nested=nested,error=error)
}
