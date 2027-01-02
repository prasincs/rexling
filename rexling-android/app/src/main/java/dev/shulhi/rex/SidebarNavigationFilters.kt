package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class SidebarHostFilter { ALL, ONLINE, CURRENT, CUSTOM }

@Stable internal class SidebarNavigationState(
    mode: SidebarHostFilter=SidebarHostFilter.ALL,hosts: List<String> = emptyList(),query: String="",
    private val preferences: android.content.SharedPreferences?=null,
) {
    private val savedSort=preferences?.getString("sidebar_session_sort",null)
    private var orderState by mutableStateOf(SidebarSort.entries.firstOrNull {it.name==savedSort} ?: SidebarSort.DEFAULT)
    private var groupedState by mutableStateOf(preferences?.getBoolean("sidebar_group_hosts",true) ?: true)
    var sort: SidebarSort
        get()=orderState
        set(value) {orderState=value; preferences?.edit()?.putString("sidebar_session_sort",value.name)?.apply()}
    var groupByHost: Boolean
        get()=groupedState
        set(value) {groupedState=value; preferences?.edit()?.putBoolean("sidebar_group_hosts",value)?.apply()}
    var activityCommand by mutableStateOf<ActivityCommand?>(null)
    var activityFilters by mutableStateOf(emptySet<ActivityFilter>())
    var expressiveHosts by mutableStateOf(emptySet<String>())
    var mode by mutableStateOf(mode)
    var hosts by mutableStateOf(hosts)
    var query by mutableStateOf(query)
}

@Composable internal fun rememberSidebarNavigationState(): SidebarNavigationState {
    val prefs=androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("rex",0)
    return rememberSaveable(saver=listSaver(
        // Keep the retired program slot empty so previously saved host selections still restore.
        save={listOf(it.mode.name,it.query)+it.hosts+listOf("",it.expressiveHosts.firstOrNull().orEmpty(),"")+it.expressiveHosts.drop(1)+listOf("")+it.activityFilters.map {status->status.name}},
        restore={values->
            val hosts=values.drop(2).takeWhile {it.isNotEmpty()}
            SidebarNavigationState(SidebarHostFilter.valueOf(values[0]),hosts,values[1],prefs).apply {
                val tail=values.drop(hosts.size+5)
                activityFilters=ActivityFilter.entries.filter {it!=ActivityFilter.ALL && it.name in tail.dropWhile(String::isNotEmpty).drop(1)}.toSet()
                expressiveHosts=(listOfNotNull(values.getOrNull(hosts.size+3))+tail.takeWhile(String::isNotEmpty)).filter {it.isNotEmpty()}.toSet()
            }
        },
    )) {SidebarNavigationState(preferences=prefs)}
}
