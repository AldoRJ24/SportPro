package com.sportpro.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import com.sportpro.app.ui.theme.pressScale
import com.sportpro.app.ui.theme.rememberHaptics
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.FilterChip as MaterialFilterChip
import androidx.compose.material3.Switch as MaterialSwitch
import androidx.compose.runtime.remember

// Los mismos controles de Material, con la microvibración de la app. Las pantallas los importan de
// aquí en lugar de androidx.compose.material3, así ningún botón importante se queda sin respuesta.

/** Botón principal (relleno): vibra y se encoge apenas al apoyar el dedo. */
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(),
    border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = rememberHaptics()
    val source = interactionSource ?: remember { MutableInteractionSource() }
    MaterialButton(
        onClick = { haptics.tap(); onClick() },
        modifier = modifier.pressScale(source, pressed = 0.97f),
        enabled = enabled, shape = shape, colors = colors, elevation = elevation, border = border,
        contentPadding = contentPadding, interactionSource = source, content = content,
    )
}

/** Filtro: un «tic» al elegirlo. */
@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    colors: SelectableChipColors = FilterChipDefaults.filterChipColors(),
) {
    val haptics = rememberHaptics()
    MaterialFilterChip(
        selected = selected, onClick = { haptics.select(); onClick() }, label = label, modifier = modifier,
        enabled = enabled, leadingIcon = leadingIcon, trailingIcon = trailingIcon, colors = colors,
    )
}

/** Interruptor: vibra distinto al encender y al apagar. */
@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = rememberHaptics()
    MaterialSwitch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { change -> { on -> haptics.toggle(on); change(on) } },
        modifier = modifier, enabled = enabled,
    )
}
