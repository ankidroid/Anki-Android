// SPDX-License-Identifier: GPL-3.0-or-later
// SPDX-FileCopyrightText: Copyright (c) 2026 Ashish Yadav <mailtoashish693@gmail.com>

package com.ichi2.anki

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.dialogs.viewmodel.play
import com.ichi2.anki.libanki.TTSTag
import com.ichi2.anki.libanki.TtsPlayer.TtsCompletionStatus
import com.ichi2.anki.libanki.TtsVoiceMatch
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

/** Test for [AndroidTtsPlayer] */
@RunWith(AndroidJUnit4::class)
class AndroidTtsPlayerTest {
    @Test
    fun `locale fallback respects engine preference order`() {
        val first = AndroidTtsVoice(fakeVoice("first", Locale.FRANCE), ENGINE_A)
        val second = AndroidTtsVoice(fakeVoice("second", Locale.FRANCE), ENGINE_B)

        for (voices in listOf(listOf(first, second), listOf(second, first))) {
            val player = AndroidTtsPlayer(voices)
            assertThat(player.voiceForTag(frenchTag()), equalTo(TtsVoiceMatch(voices.first(), rank = -100)))
        }
    }

    @Test
    fun `unavailable voices follow installed voices with engine order preserved in both groups`() {
        val installedB = AndroidTtsVoice(fakeVoice("installed-b", Locale.FRANCE), ENGINE_B)
        val unavailableB = AndroidTtsVoice(fakeVoice("unavailable-b", Locale.FRANCE, installed = false), ENGINE_B)
        val installedA = AndroidTtsVoice(fakeVoice("installed-a", Locale.FRANCE), ENGINE_A)
        val unavailableA = AndroidTtsVoice(fakeVoice("unavailable-a", Locale.FRANCE, installed = false), ENGINE_A)
        val installedC = AndroidTtsVoice(fakeVoice("installed-c", Locale.FRANCE), ENGINE_C)
        val unavailableC = AndroidTtsVoice(fakeVoice("unavailable-c", Locale.FRANCE, installed = false), ENGINE_C)
        val player = AndroidTtsPlayer(listOf(unavailableB, installedB, unavailableA, installedA, unavailableC, installedC))

        assertThat(player.voices(), equalTo(listOf(installedB, installedA, installedC, unavailableB, unavailableA, unavailableC)))
        assertThat(player.voiceForTag(frenchTag()), equalTo(TtsVoiceMatch(installedB, rank = -100)))
    }

    @Test
    fun `locale fallback uses another engine when the default lacks the language`() {
        val french = AndroidTtsVoice(fakeVoice("french", Locale.FRANCE), ENGINE_A)
        val english = AndroidTtsVoice(fakeVoice("english", Locale.US), ENGINE_B)
        val player = AndroidTtsPlayer(listOf(english, french))

        assertThat(player.voiceForTag(frenchTag()), equalTo(TtsVoiceMatch(french, rank = -100)))
    }

    @Test
    fun `installed voice from another engine precedes unavailable default engine voice`() {
        val installed = AndroidTtsVoice(fakeVoice("installed", Locale.FRANCE), ENGINE_A)
        val unavailable = AndroidTtsVoice(fakeVoice("unavailable", Locale.FRANCE, installed = false), ENGINE_B)
        val player = AndroidTtsPlayer(listOf(unavailable, installed))

        assertThat(player.voiceForTag(frenchTag()), equalTo(TtsVoiceMatch(installed, rank = -100)))
    }

    @Test
    fun `explicit voice from another engine takes precedence over the default engine`() {
        val requested = AndroidTtsVoice(fakeVoice("requested", Locale.FRANCE), ENGINE_A)
        val preferred = AndroidTtsVoice(fakeVoice("preferred", Locale.FRANCE), ENGINE_B)
        val player = AndroidTtsPlayer(listOf(preferred, requested))

        assertThat(player.voiceForTag(frenchTag(requested.name)), equalTo(TtsVoiceMatch(requested, rank = 0)))
        assertThat(player.voiceForTag(frenchTag("missing")), equalTo(TtsVoiceMatch(preferred, rank = -100)))
    }

    @Test
    fun `network timeout is reported with its specific error code`() {
        val error = AndroidTtsError.fromErrorCode(TextToSpeech.ERROR_NETWORK_TIMEOUT)

        assertThat(error.developerString, equalTo("ERROR_NETWORK_TIMEOUT"))
    }

    @Test
    fun `locale fallback prefers the first installed voice`() {
        val unavailable = frenchVoice("unavailable", installed = false)
        val first = frenchVoice("first")
        val second = frenchVoice("second")
        val player = AndroidTtsPlayer(listOf(unavailable, first, second))

        assertThat(player.voiceForTag(frenchTag()), equalTo(TtsVoiceMatch(first, rank = -100)))
    }

    @Test
    fun `locale fallback keeps the first unavailable voice when no matching voice is installed`() {
        val first = frenchVoice("first", installed = false)
        val second = frenchVoice("second", installed = false)
        val english = AndroidTtsVoice(fakeVoice("english", Locale.US), ENGINE_A)
        val player = AndroidTtsPlayer(listOf(first, english, second))

        assertThat(player.voiceForTag(frenchTag()), equalTo(TtsVoiceMatch(first, rank = -100)))
    }

    @Test
    fun `requested voice order takes precedence over availability`() {
        val installed = frenchVoice("installed")
        val unavailable = frenchVoice("unavailable", installed = false)
        val player = AndroidTtsPlayer(listOf(installed, unavailable))
        val tag = frenchTag("missing", unavailable.name, installed.name)

        assertThat(player.voiceForTag(tag), equalTo(TtsVoiceMatch(unavailable, rank = -1)))
    }

    @Test
    fun `unmatched requested voices fall back to an installed voice`() {
        val unavailable = frenchVoice("unavailable", installed = false)
        val installed = frenchVoice("installed")
        val player = AndroidTtsPlayer(listOf(unavailable, installed))

        assertThat(player.voiceForTag(frenchTag("missing")), equalTo(TtsVoiceMatch(installed, rank = -100)))
    }

    @Test
    fun `no match when no voice shares the language`() {
        val english = AndroidTtsVoice(fakeVoice("english", Locale.US), ENGINE_A)
        val player = AndroidTtsPlayer(listOf(english))

        assertThat(player.voiceForTag(frenchTag()), nullValue())
    }

    @Test
    fun `no match when there are no voices`() {
        val player = AndroidTtsPlayer(emptyList())

        assertThat(player.voiceForTag(frenchTag()), nullValue())
    }

    /**
     * Issue 23809: an engine may use ':' in a voice name, which is the field separator in
     * `{{tts LANG voices=NAME:Field}}`, so the name we expose must not contain one.
     */
    @Test
    fun `a voice name is safe to paste into a template`() {
        val voice = frenchVoice("kokoro-direct-v1_0:jm_kumo")

        assertThat(voice.name, equalTo("$ENGINE_A-kokoro-direct-v1_0~3Ajm_kumo"))
        assertThat(voice.toString(), equalTo("{{tts fr_FR voices=$ENGINE_A-kokoro-direct-v1_0~3Ajm_kumo}}"))
    }

    /**
     * Each of these was checked by rendering `{{tts de_DE voices=<name>:Front}}` through the
     * backend: ':' and whitespace stop a tts tag being produced at all, '"' makes the
     * `[anki:tts]` markup render literally, a doubled '}' makes the template report a problem,
     * and ',' splits the name so the voice is never found. ']' is the worst of them: the tag
     * still parses, so the card shows a play button which speaks the remainder of the name as
     * part of the text, in whichever voice the language falls back to.
     *
     * '}' is the exception: a single one away from the end renders correctly, and only a
     * doubled '}' ends the tag. It is replaced anyway, so that the result does not depend on
     * where in the name it appears.
     */
    @Test
    fun `a voice name replaces the other characters a template reads as structure`() {
        assertThat(frenchVoice("a,b").name, equalTo("$ENGINE_A-a~2Cb"))
        assertThat(frenchVoice("a b").name, equalTo("$ENGINE_A-a~20b"))
        assertThat(frenchVoice("a\tb").name, equalTo("$ENGINE_A-a~09b"))
        assertThat(frenchVoice("a]b").name, equalTo("$ENGINE_A-a~5Db"))
        assertThat(frenchVoice("a\"b").name, equalTo("$ENGINE_A-a~22b"))
        assertThat(frenchVoice("a}b").name, equalTo("$ENGINE_A-a~7Db"))
    }

    /**
     * '{' cannot end a tag, and rendering a voice named with it produces the correct tts tag,
     * so it is deliberately kept rather than replaced: the name stays closer to the one the
     * engine reports.
     */
    @Test
    fun `a voice name keeps a character which parses correctly`() {
        assertThat(frenchVoice("a{b").name, equalTo("$ENGINE_A-a{b"))
    }

    /**
     * Sanitising ':' while leaving ']' alone turned a visible failure into a silent one: the
     * name `a:b]c` produced no tts tag before, but once ':' became '_' the tag parsed as
     * `voices=[engine-a_b]` with the leftover `c]` spoken as part of the card's text. Every
     * character which ends a tag has to be replaced together with ':', not after it.
     */
    @Test
    fun `a voice name mixing a sanitized and an unsanitized character is still safe`() {
        assertThat(frenchVoice("a:b]c").name, equalTo("$ENGINE_A-a~3Ab~5Dc"))
    }

    /** Templates written before the names were made safe keep working. See issue 23809. */
    @Test
    fun `a requested voice matches the name an engine reports as well as the safe one`() {
        val voice = frenchVoice("kokoro-direct-v1_0:jm_kumo")
        val player = AndroidTtsPlayer(listOf(voice, frenchVoice("other")))

        assertThat(player.voiceForTag(frenchTag(voice.name)), equalTo(TtsVoiceMatch(voice, rank = 0)))
        assertThat(
            player.voiceForTag(frenchTag("$ENGINE_A-kokoro-direct-v1_0:jm_kumo")),
            equalTo(TtsVoiceMatch(voice, rank = 0)),
        )
    }

    /**
     * Encoding an unsafe character can still give two voices of one engine the same exposed name,
     * when one engine reports a name which already reads as another's encoded form: `a:b` is
     * exposed as `engine-a~3Ab`, which is also the name of a voice the engine really calls
     * `a~3Ab`. A template naming `engine-a~3Ab` was written for the latter, so it has to keep
     * selecting it however the engine happens to order its voices.
     *
     * Both orders are checked because the bug this guards against was invisible in one of them:
     * `voiceForTag` returned the first voice that accepted the name, so the test only passed
     * while the voice that owns the name happened to come first.
     */
    @Test
    fun `an ambiguous name selects the voice which owns it, whatever the order`() {
        for (order in listOf(true, false)) {
            val owner = frenchVoice("a~3Ab")
            val sanitized = frenchVoice("a:b")
            val voices = if (order) listOf(owner, sanitized) else listOf(sanitized, owner)
            val player = AndroidTtsPlayer(voices)

            assertThat(
                "the voice named a~3Ab is selected (owner first: $order)",
                player.voiceForTag(frenchTag("$ENGINE_A-a~3Ab")),
                equalTo(TtsVoiceMatch(owner, rank = 0)),
            )
            // the other voice stays reachable by the name its engine reports
            assertThat(
                "the voice named a:b is still reachable (owner first: $order)",
                player.voiceForTag(frenchTag("$ENGINE_A-a:b")),
                equalTo(TtsVoiceMatch(sanitized, rank = 0)),
            )
        }
    }

    /**
     * An installed voice is listed before an uninstalled one, so without the owner-first rule an
     * installed `a:b` would shadow an uninstalled `a~3Ab` precisely when selecting it by name
     * matters most: naming an uninstalled voice is what asks the engine to download it.
     */
    @Test
    fun `an installed voice does not shadow the uninstalled voice which owns the name`() {
        val owner = frenchVoice("a~3Ab", installed = false)
        val sanitized = frenchVoice("a:b")
        val player = AndroidTtsPlayer(listOf(sanitized, owner))

        assertThat(player.voiceForTag(frenchTag("$ENGINE_A-a~3Ab")), equalTo(TtsVoiceMatch(owner, rank = 0)))
    }

    /**
     * Previewing a voice from the list must speak that voice. The preview used to build a tag
     * from the voice's name and resolve it again, so once two voices of one engine could share
     * a name, tapping the row for `a:b` previewed `a~3Ab` instead -- the owner-first rule makes
     * that deterministic rather than dependent on list order.
     */
    @Test
    fun `previewing a voice speaks that voice even when another answers to its name`() =
        runBlocking {
            val sanitized = frenchVoice("a:b")
            val owner = frenchVoice("a~3Ab")
            val tts = fakeTts()
            // the owner is listed first, as an installed voice would be
            val player = AndroidTtsPlayer(listOf(owner, sanitized)) { tts }
            player.init(this)

            try {
                val result = withTimeout(PLAYBACK_TIMEOUT) { player.play("bonjour", sanitized) }

                assertThat(result.success, equalTo(true))
                // fails without the direct route: tts.voice is set to owner.voice
                verify(exactly = 1) { tts.voice = sanitized.voice }
                verify(exactly = 0) { tts.voice = owner.voice }
            } finally {
                player.close()
            }
        }

    @Test
    fun `an unrelated name still falls back to the language`() {
        val voice = frenchVoice("a_b")
        val player = AndroidTtsPlayer(listOf(voice))

        assertThat(player.voiceForTag(frenchTag("$ENGINE_A-unrelated")), equalTo(TtsVoiceMatch(voice, rank = -100)))
    }

    @Test
    fun `voice preview selects an unavailable voice so the engine can download it`() =
        runBlocking {
            val installed = frenchVoice("installed")
            val unavailable = frenchVoice("unavailable", installed = false)
            val tts = fakeTts()
            val player = AndroidTtsPlayer(listOf(installed, unavailable)) { tts }
            player.init(this)

            try {
                val result = withTimeout(PLAYBACK_TIMEOUT) { player.play("bonjour", unavailable) }

                assertThat(result.success, equalTo(true))
                verify(exactly = 1) { tts.voice = unavailable.voice }
                verify(exactly = 1) { tts.speak(any(), any(), any(), any()) }
            } finally {
                player.close()
            }
        }

    @Test
    fun `tags with obsolete language codes play voices with current codes`() =
        runBlocking {
            val hebrew = AndroidTtsVoice(fakeVoice("hebrew", Locale.forLanguageTag("he-IL")), ENGINE_A)
            val indonesian = AndroidTtsVoice(fakeVoice("indonesian", Locale.forLanguageTag("id-ID")), ENGINE_A)
            val tts = fakeTts()
            val player = AndroidTtsPlayer(listOf(hebrew, indonesian)) { tts }
            player.init(this)

            try {
                for ((lang, voice) in listOf("iw_IL" to hebrew, "in_ID" to indonesian)) {
                    val tag =
                        TTSTag(
                            fieldText = "hello world",
                            lang = lang,
                            voices = listOf(voice.name),
                            speed = null,
                            otherArgs = emptyList(),
                        )
                    val result = withTimeout(PLAYBACK_TIMEOUT) { player.play(tag) }

                    assertThat(lang, result.success, equalTo(true))
                    verify(exactly = 1) { tts.voice = voice.voice }
                }
            } finally {
                player.close()
            }
        }

    @Test
    fun `playback is routed to the engine which owns the voice`() {
        val test = playerTest()

        val result = test.play(test.voiceB)

        assertThat("playback succeeded", result.success, equalTo(true))
        // engine B owns the voice: it speaks, engine A is never touched
        assertThat(test.factoryCalls, hasItem(ENGINE_B))
        assertThat(test.factoryCalls, not(hasItem(ENGINE_A)))
        verify(exactly = 1) { test.ttsB.speak(any(), any(), any(), any()) }
        verify(exactly = 0) { test.ttsA.speak(any(), any(), any(), any()) }
    }

    @Test
    fun `each engine is only created once`() {
        val test = playerTest()

        test.play(test.voiceB)
        test.play(test.voiceB)

        // second playback reuses the cached engine instance
        assertThat(test.factoryCalls.count { it == ENGINE_B }, equalTo(1))
        verify(exactly = 2) { test.ttsB.speak(any(), any(), any(), any()) }
    }

    @Test
    fun `voices from different engines route to their own engine`() {
        val test = playerTest()

        test.play(test.voiceB)
        test.play(test.voiceA)

        assertThat(test.factoryCalls.count { it == ENGINE_A }, equalTo(1))
        assertThat(test.factoryCalls.count { it == ENGINE_B }, equalTo(1))
        verify(exactly = 1) { test.ttsB.speak(any(), any(), any(), any()) }
        verify(exactly = 1) { test.ttsA.speak(any(), any(), any(), any()) }
    }

    @Test
    fun `an engine that fails to initialise is not retried`() {
        val factoryCalls = mutableListOf<String>()
        val voice = AndroidTtsVoice(fakeVoice("voice-x", Locale.forLanguageTag("en-US")), ENGINE_FAILING)
        val factory: suspend (String) -> TextToSpeech? = { engine ->
            factoryCalls.add(engine)
            null // this engine always fails to initialise
        }
        val player = AndroidTtsPlayer(listOf(voice), factory)
        runBlocking { player.init(CoroutineScope(SupervisorJob() + Dispatchers.IO)) }

        val tag =
            TTSTag(
                fieldText = "hello world",
                lang = voice.lang,
                voices = listOf(voice.name),
                speed = null,
                otherArgs = emptyList(),
            )
        val first = runBlocking { withTimeout(PLAYBACK_TIMEOUT) { player.play(tag) } }
        val second = runBlocking { withTimeout(PLAYBACK_TIMEOUT) { player.play(tag) } }

        assertThat("first playback fails", first.success, equalTo(false))
        assertThat("second playback fails", second.success, equalTo(false))
        // the failed engine is cached and not initialised a second time
        assertThat(factoryCalls.count { it == ENGINE_FAILING }, equalTo(1))
    }

    /**
     * Issue 23809: the name the voices dialog shows for a voice must identify that voice, so the
     * `{{tts}}` snippet its copy button produces plays the row it was copied from.
     *
     * Making a name template-safe replaces several characters with '_', which is not injective:
     * an engine reporting both "a:b" and "a,b" gets two voices exposed as "<engine>-a_b". The
     * copy button then yields byte-identical snippets for two different rows, so one of them is
     * guaranteed to play the wrong voice.
     *
     * The same lost uniqueness also breaks TtsVoicesDialogFragment's private TtsVoiceDiffCallback,
     * whose areItemsTheSame() compares exactly this name; that callback is private, so it is not
     * separately covered here.
     */
    @Test
    fun `two voices of one engine are not exposed under a single name`() {
        // raw names which differ only in a character that template-safety maps to '_'
        val colon = frenchVoice("a:b")
        val comma = frenchVoice("a,b")

        // the exposed name is what the dialog shows and what voiceForTag matches on
        assertThat("distinct voices need distinct names", colon.name, not(equalTo(comma.name)))
        // TtsVoice.toString() is the snippet TtsVoicesViewModel.copyToClipboard puts on the clipboard
        assertThat("distinct voices need distinct snippets", colon.toString(), not(equalTo(comma.toString())))
    }

    /**
     * Issue 23809: a voice must be reachable from a template by the name AnkiDroid shows for it.
     *
     * When two voices collide on their exposed name and neither owns that spelling as its
     * engine-reported name, the canonical-first phase of voiceForTag cannot separate them and
     * list order alone decides the winner. The loser is then unreachable from ANY template: its
     * exposed name resolves to its sibling, and its engine-reported name "<engine>-a,b" is split
     * on ',' by the backend before matching, so the canonical phase can never see it either.
     */
    @Test
    fun `each voice is reachable by the name shown for it, whatever the order`() {
        val colon = frenchVoice("a:b")
        val comma = frenchVoice("a,b")

        // list order must not decide which voice a template gets
        for (voices in listOf(listOf(colon, comma), listOf(comma, colon))) {
            val player = AndroidTtsPlayer(voices)
            for (voice in voices) {
                assertThat(
                    "the name shown for '${voice.voice.name}' must select it",
                    player.voiceForTag(frenchTag(voice.name)),
                    equalTo(TtsVoiceMatch(voice, rank = 0)),
                )
            }
        }
    }

    /**
     * The character which introduces an escape has to be escaped itself, or a name already
     * holding it could be exposed as the encoding of a different name: without this, `a:b` and
     * `a~3Ab` would both be exposed as `engine-a~3Ab`, which is the collision the encoding
     * exists to prevent.
     */
    @Test
    fun `a voice name escapes the character which introduces an escape`() {
        assertThat(frenchVoice("a~b").name, equalTo("$ENGINE_A-a~~b"))
        assertThat(frenchVoice("a~3Ab").name, not(equalTo(frenchVoice("a:b").name)))
    }

    private fun frenchVoice(
        name: String,
        installed: Boolean = true,
    ) = AndroidTtsVoice(fakeVoice(name, Locale.FRANCE, installed), ENGINE_A)

    private fun frenchTag(vararg voices: String) =
        TTSTag(fieldText = "bonjour", lang = "fr_FR", voices = voices.toList(), speed = null, otherArgs = emptyList())

    /** Builds a player backed by two engines, each owning a single voice */
    private fun playerTest(): PlayerTestFixture {
        val ttsA = fakeTts()
        val ttsB = fakeTts()
        val voiceA = AndroidTtsVoice(fakeVoice("voice-a", Locale.forLanguageTag("en-US")), ENGINE_A)
        val voiceB = AndroidTtsVoice(fakeVoice("voice-b", Locale.forLanguageTag("fr-FR")), ENGINE_B)
        val factoryCalls = mutableListOf<String>()

        val factory: suspend (String) -> TextToSpeech? = { engine ->
            factoryCalls.add(engine)
            when (engine) {
                ENGINE_A -> ttsA
                ENGINE_B -> ttsB
                else -> null
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val player = AndroidTtsPlayer(listOf(voiceA, voiceB), factory)
        runBlocking { player.init(scope) }

        return PlayerTestFixture(player, ttsA, ttsB, voiceA, voiceB, factoryCalls)
    }

    private class PlayerTestFixture(
        val player: AndroidTtsPlayer,
        val ttsA: TextToSpeech,
        val ttsB: TextToSpeech,
        val voiceA: AndroidTtsVoice,
        val voiceB: AndroidTtsVoice,
        val factoryCalls: MutableList<String>,
    ) {
        fun play(voice: AndroidTtsVoice): TtsCompletionStatus =
            runBlocking {
                withTimeout(PLAYBACK_TIMEOUT) {
                    player.play(
                        TTSTag(
                            fieldText = "hello world",
                            lang = voice.lang,
                            voices = listOf(voice.name),
                            speed = null,
                            otherArgs = emptyList(),
                        ),
                    )
                }
            }
    }

    /** A relaxed [TextToSpeech] mock whose `speak()` immediately reports completion */
    private fun fakeTts(): TextToSpeech {
        val listenerSlot = slot<UtteranceProgressListener>()
        val utteranceSlot = slot<String>()
        return mockk(relaxed = true) {
            every { setOnUtteranceProgressListener(capture(listenerSlot)) } returns TextToSpeech.SUCCESS
            every { speak(any(), any(), any(), capture(utteranceSlot)) } answers {
                // drive the player's completion channel so play() returns
                listenerSlot.captured.onDone(utteranceSlot.captured)
                TextToSpeech.SUCCESS
            }
        }
    }

    private fun fakeVoice(
        voiceName: String,
        voiceLocale: Locale,
        installed: Boolean = true,
    ): Voice =
        mockk(relaxed = true) {
            every { name } returns voiceName
            every { locale } returns voiceLocale
            every { features } returns if (installed) emptySet() else setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        }

    companion object {
        private const val ENGINE_A = "com.example.engine.a"
        private const val ENGINE_B = "com.example.engine.b"
        private const val ENGINE_C = "com.example.engine.c"
        private const val ENGINE_FAILING = "com.example.engine.failing"
        private val PLAYBACK_TIMEOUT = 5.seconds
    }
}
