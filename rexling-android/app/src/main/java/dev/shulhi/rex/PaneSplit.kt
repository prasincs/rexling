package dev.shulhi.rex

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

internal enum class PaneSplit(val label: String, val direction: String, val side: String, val icon: ChromeIcon) {
    RIGHT("Split right", "horizontal", "after", ChromeIcon.SPLIT_RIGHT),
    BELOW("Split below", "vertical", "after", ChromeIcon.SPLIT_BELOW),
    LEFT("Split left", "horizontal", "before", ChromeIcon.SPLIT_LEFT),
    ABOVE("Split above", "vertical", "before", ChromeIcon.SPLIT_ABOVE)
}

internal data class SplitOption(val split: PaneSplit, val run: () -> Unit)

@Composable internal fun SplitButtonAnchor(
    modifier: Modifier, option: SplitOption?, enabled: Boolean, shape: RoundedCornerShape, onSelect: (() -> Unit) -> Unit,
    button: @Composable (Modifier, RoundedCornerShape, SplitOption?, (() -> Unit)?) -> Unit,
) {
    if (option == null || !enabled) {
        button(modifier, shape, null, null)
        return
    }
    var expanded by remember(option.split) { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.onSizeChanged { size = it }, propagateMinConstraints = true) {
        val lowerShape = if (expanded) RoundedCornerShape(6.dp, 6.dp, 24.dp, 24.dp) else shape
        button(Modifier, lowerShape, null) { expanded = true }
        if (expanded && size != IntSize.Zero) {
            Popup(AboveTriggerEnd, onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)) {
                val dimensions = with(LocalDensity.current) { androidx.compose.ui.unit.DpSize(size.width.toDp(), size.height.toDp()) }
                val alternate = SplitOption(option.split) {
                    expanded = false
                    onSelect(option.run)
                }
                Box(Modifier.padding(bottom = 4.dp)) {
                    button(Modifier.requiredSize(dimensions), RoundedCornerShape(24.dp, 24.dp, 6.dp, 6.dp), alternate, null)
                }
            }
        }
    }
}

internal fun splitRowAction(split: PaneSplit, enabled: Boolean, create: (PaneSplit) -> Unit): SwitcherRowAction {
    val alternate = if (split == PaneSplit.RIGHT) PaneSplit.LEFT else PaneSplit.ABOVE
    return SwitcherRowAction(split.label, split.icon, enabled,
        alternate = SplitOption(alternate) { create(alternate) }) { create(split) }
}
