package com.meow.garminhudlink

import com.meow.garminhudlink.nav.NavNotificationFilter
import com.meow.garminhudlink.nav.NavNotificationFilter.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Group/key rules for the Maps navigation listener (field notes).
 *
 * Fixtures mirror the real corpus (`logs/ride-a12/nav-dumps.jsonl`): the live nav
 * notification uses group `navigation_status_notification_group` and key
 * `0|com.google.android.apps.maps|1|null|10174`; Maps' other notifications carry
 * groups like `2053049525::SUMMARY::525000000` and unrelated keys/tags.
 */
class NavNotificationFilterTest {

    private companion object {
        const val MAPS = "com.google.android.apps.maps"
        const val MAPS_GO = "com.google.android.apps.navlite"
        const val OTHER_PKG = "com.example.other"
        const val NAV_GROUP = "navigation_status_notification_group"
        const val NON_NAV_GROUP = "2053049525::SUMMARY::525000000"
        const val NAV_KEY = "0|com.google.android.apps.maps|1|null|10174"
        const val NON_NAV_KEY = "0|com.google.android.apps.maps|0|2053049525::SUMMARY::525000000|10174"
    }

    /** Feed events through a tiny in-memory key tracker, mirroring NavDumper's listener. */
    private class Tracker {
        var activeKey: String? = null
            private set

        fun post(pkg: String?, group: String?, key: String?): Action {
            val d = NavNotificationFilter.decide(
                removed = false, pkg = pkg, group = group, key = key, activeKey = activeKey,
            )
            activeKey = d.activeKey
            return d.action
        }

        fun remove(pkg: String?, group: String?, key: String?): Action {
            val d = NavNotificationFilter.decide(
                removed = true, pkg = pkg, group = group, key = key, activeKey = activeKey,
            )
            activeKey = d.activeKey
            return d.action
        }
    }

    // ---- posts -----------------------------------------------------------------

    @Test
    fun nonNavPostFromMapsIsIgnoredAndNeverBecomesActive() {
        val t = Tracker()
        assertEquals(Action.IGNORE, t.post(MAPS, NON_NAV_GROUP, NON_NAV_KEY))
        assertNull(t.activeKey)
    }

    @Test
    fun navPostIsAcceptedAndTracksItsKey() {
        val t = Tracker()
        assertEquals(Action.NAV_POST, t.post(MAPS, NAV_GROUP, NAV_KEY))
        assertEquals(NAV_KEY, t.activeKey)
    }

    @Test
    fun navPostFromMapsGoIsAccepted() {
        val t = Tracker()
        val key = "0|com.google.android.apps.navlite|1|null|10001"
        assertEquals(Action.NAV_POST, t.post(MAPS_GO, NAV_GROUP, key))
        assertEquals(key, t.activeKey)
    }

    @Test
    fun navPostFromUnrelatedPackageIsIgnored() {
        val t = Tracker()
        assertEquals(Action.IGNORE, t.post(OTHER_PKG, NAV_GROUP, "0|com.example.other|1|null|1"))
        assertNull(t.activeKey)
    }

    @Test
    fun navPostWithoutNavGroupIsIgnored() {
        val t = Tracker()
        assertEquals(Action.IGNORE, t.post(MAPS, null, NAV_KEY))
        assertEquals(Action.IGNORE, t.post(MAPS, NON_NAV_GROUP, NAV_KEY))
        assertNull(t.activeKey)
    }

    @Test
    fun groupMustMatchExactly() {
        val t = Tracker()
        assertEquals(Action.IGNORE, t.post(MAPS, NAV_GROUP + "_extra", NAV_KEY))
        assertEquals(Action.IGNORE, t.post(MAPS, " " + NAV_GROUP, NAV_KEY))
        assertNull(t.activeKey)
    }

    @Test
    fun aRepostOfTheActiveKeyKeepsItTracked() {
        val t = Tracker()
        assertEquals(Action.NAV_POST, t.post(MAPS, NAV_GROUP, NAV_KEY))
        assertEquals(Action.NAV_POST, t.post(MAPS, NAV_GROUP, NAV_KEY))
        assertEquals(NAV_KEY, t.activeKey)
    }

    @Test
    fun aNavPostWithANewKeyReplacesTheActiveKey() {
        val t = Tracker()
        val newKey = "0|com.google.android.apps.maps|2|null|10174"
        assertEquals(Action.NAV_POST, t.post(MAPS, NAV_GROUP, NAV_KEY))
        assertEquals(Action.NAV_POST, t.post(MAPS, NAV_GROUP, newKey))
        assertEquals(newKey, t.activeKey)
    }

    @Test
    fun nonNavPostWhileNavIsLiveLeavesTheActiveKeyAlone() {
        val t = Tracker()
        t.post(MAPS, NAV_GROUP, NAV_KEY)
        assertEquals(Action.IGNORE, t.post(MAPS, NON_NAV_GROUP, NON_NAV_KEY))
        assertEquals(NAV_KEY, t.activeKey)
    }

    // ---- removals --------------------------------------------------------------

    @Test
    fun removingTheActiveNavKeyIsAcceptedAndClearsTheTrackedKey() {
        val t = Tracker()
        t.post(MAPS, NAV_GROUP, NAV_KEY)
        assertEquals(Action.NAV_REMOVED, t.remove(MAPS, NAV_GROUP, NAV_KEY))
        assertNull(t.activeKey)
    }

    @Test
    fun removingADifferentKeyWhileNavIsLiveIsIgnored() {
        val t = Tracker()
        t.post(MAPS, NAV_GROUP, NAV_KEY)
        assertEquals(Action.IGNORE, t.remove(MAPS, NON_NAV_GROUP, NON_NAV_KEY))
        assertEquals(NAV_KEY, t.activeKey)
        // Even a nav-group removal with another key is not the tracked notification.
        assertEquals(Action.IGNORE, t.remove(MAPS, NAV_GROUP, "0|com.google.android.apps.maps|2|null|10174"))
        assertEquals(NAV_KEY, t.activeKey)
    }

    @Test
    fun corpusRideA12NonNavRemovalsDoNotClearTheLiveNav() {
        // The two non-nav records at logs/ride-a12/nav-dumps.jsonl:73-74, replayed while
        // the live nav key is active.
        val t = Tracker()
        assertEquals(Action.NAV_POST, t.post(MAPS, NAV_GROUP, NAV_KEY))
        assertEquals(Action.IGNORE, t.remove(MAPS, NON_NAV_GROUP, NON_NAV_KEY))
        assertEquals(
            Action.IGNORE,
            t.remove(
                MAPS,
                NON_NAV_GROUP,
                "0|com.google.android.apps.maps|0|2053049525::a:IMPLICIT_PUSHED_ROUTE:f3b76adfb8410000|10174",
            ),
        )
        assertEquals(NAV_KEY, t.activeKey)
        // The real end of navigation still clears state.
        assertEquals(Action.NAV_REMOVED, t.remove(MAPS, NAV_GROUP, NAV_KEY))
        assertNull(t.activeKey)
    }

    @Test
    fun afterNavEndedNonNavRemovalsAreIgnored() {
        val t = Tracker()
        t.post(MAPS, NAV_GROUP, NAV_KEY)
        t.remove(MAPS, NAV_GROUP, NAV_KEY)
        assertEquals(Action.IGNORE, t.remove(MAPS, NON_NAV_GROUP, NON_NAV_KEY))
        assertNull(t.activeKey)
    }

    @Test
    fun removalWithUnknownActiveKeyAcceptsNavGroupAfterProcessRestart() {
        // Listener re-bound after process death while a nav notification still exists:
        // active key is unknown (null), so a nav-group removal must still end navigation.
        val d = NavNotificationFilter.decide(
            removed = true, pkg = MAPS, group = NAV_GROUP, key = NAV_KEY, activeKey = null,
        )
        assertEquals(Action.NAV_REMOVED, d.action)
        assertNull(d.activeKey)
    }

    @Test
    fun removalWithUnknownActiveKeyIgnoresNonNavGroup() {
        val d = NavNotificationFilter.decide(
            removed = true, pkg = MAPS, group = NON_NAV_GROUP, key = NON_NAV_KEY, activeKey = null,
        )
        assertEquals(Action.IGNORE, d.action)
        assertNull(d.activeKey)
    }

    @Test
    fun removalWithNullKeyNeverMatchesAnActiveKey() {
        val t = Tracker()
        t.post(MAPS, NAV_GROUP, NAV_KEY)
        assertEquals(Action.IGNORE, t.remove(MAPS, NAV_GROUP, null))
        assertEquals(NAV_KEY, t.activeKey)
    }

    @Test
    fun removalFromAnUnrelatedPackageIsIgnoredEvenWithNavGroup() {
        val t = Tracker()
        t.post(MAPS, NAV_GROUP, NAV_KEY)
        assertEquals(Action.IGNORE, t.remove(OTHER_PKG, NAV_GROUP, NAV_KEY))
        assertEquals(NAV_KEY, t.activeKey)
    }

    // ---- helper predicates -----------------------------------------------------

    @Test
    fun constantsAndPackageWhitelist() {
        assertEquals("navigation_status_notification_group", NavNotificationFilter.NAV_GROUP)
        assertTrue(NavNotificationFilter.isNavPackage(MAPS))
        assertTrue(NavNotificationFilter.isNavPackage(MAPS_GO))
        assertFalse(NavNotificationFilter.isNavPackage(OTHER_PKG))
        assertFalse(NavNotificationFilter.isNavPackage(null))
        assertTrue(NavNotificationFilter.isNavGroup(NAV_GROUP))
        assertFalse(NavNotificationFilter.isNavGroup(NON_NAV_GROUP))
        assertFalse(NavNotificationFilter.isNavGroup(null))
    }

    // ---- liveness check (quiet Maps at red lights / motorway) -------------------

    @Test
    fun trackedNotificationMatchesOnlyItsTrackedKey() {
        assertTrue(NavNotificationFilter.isTrackedNavNotification(NAV_KEY, MAPS, NAV_GROUP, NAV_KEY))
        assertFalse(NavNotificationFilter.isTrackedNavNotification(NAV_KEY, MAPS, NAV_GROUP, NON_NAV_KEY))
        assertFalse(NavNotificationFilter.isTrackedNavNotification(NAV_KEY, OTHER_PKG, NAV_GROUP, NAV_KEY))
        assertFalse(NavNotificationFilter.isTrackedNavNotification(NAV_KEY, null, NAV_GROUP, NAV_KEY))
    }

    @Test
    fun untrackedNotificationMatchesAnyNavPackageInNavGroup() {
        assertTrue(NavNotificationFilter.isTrackedNavNotification(null, MAPS, NAV_GROUP, NAV_KEY))
        assertTrue(NavNotificationFilter.isTrackedNavNotification(null, MAPS_GO, NAV_GROUP, NAV_KEY))
        assertFalse(NavNotificationFilter.isTrackedNavNotification(null, MAPS, NON_NAV_GROUP, NON_NAV_KEY))
        assertFalse(NavNotificationFilter.isTrackedNavNotification(null, OTHER_PKG, NAV_GROUP, NAV_KEY))
        assertFalse(NavNotificationFilter.isTrackedNavNotification(null, null, null, null))
    }
}
