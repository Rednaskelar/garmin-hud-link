package com.meow.garminhudlink.nav

/**
 * Pure classification of notification events for the Maps navigation listener.
 *
 * Google Maps (and Maps GO) post many notifications that are not the live navigation
 * status: "suggested route" promos, summaries, etc. Only the notification whose
 * `notification.group` is [NAV_GROUP] carries the maneuver; removing any other Maps
 * notification must never clear the HUD, and posting one must never be parsed as a
 * maneuver. Field corpus (`logs/ride-a12/nav-dumps.jsonl`) confirms:
 *  - live nav:  pkg `com.google.android.apps.maps`, group `navigation_status_notification_group`,
 *               key `0|com.google.android.apps.maps|1|null|10174`;
 *  - non-nav:   group `2053049525::SUMMARY::525000000` (and similar), different key/tag.
 *
 * The listener also tracks the key of the active nav notification: a removal only
 * clears state when it is the removal of that key. After a process restart the
 * listener has no remembered key yet; in that case a removal carrying the nav group
 * is accepted (it is still a nav notification, just from before we were bound).
 *
 * Kept free of Android types so the rules are JVM unit-testable.
 */
object NavNotificationFilter {

    /** Notification group that marks the live turn-by-turn navigation notification. */
    const val NAV_GROUP = "navigation_status_notification_group"

    /** Google Maps (main) + Maps GO (lite); both use [NAV_GROUP] per field notes. */
    val PKGS: Set<String> = setOf(
        "com.google.android.apps.maps",
        "com.google.android.apps.navlite",
    )

    enum class Action {
        /** Not a navigation status event: drop it entirely (no capture, no parse). */
        IGNORE,

        /** A navigation notification was posted; [Decision.activeKey] is the key to track. */
        NAV_POST,

        /** The active navigation notification was removed; [Decision.activeKey] is now null. */
        NAV_REMOVED,
    }

    data class Decision(val action: Action, val activeKey: String?)

    fun isNavPackage(pkg: String?): Boolean = pkg != null && pkg in PKGS

    fun isNavGroup(group: String?): Boolean = group == NAV_GROUP

    /**
     * True when one of the system's currently-active notifications is the navigation
     * notification we are tracking. Used to tell “Maps is quiet at a red light / on the
     * motorway” from “navigation really ended” without any short silence timeout.
     *
     * With a tracked key only that exact notification counts; after a process restart
     * (no remembered key) any active notification from a nav package in [NAV_GROUP]
     * counts. Pure so the listener's liveness check is JVM-testable.
     */
    fun isTrackedNavNotification(
        activeKey: String?,
        pkg: String?,
        group: String?,
        key: String?,
    ): Boolean = if (activeKey != null) {
        isNavPackage(pkg) && key == activeKey
    } else {
        isNavPackage(pkg) && isNavGroup(group)
    }

    /**
     * Classify one post or removal.
     *
     * Posts: only a known Maps package with [NAV_GROUP] counts; it becomes the active key.
     * Removals: only the tracked active key counts. With no tracked key (process restart)
     * a nav-group removal is accepted; every other removal is ignored.
     *
     * @param activeKey the key currently tracked before this event (null when unknown).
     * @return the decision plus the active key to remember afterwards.
     */
    fun decide(
        removed: Boolean,
        pkg: String?,
        group: String?,
        key: String?,
        activeKey: String?,
    ): Decision {
        if (!isNavPackage(pkg)) return Decision(Action.IGNORE, activeKey)
        val navGroup = isNavGroup(group)
        if (!removed) {
            return if (navGroup) {
                Decision(Action.NAV_POST, key ?: activeKey)
            } else {
                Decision(Action.IGNORE, activeKey)
            }
        }
        // Removal: the tracked key is authoritative. Non-nav removals never match it.
        return when {
            activeKey != null && key == activeKey -> Decision(Action.NAV_REMOVED, null)
            // Process restart: no active key remembered, but the removed notification is
            // still the nav notification (group check), so honour the removal.
            activeKey == null && navGroup -> Decision(Action.NAV_REMOVED, null)
            else -> Decision(Action.IGNORE, activeKey)
        }
    }
}
