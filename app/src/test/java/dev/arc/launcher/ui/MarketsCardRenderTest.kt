package dev.arc.launcher.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import dev.arc.launcher.data.markets.MarketsCache
import dev.arc.launcher.data.markets.MarketsError
import dev.arc.launcher.data.markets.MarketsPrefs
import dev.arc.launcher.data.markets.MarketsRepository
import dev.arc.launcher.data.markets.MarketsSnapshot
import dev.arc.launcher.data.markets.MarketsTransport
import dev.arc.launcher.data.markets.MarketsUrls
import dev.arc.launcher.ui.markets.MarketsCard
import dev.arc.launcher.ui.markets.MarketsDetail
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

/** Renders the Markets card and its detail sheet from live-captured fixtures; PNGs go to src/test/screenshots/markets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class MarketsCardRenderTest {
    @get:Rule val compose = createComposeRule()

    private val shots = File("src/test/screenshots/markets").apply { mkdirs() }
    private val record = RoborazziOptions(taskType = RoborazziTaskType.Record)
    private val dubai = ZoneId.of("Asia/Dubai")

    private fun res(name: String) = javaClass.classLoader!!.getResource("markets/$name")!!.readText()

    private fun snapshot(prefs: MarketsPrefs): MarketsSnapshot {
        val routes = mapOf(
            MarketsUrls.goldApi("XAU") to "goldapi_xau.json",
            MarketsUrls.goldApi("XAG") to "goldapi_xag.json",
            MarketsUrls.ER_API to "erapi_usd.json",
            MarketsUrls.currencyApi()[0] to "currencyapi_usd_latest.json",
            MarketsUrls.COINGECKO to "coingecko_simple.json",
            MarketsUrls.YAHOO_BRENT[0] to "yahoo_bz.json",
        )
        val t = MarketsTransport { url, _ -> routes[url]?.let { res(it).toByteArray() } ?: throw MarketsError("offline") }
        val file = File(Files.createTempDirectory("markets").toFile(), "s.json")
        val now = Instant.parse("2026-12-24T12:45:00Z").toEpochMilli()
        return runBlocking { MarketsRepository(t, MarketsCache(file)) { now }.load(prefs) }
    }

    private fun show(accent: Int = 0, content: @androidx.compose.runtime.Composable () -> Unit) {
        val vm = freshViewModel(accent = accent)
        compose.setContent { ArcTestTheme(vm, accent) { Column(Modifier.padding(16.dp)) { content() } } }
        compose.mainClock.advanceTimeBy(500)
    }

    @Test fun cardDefault() {
        val s = snapshot(MarketsPrefs("AED"))
        show { MarketsCard(preview = s, zone = dubai) }
        compose.onNodeWithText("AED 429.66").assertIsDisplayed()
        compose.onNodeWithText("AED 393.56").assertIsDisplayed()
        compose.onNodeWithText("▲ 1.37%").assertIsDisplayed()
        compose.onNodeWithText("1 AED = 25.30 INR").assertIsDisplayed()
        compose.onNodeWithText(MarketsSnapshot.DISCLAIMER).assertIsDisplayed()
        compose.onNodeWithText("Rates By Exchange Rate API ↗").assertIsDisplayed()
        compose.onNodeWithText("24 Dec, 16:42").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "card_aed.png").path, roborazziOptions = record)
    }

    @Test fun cardWithOilAndCrypto() {
        val s = snapshot(MarketsPrefs("AED", oil = true, crypto = true, moreMarkets = true))
        show(accent = 5) { MarketsCard(preview = s, zone = dubai) }
        compose.onNodeWithText("▼ 0.63%").assertIsDisplayed()
        compose.onNodeWithText("Data provided by CoinGecko ↗").assertIsDisplayed()
        compose.onRoot().captureRoboImage(File(shots, "card_aed_oil_crypto.png").path, roborazziOptions = record)
    }

    @Config(qualifiers = "w412dp-h2000dp-xxhdpi")
    @Test fun detailSheet() {
        val prefs = MarketsPrefs("AED", crypto = true)
        val s = snapshot(prefs)
        show { MarketsDetail(s, prefs, zone = dubai) }
        compose.onNodeWithText("AED 322.24").assertIsDisplayed() // 18K
        compose.onNodeWithText("AED 375.95").assertIsDisplayed() // 21K
        compose.onRoot().captureRoboImage(File(shots, "detail_aed.png").path, roborazziOptions = record)
    }

    @Test fun cardOffline() {
        show { MarketsCard(preview = snapshot(MarketsPrefs("AED")).copy(gold = null, silver = null, usdRates = emptyMap(), fxCodes = emptyList(), stale = true, errors = listOf("Prices unavailable — check the connection")), zone = dubai) }
        compose.onRoot().captureRoboImage(File(shots, "card_offline.png").path, roborazziOptions = record)
        compose.onNodeWithText("Prices unavailable — check the connection").assertIsDisplayed()
    }
}
