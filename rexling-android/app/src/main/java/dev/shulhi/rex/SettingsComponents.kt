package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object ChromeType {
    val row=TextStyle(fontSize=13.sp,lineHeight=16.sp,fontWeight=FontWeight.Normal,letterSpacing=0.sp)
    val detail=TextStyle(fontSize=12.sp,lineHeight=14.sp,fontWeight=FontWeight.Normal,letterSpacing=0.sp)
    val section=row.copy(fontWeight=FontWeight.SemiBold)
}

internal object SettingsType {
    val title=ChromeType.section.copy(fontSize=15.sp,lineHeight=18.sp)
    val row=ChromeType.row.copy(fontSize=14.sp,lineHeight=18.sp)
    val detail=ChromeType.row
    val section=row.copy(fontWeight=FontWeight.SemiBold)
    val menuLabel=row.copy(fontWeight=FontWeight.Medium)
    val body=row
    val paneTitle=section
    val paneDetail=detail

    val material=Typography(
        displayLarge=title,displayMedium=title,displaySmall=title,
        headlineLarge=title,headlineMedium=title,headlineSmall=title,
        titleLarge=title,titleMedium=title,titleSmall=section,
        bodyLarge=body,bodyMedium=body,bodySmall=detail,
        labelLarge=row,labelMedium=row,labelSmall=detail,
    )
}

internal object WorkspaceType {
    val heading @Composable get()=ExpressiveType.header
    val row @Composable get()=ExpressiveType.row
    val menu @Composable get()=ExpressiveType.row
    val pane @Composable get()=ExpressiveType.row
}

internal object PreferenceType {
    val title @Composable get()=ExpressiveType.settings
    val row @Composable get()=ExpressiveType.row
    val detail @Composable get()=ExpressiveType.detail
    val section @Composable get()=ExpressiveType.group
    val paneTitle @Composable get()=ExpressiveType.selected
    val paneDetail @Composable get()=ExpressiveType.detail
    val body @Composable get()=ExpressiveType.row
}

@Composable internal fun SettingsHeader(title: String,closeDescription: String,onClose: ()->Unit,subtitle: String?=null) {
    Row(Modifier.fillMaxWidth().padding(bottom=8.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(title,style=WorkspaceType.heading)
            subtitle?.let {Text(it,style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        }
        IconButton(onClick=onClose,modifier=Modifier.semantics {contentDescription=closeDescription}) {ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(20.dp))}
    }
}

@Composable internal fun SettingsSection(title: String,compact: Boolean=true,showTitle: Boolean=true,content: @Composable ColumnScope.()->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(showTitle) Text(title,Modifier.padding(start=4.dp),style=PreferenceType.section,color=MaterialTheme.colorScheme.primary)
        SettingsCard(compact=compact) {Column(Modifier.fillMaxWidth(),content=content)}
    }
}

@Composable internal fun SettingsCard(modifier: Modifier=Modifier,compact: Boolean=true,content: @Composable ()->Unit) {
    Surface(modifier,shape=RoundedCornerShape(22.dp),
        color=MaterialTheme.colorScheme.surfaceVariant,content=content)
}

@Composable internal fun SettingsDivider() {
    Spacer(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.surface))
}

@Composable internal fun SettingsDisclosureHeader(title: String,expanded: Boolean,enabled: Boolean,
    subtitle: String?=null,onClick: ()->Unit) {
    val colors=MaterialTheme.colorScheme
    val muted=!enabled
    val detailInk=if(muted) colors.onSurface.copy(alpha=.38f) else colors.onSurfaceVariant
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .semantics {stateDescription=if(expanded) "Expanded" else "Collapsed"}
        .padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(title,style=PreferenceType.section,color=if(muted) detailInk else LocalContentColor.current)
            if(!expanded && subtitle!=null) Text(subtitle,style=PreferenceType.detail,color=detailInk,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        ChromeSymbol(ChromeIcon.CHEVRON,Modifier.size(18.dp).graphicsLayer {rotationZ=if(expanded) 180f else 0f},
            color=detailInk)
    }
}

@Composable internal fun SettingsActionRow(label: String,icon: ChromeIcon,enabled: Boolean,
    destructive: Boolean=false,trailing: String?=null,onClick: ()->Unit) {
    val colors=MaterialTheme.colorScheme
    val tint=when {
        !enabled -> colors.onSurface.copy(alpha=.38f)
        destructive -> colors.error
        else -> colors.onSurface
    }
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(32.dp).background(tint.copy(alpha=.08f),RoundedCornerShape(10.dp)),
            contentAlignment=Alignment.Center) {
            ChromeSymbol(icon,Modifier.size(18.dp),tint)
        }
        Text(label,Modifier.weight(1f),style=WorkspaceType.row,color=tint)
        trailing?.let {Text(it,style=PreferenceType.detail,color=if(!enabled) tint else colors.onSurfaceVariant)}
    }
}

internal enum class SettingsGlyph { APPEARANCE,FONT,ALERTS,UPLOAD,INFO,SERVER,COMMAND,NETWORK,KEY,WORKSPACE,ADVANCED,PORT_FORWARD }

@Composable internal fun SettingsRow(title: String,subtitle: String,glyph: SettingsGlyph,onClick: ()->Unit,badge: String?=null) {
    val chevronColor=MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=onClick).padding(horizontal=16.dp,vertical=14.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        SettingsIcon(glyph)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(title,style=WorkspaceType.row)
            Text(subtitle,style=PreferenceType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=3,overflow=TextOverflow.Ellipsis)
        }
        badge?.let {Text(it,style=PreferenceType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        // A chevron indicates navigation without implying a terminal key action.
        Canvas(Modifier.size(16.dp)) {
            val u=size.minDimension/24f
            drawLine(chevronColor,Offset(9f*u,5f*u),Offset(16f*u,12f*u),1.8f*u,StrokeCap.Round)
            drawLine(chevronColor,Offset(16f*u,12f*u),Offset(9f*u,19f*u),1.8f*u,StrokeCap.Round)
        }
    }
}

@Composable internal fun SettingsIcon(glyph: SettingsGlyph) {
    val color=MaterialTheme.colorScheme.primary
    Surface(shape=RoundedCornerShape(11.dp),color=color.copy(alpha=.09f)) {
        Box(Modifier.size(36.dp),contentAlignment=Alignment.Center) {
            if(glyph==SettingsGlyph.FONT) Text("Aa",style=WorkspaceType.row,color=color)
            else if(glyph==SettingsGlyph.WORKSPACE) ChromeSymbol(ChromeIcon.SPLIT,Modifier.size(20.dp),color)
            else if(glyph==SettingsGlyph.ADVANCED) ChromeSymbol(ChromeIcon.SETTINGS,Modifier.size(20.dp),color)
            else if(glyph==SettingsGlyph.PORT_FORWARD) ChromeSymbol(ChromeIcon.PORT_FORWARD,Modifier.size(20.dp),color)
            else Canvas(Modifier.size(20.dp)) {
                val u=size.minDimension/24f
                val stroke=Stroke(1.7f*u,cap=StrokeCap.Round)
                fun line(x1: Float,y1: Float,x2: Float,y2: Float)=drawLine(color,Offset(x1*u,y1*u),Offset(x2*u,y2*u),1.7f*u,StrokeCap.Round)
                when(glyph) {
                    SettingsGlyph.APPEARANCE->{
                        drawCircle(color,8f*u,style=stroke)
                        drawArc(color,-90f,180f,true,Offset(4f*u,4f*u),Size(16f*u,16f*u))
                    }
                    SettingsGlyph.ALERTS->{
                        val path=androidx.compose.ui.graphics.Path().apply {
                            moveTo(5f*u,17f*u);lineTo(7f*u,14f*u);lineTo(7f*u,10f*u)
                            cubicTo(7f*u,3f*u,17f*u,3f*u,17f*u,10f*u)
                            lineTo(17f*u,14f*u);lineTo(19f*u,17f*u);close()
                        }
                        drawPath(path,color,style=stroke);line(10f,21f,14f,21f);line(12f,3f,12f,4f)
                    }
                    SettingsGlyph.UPLOAD->{line(12f,16f,12f,4f);line(7f,9f,12f,4f);line(12f,4f,17f,9f);line(4f,16f,4f,21f);line(4f,21f,20f,21f);line(20f,21f,20f,16f)}
                    SettingsGlyph.INFO->{drawCircle(color,9f*u,style=stroke);drawCircle(color,1f*u,Offset(12f*u,7f*u));line(12f,11f,12f,17f)}
                    SettingsGlyph.SERVER->{
                        for(y in listOf(4f,14f)) {
                            drawRoundRect(color,Offset(3f*u,y*u),Size(18f*u,6f*u),CornerRadius(1.5f*u),style=stroke)
                            drawCircle(color,.8f*u,Offset(7f*u,(y+3)*u))
                        }
                    }
                    SettingsGlyph.NETWORK->{
                        line(12f,8f,12f,12f);line(5f,12f,19f,12f)
                        line(5f,12f,5f,16f);line(19f,12f,19f,16f)
                        for((x,y) in listOf(12f to 5f,5f to 19f,19f to 19f)) {
                            drawCircle(color,3f*u,Offset(x*u,y*u),style=stroke)
                        }
                    }
                    SettingsGlyph.KEY->{drawCircle(color,4f*u,Offset(7f*u,8f*u),style=stroke);line(10f,11f,20f,21f);line(15f,16f,18f,13f);line(18f,19f,21f,16f)}
                    SettingsGlyph.FONT,SettingsGlyph.WORKSPACE,SettingsGlyph.ADVANCED,SettingsGlyph.PORT_FORWARD->Unit
                    SettingsGlyph.COMMAND->{line(9f,6f,3f,12f);line(3f,12f,9f,18f);line(15f,6f,21f,12f);line(21f,12f,15f,18f)}
                }
            }
        }
    }
}
