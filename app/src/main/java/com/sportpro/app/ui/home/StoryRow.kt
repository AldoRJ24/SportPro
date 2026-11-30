package com.sportpro.app.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sportpro.app.R
import com.sportpro.app.core.data.StoryBubble
import com.sportpro.app.core.data.UserContext
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright
import com.sportpro.app.ui.theme.LiveRed
import com.sportpro.app.ui.theme.pressScale
import com.sportpro.app.ui.theme.rememberHaptics

private val PhotoSize = 68.dp

/** Aro de una historia sin ver: los azules de la marca con verde cancha. */
private val StoryRing = listOf(BrandBlue, Color(0xFF22C55E), Color(0xFF7DD3FC), BrandBlueBright, BrandBlue)

/**
 * Burbujas de Inicio: primero yo (con «+» si puedo publicar) y luego las personas, clubes, equipos y
 * jugadores que sigo. Aro rojo y «EN VIVO» = está jugando; aro de colores = historia sin ver; gris
 * grueso = historia ya vista; azul fino = publicó en las últimas 24 horas.
 */
@Composable
fun StoryRow(
    ctx: UserContext?,
    stories: List<StoryBubble>,
    canPublish: Boolean,
    onMe: (StoryBubble?) -> Unit,
    onAddStory: () -> Unit,
    onStory: (StoryBubble) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "me") {
            val mine = stories.firstOrNull { it.kind == "me" }
            Bubble(name = ctx?.displayName ?: "", onClick = { onMe(mine) }, story = mine?.hasStory == true, seen = mine?.storySeen == true, badge = {
                if (canPublish) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(28.dp).clip(CircleShape).clickable(onClick = onAddStory)
                            .background(MaterialTheme.colorScheme.background).padding(2.5.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onBackground),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.post_create), tint = MaterialTheme.colorScheme.background, modifier = Modifier.size(18.dp))
                    }
                }
            }) { Avatar(ctx?.displayName ?: "?", ctx?.profile?.avatarPath, size = PhotoSize) }
        }
        items(stories.filter { it.kind != "me" }, key = { it.kind + it.id }) { s ->
            val name = s.name.orEmpty()
            val live = s.liveMatchId != null
            Bubble(
                name = name, onClick = { onStory(s) }, live = live, fresh = s.hasNew, story = s.hasStory, seen = s.storySeen,
                badge = {
                    if (live) {
                        Text(
                            stringResource(R.string.story_live),
                            color = Color.White, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 0.3.sp,
                            modifier = Modifier.align(Alignment.BottomCenter).clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.background).padding(2.dp).clip(RoundedCornerShape(5.dp))
                                .background(LiveRed).padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                },
            ) {
                if (s.kind == "team" || s.kind == "academy") TeamCrest(name, s.photo, PhotoSize) else Avatar(name, s.photo, PhotoSize)
            }
        }
    }
}

@Composable
private fun Bubble(
    name: String,
    onClick: () -> Unit,
    live: Boolean = false,
    fresh: Boolean = false,
    story: Boolean = false,
    seen: Boolean = false,
    badge: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {},
    photo: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val idle = MaterialTheme.colorScheme.outlineVariant
    val pulse: State<Float>? = if (live) {
        rememberInfiniteTransition(label = "live").animateFloat(
            0.45f, 1f, infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Reverse), label = "live",
        )
    } else {
        null
    }
    Column(
        Modifier.width(84.dp).pressScale(interaction, pressed = 0.93f)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) { haptics.select(); onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(80.dp).drawBehind {
                    // Aro: se dibuja aquí (el latido no recompone nada)
                    val w = when { live || (story && !seen) -> 3.dp.toPx(); story || fresh -> 2.dp.toPx(); else -> 1.dp.toPx() }
                    val r = size.minDimension / 2 - w / 2
                    when {
                        live -> drawCircle(LiveRed, r, alpha = pulse?.value ?: 1f, style = Stroke(w))
                        story && !seen -> drawCircle(Brush.sweepGradient(StoryRing), r, style = Stroke(w))
                        story -> drawCircle(idle, r, style = Stroke(w))
                        fresh -> drawCircle(Brush.linearGradient(listOf(BrandBlue, BrandBlueBright, Color(0xFF7DD3FC))), r, style = Stroke(w))
                        else -> drawCircle(idle, r, style = Stroke(w))
                    }
                },
            )
            photo()
            badge()
        }
        Spacer(Modifier.height(4.dp))
        Text(
            name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            color = if (live) LiveRed else MaterialTheme.colorScheme.onSurface,
        )
    }
}
