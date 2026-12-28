// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.deck_config.DeckConfig
import anki.deck_config.DeckConfigsForUpdate
import com.google.protobuf.ByteString
import com.ichi2.anki.RwkvModels.ImportError
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class RwkvModelsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `import rejects non-content URIs before opening them`() {
        val result = RwkvModels.importModel(ApplicationProvider.getApplicationContext(), "file:///weights.f32.bin".toUri())
        assertEquals(ImportError.UNREADABLE, result)
    }

    @Test
    fun `truncated oversized and wrong models cannot replace an installed file`() {
        val existing = temp.newFile(RwkvModels.Model.CURVE.fileName)
        existing.writeText("previous file")
        val cases =
            listOf(
                0 to ImportError.WRONG_SIZE,
                1_351_553 to ImportError.WRONG_SIZE, // SM113
                1_354_625 to ImportError.WRONG_CHECKSUM,
                1_354_626 to ImportError.WRONG_SIZE,
            )
        for ((size, expected) in cases) {
            val input = ByteArray(size).inputStream()
            assertEquals(expected, RwkvModels.install(input, temp.root))
            assertEquals("previous file", existing.readText())
            assertEquals(listOf(existing), temp.root.listFiles()?.toList())
        }
    }

    @Test
    fun `an unbounded provider is read only up to the expected size plus one byte`() {
        val input = ByteArray(2_000_000).inputStream()
        assertEquals(ImportError.WRONG_SIZE, RwkvModels.identify(input))
        assertEquals(2_000_000 - 1_354_626, input.available())
    }

    @Test
    fun `model requirements follow active FSRS presets`() {
        val curve = preset("""{"jschoreels.rwkv":{"rwkv_review_enabled":true}}""")
        val instant = preset("""{"jschoreels.rwkv":{"rwkv_review_instant_order_enabled":true}}""")
        val data = DeckConfigsForUpdate.newBuilder().setFsrs(true).addAllConfig(curve)
        assertEquals(setOf(RwkvModels.Model.CURVE), RwkvModels.required(data.build()))
        data.addAllConfig(instant)
        assertEquals(RwkvModels.Model.entries.toSet(), RwkvModels.required(data.build()))
        assertTrue(RwkvModels.required(data.setFsrs(false).build()).isEmpty())
    }

    @Test
    fun `inactive unknown and malformed presets do not request models`() {
        val data =
            DeckConfigsForUpdate
                .newBuilder()
                .setFsrs(true)
                .addAllConfig(preset("""{"jschoreels.rwkv":{"rwkv_review_enabled":true}}""", 0))
                .addAllConfig(preset("""{"other":{"rwkv_review_enabled":true}}"""))
                .addAllConfig(preset("broken"))
                .build()
        assertTrue(RwkvModels.required(data).isEmpty())
    }

    private fun preset(
        other: String,
        count: Int = 1,
    ): DeckConfigsForUpdate.ConfigWithExtra =
        DeckConfigsForUpdate.ConfigWithExtra
            .newBuilder()
            .setUseCount(count)
            .setConfig(DeckConfig.newBuilder().setConfig(DeckConfig.Config.newBuilder().setOther(ByteString.copyFromUtf8(other))))
            .build()
}
