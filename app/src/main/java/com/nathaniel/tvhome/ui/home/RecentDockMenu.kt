package com.nathaniel.tvhome.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nathaniel.tvhome.media.RecentItem
import com.nathaniel.tvhome.ui.components.FocusSpring
import com.nathaniel.tvhome.ui.components.GlassButton
import com.nathaniel.tvhome.ui.components.GlassSurface
import com.nathaniel.tvhome.ui.components.tvClickable
import com.nathaniel.tvhome.ui.theme.GlassSpec
import com.nathaniel.tvhome.ui.theme.Scenic

@Composable
internal fun RecentDockMenu(
    title: String,
    items: List<RecentItem>,
    message: String?,
    action: (() -> Unit)?,
    onItemClick: (RecentItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassSurface(
        shape = RoundedCornerShape(20.dp),
        elevation = 18.dp,
        background = GlassSpec.DockBackground,
        borderAlpha = GlassSpec.DockBorderAlpha,
        strongBlur = true,
        shadowAlpha = GlassSpec.DockShadowAlpha,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(title, style = Scenic.Caption.copy(fontSize = 14.sp))
            if (message != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(message, style = Scenic.Caption.copy(fontSize = 13.sp), modifier = Modifier.width(280.dp))
                    if (action != null) GlassButton("Allow", onClick = action, height = 36.dp, textSize = 13.sp)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items.forEach { item ->
                        RecentCard(item, onClick = { onItemClick(item) })
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentCard(item: RecentItem, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, FocusSpring, label = "recentFocus")
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.width(100.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).border(1.dp, Color.White.copy(alpha = if (focused) 0.9f else 0.18f), shape)
            .background(Color.White.copy(alpha = if (focused) 0.18f else 0.06f))
            .tvClickable(interaction, onClick = onClick).padding(6.dp),
    ) {
        Box(Modifier.size(88.dp, 56.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.28f)), contentAlignment = Alignment.Center) {
            if (item.artwork != null) {
                Image(item.artwork, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            } else {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.65f))
            }
        }
        Text(item.title, style = Scenic.Caption.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (item.subtitle.isNotBlank()) {
            Text(item.subtitle, style = Scenic.Caption.copy(fontSize = 10.sp, color = Color.White.copy(alpha = 0.7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
