package com.nocturne.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect

/**
 * Liquid glass: frosted translucent surfaces with real backdrop blur
 * (Haze / RenderEffect, API 31+; graceful translucent fallback below),
 * specular edge highlight, soft inner glow — floating over AMOLED black.
 */

fun glassBorderBrush(alpha: Float = 0.4f): Brush = Brush.linearGradient(
    // Thick-slab edge light: bright specular top-left, fading down the sides,
    // a soft bounce of light along the bottom edge.
    colors = listOf(
        Color.White.copy(alpha = alpha),
        Color.White.copy(alpha = alpha * 0.35f),
        Color.White.copy(alpha = alpha * 0.10f),
        Color.White.copy(alpha = alpha * 0.30f)
    ),
    start = Offset(0f, 0f),
    end = Offset(500f, 900f)
)

fun glassFillBrush(tint: Color = Color.White): Brush = Brush.verticalGradient(
    // Inner depth of a thick slab: lit top face, deep body, dark base shadow.
    colors = listOf(
        tint.copy(alpha = 0.20f),
        tint.copy(alpha = 0.08f),
        tint.copy(alpha = 0.04f),
        Color.Black.copy(alpha = 0.18f)
    )
)

@Composable
fun Modifier.glass(
    hazeState: HazeState?,
    shape: Shape = RoundedCornerShape(24.dp),
    tint: Color = Color(0xFF131B15),
    blurRadius: Dp = 38.dp,
    borderAlpha: Float = 0.42f,
    elevation: Dp = 18.dp
): Modifier {
    var m = this
        .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
        .clip(shape)
    m = if (hazeState != null) {
        m.hazeEffect(state = hazeState) {
            style = HazeStyle(
                backgroundColor = tint,
                // Vibrancy: saturated tint so colours behind the slab glow
                // through like real thick glass, not grey frost.
                tint = dev.chrisbanes.haze.HazeTint(tint.copy(alpha = 0.55f)),
                blurRadius = blurRadius,
                noiseFactor = 0.06f
            )
        }
    } else {
        m.background(tint.copy(alpha = 0.82f))
    }
    return m
        .background(glassFillBrush())
        // Specular top edge — the bright line where light catches the slab.
        .background(
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.16f),
                    Color.Transparent
                ),
                startY = 0f,
                endY = 90f
            )
        )
        .border(1.dp, glassBorderBrush(borderAlpha), shape)
}

@Composable
fun GlassCard(
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .glass(hazeState, shape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
    ) { content() }
}

/** Ambient colour glow that lives behind glass (album art colours bleeding through). */
@Composable
fun AmbientGlow(
    accent: Color,
    modifier: Modifier = Modifier,
    secondary: Color? = null
) {
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.20f), Color.Transparent),
                        center = Offset(300f, 200f),
                        radius = 900f
                    )
                )
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf((secondary ?: accent).copy(alpha = 0.11f), Color.Transparent),
                        center = Offset(900f, 1400f),
                        radius = 1000f
                    )
                )
        )
    }
}

@Composable
fun Artwork(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    iconSize: Dp = 24.dp
) {
    Box(
        modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF1C2620), Color(0xFF0C120E))
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape),
        contentAlignment = Alignment.Center
    ) {
        if (url.isNullOrEmpty()) {
            Icon(
                Icons.Filled.MusicNote, contentDescription = null,
                tint = NocturneColors.TextTertiary, modifier = Modifier.size(iconSize)
            )
        } else {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = NocturneColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (actionText != null && onAction != null) {
            Text(
                actionText,
                style = MaterialTheme.typography.labelMedium,
                color = LocalAccent.current,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { onAction() }.padding(4.dp)
            )
        }
    }
}

@Composable
fun LoadingShimmer(modifier: Modifier = Modifier, rows: Int = 6) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.35f, targetValue = 0.75f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "shimmerAlpha"
    )
    Column(modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(rows) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.07f * alpha + 0.03f))
                )
                Spacer(Modifier.width(14.dp))
                Column {
                    Box(
                        Modifier.fillMaxWidth(0.65f).height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color.White.copy(alpha = 0.09f * alpha + 0.03f))
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth(0.4f).height(11.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.06f * alpha + 0.02f))
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(72.dp).clip(CircleShape)
                .background(glassFillBrush())
                .border(1.dp, glassBorderBrush(0.25f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.MusicNote, contentDescription = null,
                tint = LocalAccent.current, modifier = Modifier.size(32.dp)
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = NocturneColors.TextPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle, style = MaterialTheme.typography.bodyMedium,
            color = NocturneColors.TextSecondary
        )
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            GlassPillButton(text = actionText, onClick = onAction)
        }
    }
}

@Composable
fun ErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit
) {
    EmptyState(
        title = "Something went wrong",
        subtitle = message,
        modifier = modifier,
        actionText = "Try again",
        onAction = onRetry
    )
}

@Composable
fun GlassPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true
) {
    val accent = LocalAccent.current
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (filled) Brush.horizontalGradient(listOf(accent, accent.copy(alpha = 0.75f)))
                else glassFillBrush()
            )
            .border(1.dp, glassBorderBrush(0.4f), RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 22.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (filled) Color.White else NocturneColors.TextPrimary
        )
    }
}

@Composable
fun rememberHaze(): HazeState = remember { HazeState() }
