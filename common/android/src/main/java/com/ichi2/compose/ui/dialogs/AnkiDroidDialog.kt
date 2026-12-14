// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.compose.ui.dialogs

import android.os.Build
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.ichi2.anki.common.android.R
import androidx.appcompat.R as AppCompatR
import com.google.android.material.R as MaterialR

/**
 * A [BasicAlertDialog] whose content renders inline in Compose previews.
 *
 * Callers supply the card's styling and any action buttons, which appear in both modes.
 * [modifier] applies to the content container; [properties] and [onDismissRequest] configure
 * the dialog window at runtime.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnkiDroidDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    val typography = dialogTypography()
    // Preserve TextView's legacy line-height path instead of inheriting Compose's default.
    if (LocalInspectionMode.current) {
        // TODO: Preview the surrounding dialog window, including its scrim, positioning and system UI.
        // Match BasicAlertDialog's content constraints, including caller overrides.
        Box(
            modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp).sizeIn(minWidth = 280.dp, maxWidth = 560.dp),
            propagateMinConstraints = true,
        ) {
            MaterialTheme(typography = typography) {
                CompositionLocalProvider(LocalTextStyle provides typography.bodyLarge.copy(lineHeightStyle = null), content = content)
            }
        }
    } else {
        BasicAlertDialog(
            onDismissRequest = onDismissRequest,
            modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            properties = properties,
        ) {
            val window = (LocalView.current.parent as DialogWindowProvider).window
            // A slide here competes with initial field focus and keyboard positioning.
            SideEffect {
                if (window.attributes.windowAnimations != R.style.Animation_AnkiDroidDialog) {
                    window.setWindowAnimations(R.style.Animation_AnkiDroidDialog)
                }
                if (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.R &&
                    !properties.usePlatformDefaultWidth &&
                    properties.decorFitsSystemWindows &&
                    window.attributes.height != MATCH_PARENT
                ) {
                    // Compose's WRAP_CONTENT height calculation mixes screen and window coordinates
                    // in split screen before API 30. Let the window constrain the height instead.
                    window.setLayout(window.attributes.width, MATCH_PARENT)
                }
            }
            MaterialTheme(typography = typography) {
                CompositionLocalProvider(LocalTextStyle provides typography.bodyLarge.copy(lineHeightStyle = null), content = content)
            }
        }
    }
}

/** Insets inside the card, matching the View dialog title and action panels. */
@Composable
fun ankiDroidDialogContentPadding(): PaddingValues =
    PaddingValues(
        start = 24.dp,
        top = dimensionResource(AppCompatR.dimen.abc_dialog_padding_top_material),
        end = 24.dp,
        bottom = dimensionResource(MaterialR.dimen.m3_alert_dialog_action_bottom_padding),
    )

/**
 * Keeps the title and actions visible while the body scrolls when there is enough space.
 * If the body would be shorter than [minimumBodyHeight], the whole card can scroll.
 * The [preferredMinimumBodyHeight] can shrink if the body fits in the available space.
 * Each slot emits one layout child, or no child for an omitted title.
 */
@Composable
fun AnkiDroidDialogLayout(
    body: @Composable () -> Unit,
    actions: @Composable () -> Unit,
    title: @Composable () -> Unit = {},
    minimumBodyHeight: Dp = 0.dp,
    preferredMinimumBodyHeight: Dp = 0.dp,
) {
    BoxWithConstraints(Modifier.padding(ankiDroidDialogContentPadding()), propagateMinConstraints = true) {
        val viewportHeight = constraints.maxHeight
        val scroll = rememberScrollState()
        Layout(
            contents = listOf(title, body, actions),
            modifier = Modifier.verticalScroll(scroll, enabled = scroll.maxValue > 0),
        ) { (titles, bodies, actionRows), constraints ->
            val childConstraints = constraints.copy(minHeight = 0)
            val actions = actionRows.single().measure(childConstraints)
            val preferredHeight = preferredMinimumBodyHeight.roundToPx()
            val maxTitleHeight = viewportHeight - actions.height - preferredHeight
            val titleHeightLimit = if (maxTitleHeight >= preferredHeight) maxTitleHeight else viewportHeight
            val title = titles.singleOrNull()?.measure(childConstraints.copy(maxHeight = titleHeightLimit))
            val titleHeight = title?.height ?: 0
            val remainingHeight = (viewportHeight - actions.height - titleHeight).coerceAtLeast(0)
            val bodyContent = bodies.single()
            val bodyNeedsMoreSpace =
                remainingHeight < preferredHeight && bodyContent.minIntrinsicHeight(childConstraints.maxWidth) > remainingHeight
            val bodyHeight =
                if (remainingHeight < minimumBodyHeight.roundToPx() || bodyNeedsMoreSpace) viewportHeight else remainingHeight
            val body = bodyContent.measure(childConstraints.copy(minHeight = minOf(preferredHeight, bodyHeight), maxHeight = bodyHeight))
            layout(constraints.maxWidth, titleHeight + body.height + actions.height) {
                title?.placeRelative(0, 0)
                body.placeRelative(0, titleHeight)
                actions.placeRelative(0, titleHeight + body.height)
            }
        }
    }
}

/** View dialog actions: end aligned, with confirmation above dismissal when stacked. */
@Composable
fun AnkiDroidDialogButtons(
    confirmText: String,
    dismissText: String,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    confirmEnabled: Boolean = true,
) {
    val topPadding = dimensionResource(MaterialR.dimen.m3_alert_dialog_action_top_padding)
    val spacing = dimensionResource(MaterialR.dimen.m3_btn_dialog_btn_spacing)
    val minWidth = dimensionResource(MaterialR.dimen.m3_btn_dialog_btn_min_width)
    val inset = dimensionResource(MaterialR.dimen.m3_btn_inset)
    val buttonPadding =
        PaddingValues(
            start = dimensionResource(MaterialR.dimen.m3_btn_text_btn_padding_left),
            top = dimensionResource(MaterialR.dimen.m3_btn_padding_top) + inset,
            end = dimensionResource(MaterialR.dimen.m3_btn_text_btn_padding_right),
            bottom = dimensionResource(MaterialR.dimen.m3_btn_padding_bottom) + inset,
        )
    Layout(
        modifier = Modifier.fillMaxWidth().padding(top = topPadding),
        content = {
            TextButton(
                onClick = onDismissRequest,
                modifier = Modifier.sizeIn(minWidth = minWidth, minHeight = 48.dp),
                contentPadding = buttonPadding,
            ) { Text(dismissText) }
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.sizeIn(minWidth = minWidth, minHeight = 48.dp),
                contentPadding = buttonPadding,
                enabled = confirmEnabled,
            ) { Text(confirmText) }
        },
    ) { children, constraints ->
        val buttonConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val dismiss = children[0].measure(buttonConstraints)
        val confirm = children[1].measure(buttonConstraints)
        val gap = spacing.roundToPx()
        // Both View actions have a start margin, including the first action.
        val stacked = dismiss.width + confirm.width + 2 * gap > constraints.maxWidth
        val height = if (stacked) confirm.height + dismiss.height else maxOf(confirm.height, dismiss.height)
        layout(constraints.maxWidth, height) {
            if (stacked) {
                confirm.placeRelative(constraints.maxWidth - confirm.width, 0)
                dismiss.placeRelative(constraints.maxWidth - dismiss.width, confirm.height)
            } else {
                dismiss.placeRelative(constraints.maxWidth - confirm.width - gap - dismiss.width, (height - dismiss.height) / 2)
                confirm.placeRelative(constraints.maxWidth - confirm.width, (height - confirm.height) / 2)
            }
        }
    }
}
