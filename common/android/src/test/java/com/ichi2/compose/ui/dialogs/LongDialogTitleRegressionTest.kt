// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.compose.ui.dialogs

import android.content.Context
import android.graphics.Rect
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.ichi2.compose.ui.preview.AnkiDroidPreview
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w640dp-h320dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LongDialogTitleRegressionTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `long title leaves a readable confirmation message`() {
        RuntimeEnvironment.setFontScale(2f)
        val title = "Delete this item and all its children permanently from the collection"
        val message = "This action cannot be undone."
        lateinit var context: Context
        compose.setContent {
            AnkiDroidPreview {
                context = LocalContext.current
                MessageDialog(title, message, "Delete", {}, {})
            }
        }
        val bounds = compose.onNodeWithText(message).fetchSemanticsNode().boundsInWindow
        val width =
            compose
                .onNode(isDialog())
                .fetchSemanticsNode()
                .boundsInRoot.width
                .toInt()
        lateinit var native: AlertDialog
        compose.runOnIdle {
            native =
                AlertDialog
                    .Builder(context)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton("Delete", null)
                    .setNegativeButton("Cancel", null)
                    .show()
            native.window!!.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        }
        compose.runOnIdle {
            try {
                val nativeMessage = native.findViewById<TextView>(android.R.id.message)!!
                val visibleNativeMessage = Rect()
                assertTrue(nativeMessage.getGlobalVisibleRect(visibleNativeMessage))
                assertTrue(visibleNativeMessage.height() >= nativeMessage.lineHeight)
                assertTrue(bounds.height >= nativeMessage.lineHeight, "Confirmation message is hidden: $bounds")
            } finally {
                native.dismiss()
            }
        }
    }
}
