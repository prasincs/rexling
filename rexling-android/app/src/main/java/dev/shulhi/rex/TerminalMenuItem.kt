package dev.shulhi.rex

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** Keep each decorative glyph and label together with a compact, consistent gap. */
@Composable internal fun TerminalMenuItem(
    label: String,icon: ChromeIcon,enabled: Boolean=true,destructive: Boolean=false,
    fontSize: TextUnit=TextUnit.Unspecified,compact: Boolean=false,onClick: ()->Unit,
) {
    val scheme=MaterialTheme.colorScheme
    val iconColor=if(!enabled) scheme.onSurface.copy(alpha=.38f) else if(destructive) scheme.error else scheme.onSurfaceVariant
    DropdownMenuItem(text={Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        if(compact) ChromeSymbol(icon,Modifier.size(18.dp),iconColor) else ChromeSymbol(icon,color=iconColor)
        Text(label,style=WorkspaceType.menu,fontSize=if(compact) 14.sp else fontSize)
    }},enabled=enabled,onClick=onClick,modifier=if(compact) Modifier.height(40.dp) else Modifier,
        contentPadding=if(compact) PaddingValues(horizontal=10.dp) else MenuDefaults.DropdownMenuItemContentPadding,
        colors=MenuDefaults.itemColors(textColor=if(destructive) scheme.error else scheme.onSurface))
}
