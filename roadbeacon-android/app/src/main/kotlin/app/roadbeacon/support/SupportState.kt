package app.roadbeacon.support

import app.roadbeacon.support.SupportEngine.State
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLEncoder
import java.time.LocalDate

/**
 * The stored engine state (SharedPreferences `support_prompt`, key `support.v1`) as one JSON value.
 * Anything unreadable is a fresh start: the worst case is one ask too many, never a crash.
 */
object SupportState {
    @Serializable
    private data class Stored(
        val activeDays: Int = 0,
        val lastActiveDay: String? = null,
        val actions: Int = 0,
        val asks: Int = 0,
        val lastAskDay: String? = null,
        val supporter: Boolean = false,
        val declined: Boolean = false,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(s: State): String = json.encodeToString(
        Stored.serializer(),
        Stored(s.activeDays, s.lastActiveDay, s.actions, s.asks, s.lastAskDay, s.supporter, s.declined),
    )

    fun decode(raw: String?): State {
        if (raw.isNullOrBlank()) return State()
        return try {
            val d = json.decodeFromString(Stored.serializer(), raw)
            // A day that does not parse would throw later in the engine: treat it as corrupt now.
            d.lastActiveDay?.let { LocalDate.parse(it) }
            d.lastAskDay?.let { LocalDate.parse(it) }
            State(d.activeDays, d.lastActiveDay, d.actions, d.asks, d.lastAskDay, d.supporter, d.declined)
        } catch (e: Exception) {
            State()
        }
    }
}

/** The checkout page, opened in the browser with ACTION_VIEW by the UI. Never a request of its own. */
object SupportCheckout {
    private const val CHECKOUT = "https://hackyourself.io/support/s/roadbeacon"

    /** On the main screen, back from a report the user published with the Report button. */
    const val REF_AFTER_REPORT = "after-report"

    /** On the main screen, right after a vote (still there / gone) on a nearby event. */
    const val REF_AFTER_VOTE = "after-vote"

    /** The permanent "Support the project" entry in the main menu. */
    const val REF_MENU = "menu"

    /** lang, theme, ref and nothing else (no id, no key, no version). Languages other than sk/cs fall back to en. */
    fun url(ref: String, dark: Boolean, language: String): String {
        val lang = language.lowercase().take(2).let { if (it == "sk" || it == "cs") it else "en" }
        val theme = if (dark) "dark" else "light"
        return "$CHECKOUT?lang=$lang&theme=$theme&ref=${URLEncoder.encode(ref, "UTF-8")}"
    }
}
