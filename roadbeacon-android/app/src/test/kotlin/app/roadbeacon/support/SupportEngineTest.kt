package app.roadbeacon.support

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Replays the shared vectors (copied unchanged from the support widget spec, engine-vectors.json;
 * refresh the copy whenever the spec changes) against the Kotlin port of the engine.
 */
class SupportEngineTest {

    private val vectors = Json.parseToJsonElement(javaClass.getResource("/support/engine-vectors.json")!!.readText()).jsonObject

    private fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.boolean ?: false

    private fun trigger(o: JsonObject) = SupportEngine.Trigger(
        minDays = o["minDays"]!!.jsonPrimitive.int,
        minActions = o["minActions"]!!.jsonPrimitive.int,
        cooldownDays = o["cooldownDays"]!!.jsonArray.map { it.jsonPrimitive.int },
        maxAsks = o["maxAsks"]!!.jsonPrimitive.int,
    )

    private fun context(o: JsonObject) = SupportEngine.Context(
        today = o["today"]!!.jsonPrimitive.content,
        momentOfValue = o.bool("momentOfValue"),
        busy = o.bool("busy"),
        isSupporter = o.bool("isSupporter"),
    )

    /** Replays one case; returns the failed ask steps. */
    private fun replay(c: JsonObject, trigger: SupportEngine.Trigger): List<String> {
        var s = SupportEngine.State()
        val failures = mutableListOf<String>()
        for (el in c["steps"]!!.jsonArray) {
            val step = el.jsonArray
            when (val op = step[0].jsonPrimitive.content) {
                "launch" -> s = SupportEngine.onLaunch(s, step[1].jsonPrimitive.content)
                "action" -> repeat(step[1].jsonPrimitive.int) { s = SupportEngine.onAction(s) }
                "shown" -> s = SupportEngine.onShown(s, step[1].jsonPrimitive.content)
                "tapped" -> s = SupportEngine.onSupportTapped(s)
                "declined" -> s = SupportEngine.onDeclined(s)
                "ask" -> {
                    val ctx = context(step[1].jsonObject)
                    val got = SupportEngine.shouldAsk(s, ctx, trigger)
                    if (got != step[2].jsonPrimitive.boolean) failures += "${c["name"]} @ ${ctx.today}: got $got"
                }
                else -> error("unknown op $op")
            }
        }
        return failures
    }

    @Test
    fun everySharedVectorPasses() {
        val trigger = trigger(vectors["trigger"]!!.jsonObject)
        val cases = vectors["cases"]!!.jsonArray
        assertTrue("vectors file looks truncated", cases.size >= 14)
        assertEquals(emptyList<String>(), cases.flatMap { replay(it.jsonObject, trigger) })
    }

    @Test
    fun roadbeaconWaitsForFiveDaysAndThreeActions() {
        var s = SupportEngine.State()
        for (d in 1..4) s = SupportEngine.onLaunch(s, "2026-11-0$d")
        repeat(10) { s = SupportEngine.onAction(s) }
        val ctx = SupportEngine.Context(today = "2026-11-04", momentOfValue = true)
        assertFalse(SupportEngine.shouldAsk(s, ctx, SupportEngine.ROADBEACON))
        s = SupportEngine.onLaunch(s, "2026-11-05")
        assertTrue(SupportEngine.shouldAsk(s, ctx.copy(today = "2026-11-05"), SupportEngine.ROADBEACON))
        // moving (driving) is "busy": never ask
        assertFalse(SupportEngine.shouldAsk(s, ctx.copy(today = "2026-11-05", busy = true), SupportEngine.ROADBEACON))

        var few = SupportEngine.State()
        for (d in 1..9) few = SupportEngine.onLaunch(few, "2026-11-0$d")
        repeat(2) { few = SupportEngine.onAction(few) }
        assertFalse(SupportEngine.shouldAsk(few, ctx.copy(today = "2026-11-09"), SupportEngine.ROADBEACON))
        assertTrue(SupportEngine.shouldAsk(SupportEngine.onAction(few), ctx.copy(today = "2026-11-09"), SupportEngine.ROADBEACON))
    }

    @Test
    fun movingMeansAFreshFixFasterThanWalking() {
        val now = 1_800_000_000_000L
        assertTrue(SupportAsk.isMoving(speed = 15f, fixTimeMs = now - 5_000, nowMs = now))
        assertFalse(SupportAsk.isMoving(speed = 1f, fixTimeMs = now - 5_000, nowMs = now))
        // an old fix says nothing about now
        assertFalse(SupportAsk.isMoving(speed = 15f, fixTimeMs = now - 10 * 60_000, nowMs = now))
    }

    @Test
    fun storedStateSurvivesARoundTripAndGarbageIsAFreshStart() {
        val s = SupportEngine.State(activeDays = 6, lastActiveDay = "2026-11-15", actions = 12, asks = 1, lastAskDay = "2026-11-10", declined = true)
        assertEquals(s, SupportState.decode(SupportState.encode(s)))
        assertEquals(SupportEngine.State(), SupportState.decode(SupportState.encode(SupportEngine.State())))
        assertEquals(SupportEngine.State(), SupportState.decode("{not json"))
        assertEquals(SupportEngine.State(), SupportState.decode("[1,2]"))
        assertEquals(SupportEngine.State(), SupportState.decode(null))
        assertEquals(SupportEngine.State(), SupportState.decode(""))
        // a day that does not parse would crash the engine later: fresh start instead
        assertEquals(SupportEngine.State(), SupportState.decode("""{"asks":1,"lastAskDay":"yesterday"}"""))
    }

    @Test
    fun checkoutUrlCarriesLangThemeAndRefOnly() {
        assertEquals(
            "https://hackyourself.io/support/s/roadbeacon?lang=en&theme=dark&ref=after-report",
            SupportCheckout.url(SupportCheckout.REF_AFTER_REPORT, dark = true, language = "en"),
        )
        assertEquals(
            "https://hackyourself.io/support/s/roadbeacon?lang=sk&theme=dark&ref=after-vote",
            SupportCheckout.url(SupportCheckout.REF_AFTER_VOTE, dark = true, language = "sk"),
        )
        assertEquals(
            "https://hackyourself.io/support/s/roadbeacon?lang=en&theme=light&ref=menu",
            SupportCheckout.url(SupportCheckout.REF_MENU, dark = false, language = "de"),
        )
    }
}
