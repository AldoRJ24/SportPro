package com.sportpro.app.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sportpro.app.R
import com.sportpro.app.core.data.AcademyRef
import com.sportpro.app.core.data.Membership
import com.sportpro.app.core.data.TeamRef
import com.sportpro.app.core.data.UserContext
import com.sportpro.app.ui.components.EmptyState
import com.sportpro.app.ui.components.Pill
import com.sportpro.app.ui.components.TeamCrest
import com.sportpro.app.ui.components.TeamName
import com.sportpro.app.ui.components.roleLabel
import com.sportpro.app.ui.theme.BrandBlue
import com.sportpro.app.ui.theme.BrandBlueBright

/** Cómo se ve cada cargo: icono, color y qué se puede hacer con él. */
private class RoleLook(val icon: Painter, val tint: Color, val about: Int)

@Composable
private fun roleLook(role: String): RoleLook = when (role) {
    "adm" -> RoleLook(painterResource(R.drawable.ic_shield), Color(0xFFFF9F0A), R.string.roles_about_adm)
    "dt" -> RoleLook(painterResource(R.drawable.ic_ev_whistle), Color(0xFF30B0C7), R.string.roles_about_dt)
    "pad" -> RoleLook(rememberVectorPainter(Icons.Rounded.Face), Color(0xFF34C759), R.string.roles_about_pad)
    else -> RoleLook(painterResource(R.drawable.ic_ev_ball), BrandBlue, R.string.roles_about_jug)
}

/** Un club con todos mis cargos en él (una persona puede ser administradora y entrenadora a la vez). */
private class ClubRoles(val id: String, val club: AcademyRef?, val roles: List<String>, val teams: List<TeamRef>)

private fun clubRoles(ctx: UserContext?): List<ClubRoles> {
    val order = listOf("adm", "dt", "pad", "jug")
    return ctx?.memberships.orEmpty().filter { it.status == "active" }.groupBy(Membership::academyId).map { (id, list) ->
        ClubRoles(
            id, list.firstNotNullOfOrNull { it.academy }, list.map { it.role }.distinct().sortedBy { order.indexOf(it) },
            // Los equipos donde soy entrenador (un administrador gestiona todos: no se listan uno por uno)
            ctx?.managedTeams.orEmpty().filter { it.academyId == id && it.id in ctx?.staffTeamIds.orEmpty() },
        )
    }.sortedBy { it.club?.name }
}

/** «Mis academias y roles»: una tarjeta por club, con su escudo, mis cargos y los equipos que dirijo. */
internal fun LazyListScope.rolesPage(ctx: UserContext?, onOpenAcademy: (String) -> Unit, onOpenTeam: (String) -> Unit) {
    val clubs = clubRoles(ctx)
    if (ctx?.isPlatformAdmin == true) item(key = "super") { SuperadminCard() }
    if (clubs.isEmpty() && ctx?.isPlatformAdmin != true) {
        item { EmptyState(stringResource(R.string.pm_roles_empty), stringResource(R.string.pm_roles_empty_sub)) }
    }
    if (clubs.isNotEmpty()) {
        item(key = "count") {
            Text(
                if (clubs.size == 1) stringResource(R.string.roles_one_club) else stringResource(R.string.roles_many_clubs, clubs.size),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
            )
        }
    }
    items(clubs, key = { it.id }) { ClubCard(it, onOpenAcademy, onOpenTeam) }
}

@Composable
private fun ClubCard(c: ClubRoles, onOpenAcademy: (String) -> Unit, onOpenTeam: (String) -> Unit) {
    val name = c.club?.name ?: stringResource(R.string.profile_mi_academia)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        // Club: tocarlo abre su perfil
        Row(Modifier.fillMaxWidth().clickable { onOpenAcademy(c.id) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            TeamCrest(name, c.club?.crestPath, 54.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TeamName(name, id = c.id, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                    if (c.club?.status == "verified") {
                        Spacer(Modifier.width(6.dp))
                        Pill("✓", MaterialTheme.colorScheme.primary)
                    }
                }
                c.club?.city?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
        }
        Line(16.dp)
        c.roles.forEachIndexed { i, role ->
            val look = roleLook(role)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(look.tint), contentAlignment = Alignment.Center) {
                    Icon(look.icon, null, tint = Color.White, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(roleLabel(role), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(look.about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (i < c.roles.lastIndex) Line(68.dp)
        }
        if (c.teams.isNotEmpty()) {
            Line(16.dp)
            Text(
                stringResource(R.string.roles_my_teams), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp),
            )
            c.teams.forEach { t ->
                Row(Modifier.fillMaxWidth().clickable { onOpenTeam(t.id) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TeamCrest(t.name, t.crestPath, 38.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(t.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    t.category?.takeIf { it.isNotBlank() }?.let { Pill(it, MaterialTheme.colorScheme.primary) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SuperadminCard() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(BrandBlue, BrandBlueBright))).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(54.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Star, null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(stringResource(R.string.profile_superadmin), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.roles_about_super), color = Color.White.copy(alpha = 0.86f), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Line(start: androidx.compose.ui.unit.Dp) =
    Spacer(Modifier.padding(start = start).fillMaxWidth().height(0.5.dp).background(MaterialTheme.colorScheme.outlineVariant))
