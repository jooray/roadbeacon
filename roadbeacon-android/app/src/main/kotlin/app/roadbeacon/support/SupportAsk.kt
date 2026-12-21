package app.roadbeacon.support

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import androidx.core.view.ViewCompat
import app.roadbeacon.R
import app.roadbeacon.RoadbeaconApplication
import app.roadbeacon.databinding.SupportAskBinding
import java.time.LocalDate

/**
 * Roadbeacon's adapter for the shared support ask (the support widget spec, ask.md): five days of
 * use and three actions (a report or a vote published), shown only on the app's own main screen
 * right after a report or a vote, never while the device is moving and never in OsmAnd's map, a
 * notification or the report dialog. Decides locally, stores `support.v1`, opens the checkout in
 * the browser; no network request of its own.
 */
object SupportAsk {
    private const val PREFS = "support_prompt"
    private const val KEY = "support.v1"

    /** Above this speed (m/s, about 7 km/h) the user counts as driving or riding: never ask. */
    private const val MOVING_SPEED = 2f

    /** A location fix older than this says nothing about whether the user is moving now. */
    private const val FRESH_FIX_MS = 2 * 60 * 1000L

    /**
     * The ref the strip is currently up for. It stays until answered: across rotations and leaving
     * and returning to the app, until the process ends (then the ask was still counted as shown).
     */
    @Volatile
    var showingRef: String? = null
        private set

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun today() = LocalDate.now().toString()

    @Synchronized fun load(c: Context): SupportEngine.State = SupportState.decode(prefs(c).getString(KEY, null))

    @Synchronized private fun update(c: Context, f: (SupportEngine.State) -> SupportEngine.State) {
        prefs(c).edit().putString(KEY, SupportState.encode(f(load(c)))).apply()
    }

    /** The main screen came to the foreground: one day of use per calendar day. */
    fun onLaunch(c: Context) = update(c) { SupportEngine.onLaunch(it, today()) }

    /** A report or a vote was published (from the app or from OsmAnd's context menu). */
    fun onAction(c: Context) = update(c) { SupportEngine.onAction(it) }

    /**
     * True while the last location fix is fresh and faster than walking pace. No fix at all (the
     * service is not running) counts as moving: we cannot tell, so we do not ask.
     */
    fun isMoving(c: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val fix = (c.applicationContext as? RoadbeaconApplication)?.lastLocation ?: return true
        return isMoving(fix.speed, fix.timestamp, nowMs)
    }

    internal fun isMoving(speed: Float, fixTimeMs: Long, nowMs: Long): Boolean =
        nowMs - fixTimeMs < FRESH_FIX_MS && speed > MOVING_SPEED

    /**
     * At a moment of value on the main screen: true if the strip should be up for [ref]. Counts
     * as shown the first time. A strip already up stays (and keeps its first ref).
     */
    @Synchronized
    fun consider(c: Context, ref: String): Boolean {
        if (showingRef != null) return true
        val ctx = SupportEngine.Context(today(), momentOfValue = true, busy = isMoving(c))
        if (!SupportEngine.shouldAsk(load(c), ctx, SupportEngine.ROADBEACON)) return false
        update(c) { SupportEngine.onShown(it, ctx.today) }
        showingRef = ref
        return true
    }

    private fun dismiss() { showingRef = null }

    /** The app is dark only; its UI language is whatever `support_checkout_lang` resolves to. */
    private fun url(c: Context, ref: String) =
        SupportCheckout.url(ref, dark = true, language = c.getString(R.string.support_checkout_lang))

    /** Opens the checkout in the user's browser, never in a WebView. */
    private fun open(c: Context, ref: String) {
        runCatching {
            c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url(c, ref))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** The menu entry: opens the checkout, changes nothing (works after "Don't ask again"). */
    fun openFromMenu(c: Context) = open(c, SupportCheckout.REF_MENU)

    /**
     * Shows or hides the strip on the main screen to match [showingRef]. Wires its three buttons;
     * each answer removes the strip from the layout without moving animation.
     */
    fun render(b: SupportAskBinding, animate: Boolean) {
        val c = b.root.context
        val ref = showingRef
        if (ref == null) {
            b.root.visibility = View.GONE
            return
        }
        ViewCompat.setAccessibilityPaneTitle(b.root, c.getString(R.string.support_ask_yes))
        b.supportAskYes.setOnClickListener {
            update(c) { SupportEngine.onSupportTapped(it) }
            dismiss()
            open(c, ref)
            render(b, animate = false)
        }
        b.supportAskLater.setOnClickListener {
            dismiss()
            render(b, animate = false)
        }
        b.supportAskNever.setOnClickListener {
            update(c) { SupportEngine.onDeclined(it) }
            dismiss()
            render(b, animate = false)
        }
        if (b.root.visibility == View.VISIBLE) return
        val reducedMotion = Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        b.root.visibility = View.VISIBLE
        if (animate && !reducedMotion) {
            b.root.alpha = 0f
            b.root.animate().alpha(1f).setDuration(160).start()
        } else {
            b.root.alpha = 1f
        }
    }
}
