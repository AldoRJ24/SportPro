package com.sportpro.app.ui.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.sportpro.app.core.data.PersonHit
import com.sportpro.app.core.data.TagHit
import com.sportpro.app.core.data.TextToken
import com.sportpro.app.core.data.currentToken
import com.sportpro.app.core.data.replaceCurrentToken
import com.sportpro.app.core.data.splitTokens
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.navigation.LocalAppContainer
import kotlinx.coroutines.delay

/** Texto con @menciones y #hashtags tocables. */
@Composable
fun RichText(
    text: String,
    onMention: (String) -> Unit,
    onTag: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = Int.MAX_VALUE,
) {
    val color = MaterialTheme.colorScheme.primary
    val rich: AnnotatedString = remember(text, color) {
        val link = TextLinkStyles(SpanStyle(color = color, fontWeight = FontWeight.Medium))
        buildAnnotatedString {
            splitTokens(text).forEach { t ->
                when (t) {
                    is TextToken.Plain -> append(t.text)
                    is TextToken.Mention -> withLink(LinkAnnotation.Clickable("m:" + t.username, link) { onMention(t.username) }) { append("@" + t.username) }
                    is TextToken.Tag -> withLink(LinkAnnotation.Clickable("t:" + t.tag, link) { onTag(t.tag) }) { append("#" + t.tag) }
                }
            }
        }
    }
    Text(rich, modifier = modifier, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/**
 * Sugerencias mientras se escribe «@…» o «#…» al final del texto. Tocar una la completa.
 */
@Composable
fun TokenSuggestions(text: String, onText: (String) -> Unit, modifier: Modifier = Modifier) {
    val container = LocalAppContainer.current
    val token = currentToken(text)
    var people by remember { mutableStateOf<List<PersonHit>>(emptyList()) }
    var tags by remember { mutableStateOf<List<TagHit>>(emptyList()) }
    LaunchedEffect(token) {
        if (token == null) {
            people = emptyList()
            tags = emptyList()
            return@LaunchedEffect
        }
        delay(220)   // espera a que deje de teclear
        if (token.startsWith("@")) {
            tags = emptyList()
            people = if (token.length < 3) emptyList() else runCatching { container.profiles.searchPeople(token) }.getOrDefault(emptyList())
        } else {
            people = emptyList()
            tags = runCatching { container.profiles.searchTags(token) }.getOrDefault(emptyList())
        }
    }
    AnimatedVisibility(people.isNotEmpty() || tags.isNotEmpty(), modifier) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            people.forEach { p ->
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { onText(replaceCurrentToken(text, "@" + p.username)) }.padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p.name, p.photo, 28.dp)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(p.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        Text("@" + p.username, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
            tags.forEach { t ->
                Text(
                    "#" + t.tag,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { onText(replaceCurrentToken(text, "#" + t.tag)) }.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}
