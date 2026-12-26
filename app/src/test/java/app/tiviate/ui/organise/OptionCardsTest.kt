package app.tiviate.ui.organise

import app.tiviate.data.BOTTOM_MENU_SCALE_STEPS
import app.tiviate.data.DEFAULT_HIDDEN_OPTION_CARDS
import app.tiviate.data.DEFAULT_OPTION_CARDS
import app.tiviate.data.PREVIOUS_TV_OPTION_CARDS
import app.tiviate.data.mergeCardOrder
import app.tiviate.data.migratedHiddenOptionCards
import org.junit.Assert.assertEquals
import org.junit.Test

/** GitHub #84 (Denio-7): Reload (0.9.0) was missing from Settings → Remote control → Option cards. */
class OptionCardsTest {
    @Test
    fun everyOptionCardCanBeOrderedAndHidden() {
        // TV titles also name the extra TV-only buttons, which the phone defaults do not list.
        if (app.tiviate.BuildConfig.FORM_FACTOR == "tv") {
            // option_guide keeps its name for remote-button actions; the TV bottom-row
            // button is option_programme_guide.
            assertEquals(setOf("option_guide"), OPTION_CARD_TITLES.keys - DEFAULT_OPTION_CARDS.toSet())
        }
        assertEquals(emptySet<String>(), DEFAULT_OPTION_CARDS.toSet() - OPTION_CARD_TITLES.keys)
    }

    /** TV-only Clear channels is visible by default in the one row and can be hidden. */
    @Test
    fun clearChannelsButtonIsTvOnlyAndHideable() {
        if (app.tiviate.BuildConfig.FORM_FACTOR == "tv") {
            assertEquals(6, DEFAULT_OPTION_CARDS.indexOf("option_clear_recent"))
            assertEquals(false, "option_clear_recent" in DEFAULT_HIDDEN_OPTION_CARDS)
            val (visible, hidden) = optionCardGroups(DEFAULT_OPTION_CARDS, setOf("option_clear_recent"))
            assertEquals(false, "option_clear_recent" in visible)
            assertEquals(true, "option_clear_recent" in hidden)
        } else {
            assertEquals(false, "option_clear_recent" in DEFAULT_OPTION_CARDS)
        }
        assertEquals("Clear channels", OPTION_CARD_TITLES["option_clear_recent"])
    }

    /** Live translation (owner, 26 Dec): visible by default, immediately before Settings, hideable. */
    @Test
    fun liveTranslationButtonSitsBeforeSettings() {
        if (app.tiviate.BuildConfig.FORM_FACTOR == "tv") {
            assertEquals(
                DEFAULT_OPTION_CARDS.indexOf("option_settings") - 1,
                DEFAULT_OPTION_CARDS.indexOf("option_live_translation"),
            )
            assertEquals(false, "option_live_translation" in DEFAULT_HIDDEN_OPTION_CARDS)
            val (visible, hidden) = optionCardGroups(DEFAULT_OPTION_CARDS, setOf("option_live_translation"))
            assertEquals(false, "option_live_translation" in visible)
            assertEquals(true, "option_live_translation" in hidden)
            // An existing installation's saved order gains it visible, before Settings.
            val existing = listOf("option_channels", "option_settings", "option_clear_recent")
            val merged = mergeCardOrder(existing, DEFAULT_OPTION_CARDS)
            assertEquals(merged.indexOf("option_settings") - 1, merged.indexOf("option_live_translation"))
            assertEquals(false, "option_live_translation" in migratedHiddenOptionCards(existing, emptySet()))
        }
        assertEquals("Live translation", OPTION_CARD_TITLES["option_live_translation"])
    }

    /** TV bottom menu size (Settings → Appearance): 100% (twice the old size) down to 50%. */
    @Test
    fun bottomMenuScaleSteps() {
        assertEquals(listOf(100, 90, 80, 70, 60, 50), BOTTOM_MENU_SCALE_STEPS)
    }

    /** TV Menu buttons page: visible and hidden groups, each in the saved order. */
    @Test
    fun buttonsGroupVisibleThenHiddenInSavedOrder() {
        val order = listOf("option_channels", "option_search", "option_audio", "option_history")
        val (visible, hidden) = optionCardGroups(order, setOf("option_search", "option_history"))
        assertEquals(listOf("option_channels", "option_audio"), visible)
        assertEquals(listOf("option_search", "option_history"), hidden)
    }

    /** Left/Right on the TV Menu buttons page move a button one place; the ends stay put. */
    @Test
    fun movingAButtonSwapsWithItsNeighbour() {
        val order = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), moveOptionCard(order, "b", -1))
        assertEquals(listOf("a", "c", "b"), moveOptionCard(order, "b", 1))
        assertEquals(order, moveOptionCard(order, "a", -1))
        assertEquals(order, moveOptionCard(order, "c", 1))
        assertEquals(order, moveOptionCard(order, "missing", 1))
    }

    /** GitHub #206 (zlxyc): Sources was a card of the options but not in the list, so it could be neither hidden nor moved. */
    @Test
    fun everyCardThePlayerShowsIsInTheList() {
        val player = java.io.File("src/main/java/app/tiviate/ui/player/PlayerScreen.kt").readText()
        val shown = Regex("""OptionItem\("(option_\w+)"""").findAll(player).map { it.groupValues[1] }.toSet()
        // Back to live and Exit fullscreen take the place of Pause and TV guide (optionOrder), not their own.
        assertEquals(emptySet<String>(), shown - DEFAULT_OPTION_CARDS.toSet() - setOf("option_live", "option_exit_fullscreen"))
    }

    /** Reddit (dberthia): "Previous" read as the channel above in the list; it is the one watched last. */
    @Test
    fun theChannelWatchedBeforeIsCalledLastChannel() {
        assertEquals("Last channel", OPTION_CARD_TITLES["option_previous"])
    }

    /** Screenshot defaults and migration: untouched old defaults move, custom choices stand. */
    @Test
    fun tvDefaultVisibleAndMigration() {
        if (app.tiviate.BuildConfig.FORM_FACTOR != "tv") return
        val (visible, hidden) = optionCardGroups(DEFAULT_OPTION_CARDS, DEFAULT_HIDDEN_OPTION_CARDS)
        assertEquals(
            listOf(
                "option_channels", "option_quality", "option_audio", "option_subtitles",
                "option_live_translation", "option_settings",
                "option_clear_recent", "option_programme_guide",
            ),
            visible,
        )
        assertEquals(
            listOf(
                "option_search", "option_history", "option_movies", "option_series", "option_recordings",
                "option_my_list", "option_multiview", "option_pip", "option_audio_sync", "option_display",
            ),
            hidden.take(10),
        )
        // Untouched previous default: screenshot defaults.
        assertEquals(DEFAULT_HIDDEN_OPTION_CARDS, migratedHiddenOptionCards(PREVIOUS_TV_OPTION_CARDS, emptySet()))
        assertEquals(DEFAULT_HIDDEN_OPTION_CARDS, migratedHiddenOptionCards(null, null))
        // A custom order/hidden set is kept; only brand-new default-hidden cards start hidden.
        val custom = listOf("option_search", "option_channels", "option_settings")
        assertEquals(
            setOf("option_settings", "option_history", "option_movies", "option_series", "option_my_list"),
            migratedHiddenOptionCards(custom, setOf("option_settings")).intersect(
                setOf("option_settings", "option_history", "option_movies", "option_series", "option_my_list", "option_clear_recent"),
            ),
        )
        // Existing installation: the new Programme guide button appears visible,
        // immediately right of Clear channels even in a custom order.
        val existing = listOf("option_settings", "option_clear_recent", "option_channels", "option_guide")
        val merged = mergeCardOrder(existing, DEFAULT_OPTION_CARDS)
        assertEquals(merged.indexOf("option_clear_recent") + 1, merged.indexOf("option_programme_guide"))
        assertEquals(false, "option_programme_guide" in migratedHiddenOptionCards(existing, setOf("option_guide")))
    }

    /** "This game" came after viewers saved their own order: there it goes before Sources, not last. */
    @Test
    fun aNewerCardGoesBeforeItsNeighbourInASavedOrder() {
        val saved = listOf("option_channels", "option_sources", "option_settings")
        val thisGame = app.tiviate.ui.player.optionOrder(saved, "option_this_game")
        org.junit.Assert.assertTrue(thisGame > app.tiviate.ui.player.optionOrder(saved, "option_channels"))
        org.junit.Assert.assertTrue(thisGame < app.tiviate.ui.player.optionOrder(saved, "option_sources"))
    }
}
