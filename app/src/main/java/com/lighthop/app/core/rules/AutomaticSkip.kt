package com.lighthop.app.core.rules

import com.lighthop.app.core.matcher.CompiledRule
import com.lighthop.app.core.matcher.RuleSource
import com.lighthop.app.core.model.ControlType
import com.lighthop.app.core.model.InstalledAppInfo
import com.lighthop.app.core.model.Region
import com.lighthop.app.core.model.NodeSnapshot
import com.lighthop.app.core.model.RectI

/** Ephemeral rules for explicitly enabled apps without an adapter. No learned targets. */
object AutomaticSkip {
    private val sensitive = Regex("login|signin|password|payment|checkout|wallet|permission|authenticat|verify|consent|register|onboard|tutorial|guide|account|privacy|security|unlock|transfer|purchase", RegexOption.IGNORE_CASE)
    private val adPage = Regex("[A-Za-z0-9_]*(SplashAd|AdSplash|LaunchAd|OpeningAd|StartupAd|SplashScreenAd|AdLaunch|AdvertSplash|SplashAdvert)(Screen|Page|Show)?Activity")
    private val splashEntry = Regex("[A-Za-z0-9_]*(Splash|SplashScreen|Welcome|Launch|Startup)Activity")
    private val containers = setOf("splash_ad_layout", "launch_ad_layout", "splash_ad_container",
        "ad_splash_container", "splash_ad_root", "launch_ad_container", "splash_ad_view")
    private val layouts = setOf("android.widget.FrameLayout", "android.widget.RelativeLayout",
        "android.widget.LinearLayout", "android.view.ViewGroup")
    // A plain "skip" can dismiss tutorials or onboarding. Only ad-specific IDs qualify.
    private val names = setOf(
        "skip_ad", "ad_skip", "btn_skip_ad", "btn_ad_skip", "skip_ad_btn", "ad_skip_btn",
        "skip_ad_button", "ad_skip_button", "splash_ad_skip", "splash_ad_skip_btn",
        "splash_ad_skip_button", "skip_splash_ad", "tv_skip_ad", "tv_ad_skip", "ad_skip_tv",
        "splash_skip_ad", "splash_ad_skip_view", "launch_ad_skip", "launch_ad_skip_btn"
    )
    private val contextual = setOf("skip", "btn_skip", "skip_btn", "skip_button", "tv_skip",
        "skip_text", "splash_skip", "splash_skip_btn", "skip_view", "skip_tv")

    fun supports(info: InstalledAppInfo): Boolean {
        val entry = info.launcher ?: return false
        return entry.startsWith("${info.packageName}.") && entry.substringAfterLast('.').isNotBlank() &&
            !sensitive.containsMatchIn(entry.removePrefix(info.packageName)) &&
            info.signatureHash.isNotBlank() && info.versionCode > 0
    }

    private val home = Regex("""[A-Za-z0-9_]*(?:Main|Home)(?:Tab|Page|Screen|TabPage)?Activity(?:V[0-9]+)?""")

    // A visible launcher can immediately redirect to a differently named Activity.
    // This check never starts a session by itself.
    private val privatePage = Regex("chat|detail|editor|search|filelist|setting|profile|contact|message|photo|gallery|preview|browser|webview|download|upload|share|camera", RegexOption.IGNORE_CASE)
    fun canRedirect(pkg: String, activity: String): Boolean =
        activity.startsWith("$pkg.") && !sensitive.containsMatchIn(activity.removePrefix(pkg)) &&
            !privatePage.containsMatchIn(activity.removePrefix(pkg))

    fun isLanding(pkg: String, activity: String): Boolean {
        val page = activity.substringAfterLast('.')
        return canRedirect(pkg, activity) &&
            (splashEntry.matches(page) || home.matches(page))
    }

    // Whole-button grammar only. Never search a screen or keep a label.
    private const val TIMER = "(?:[0-9０-９]{1,2}(?:[sS秒])?)"
    private const val COUNT = "(?:$TIMER|[(（]$TIMER[)）])"
    private val skipLabel = Regex("(?:跳过(?:广告)?(?:[|｜·]?$COUNT)?|$COUNT[|｜·]?跳过(?:广告)?)")
    private val countdown = Regex(COUNT)

    enum class Part { SKIP, TIMER, OTHER }

    fun classify(value: CharSequence?): Part {
        if (value == null || value.length !in 1..18) return Part.OTHER
        val compact = value.filterNot { it.isWhitespace() || it == '\u200b' }
        return when {
            skipLabel.matches(compact) -> Part.SKIP
            countdown.matches(compact) -> Part.TIMER
            else -> Part.OTHER
        }
    }

    fun matchesLabel(value: CharSequence?) = classify(value) == Part.SKIP
    fun isLayout(type: String?) = type in layouts

    fun composite(parent: NodeSnapshot, window: RectI, children: List<NodeSnapshot>,
                  read: (Int) -> Part): Boolean {
        if (!eligibleButton(parent, window) || !isLayout(parent.className) || children.size !in 1..2) return false
        if (children.any { it.clickable || it.className != ControlType.TEXT_VIEW.className ||
                !it.bounds.isValid || !parent.bounds.contains(it.bounds) }) return false
        val parts = children.indices.map(read)
        return parts.count { it == Part.SKIP } == 1 && Part.OTHER !in parts
    }

    fun eligibleButton(node: NodeSnapshot, window: RectI): Boolean {
        val b = node.bounds
        if (!node.clickable || ControlType.entries.none { it.className == node.className } ||
            !b.isValid || !window.contains(b) || b.width > window.width / 3 || b.height > window.height / 8) return false
        return window.isValid
    }

    fun isAdPage(pkg: String, activity: String): Boolean =
        activity.startsWith("$pkg.") && !sensitive.containsMatchIn(activity.removePrefix(pkg)) &&
            adPage.matches(activity.substringAfterLast('.'))

    fun requiresMarker(activity: String, id: String): Boolean {
        val page = activity.substringAfterLast('.')
        return id.substringAfterLast('/') in contextual || !(splashEntry.matches(page) || adPage.matches(page))
    }

    fun isMarker(pkg: String, id: String?, type: String?): Boolean =
        id != null && id.startsWith("$pkg:id/") && id.substringAfter("$pkg:id/") in containers && type in layouts

    fun isTarget(pkg: String, id: String?): Boolean {
        val prefix = "$pkg:id/"
        if (id == null || !id.startsWith(prefix)) return false
        val name = id.removePrefix(prefix)
        return name in names || name in contextual
    }

    fun rules(info: InstalledAppInfo): List<CompiledRule> {
        if (!supports(info)) return emptyList()
        val entry = requireNotNull(info.launcher)
        val buttons = ControlType.entries.map { type ->
            CompiledRule("automatic_label_" + type.name, info.packageName, entry, "", type,
                setOf(Region.ANY), 5000, RuleSource.AUTOMATIC, byLabel = true)
        }
        return buttons + (names + contextual).flatMap { name ->
            ControlType.entries.filterNot { isLayout(it.className) }.map { type ->
                CompiledRule(
                    id = "automatic_${name}_${type.name}", packageName = info.packageName,
                    activity = entry, viewId = "${info.packageName}:id/$name", type = type,
                    regions = setOf(Region.ANY), timeoutMs = 5000, source = RuleSource.AUTOMATIC
                )
            }
        }
    }
}
