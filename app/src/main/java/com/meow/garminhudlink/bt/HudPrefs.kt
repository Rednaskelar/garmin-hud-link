package com.meow.garminhudlink.bt

import android.content.Context

/** Tiny SharedPreferences bag — last connected device + user toggles, across app restarts. */
class HudPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("garminhudlink", Context.MODE_PRIVATE)

    var lastAddr: String?
        get() = sp.getString("lastAddr", null)
        set(v) { sp.edit().putString("lastAddr", v).apply() }

    var lastName: String?
        get() = sp.getString("lastName", null)
        set(v) { sp.edit().putString("lastName", v).apply() }

    var idleCat: Boolean
        get() = sp.getBoolean("idleCat", true)
        set(v) { sp.edit().putBoolean("idleCat", v).apply() }

    /**
     * Cat mode master (1.3). OFF = no MEOW/MRRR, no greeting and no 9:99 on the HUD.
     * Defaults to the legacy idle-cat preference so existing installs keep (or stop)
     * cats according to their old idle-cat switch. Replaces the old separate idle-cat
     * toggle, which made "Cat mode off" still show MEOW.
     */
    var catEnabled: Boolean
        get() = sp.getBoolean("catEnabled", sp.getBoolean("idleCat", true))
        set(v) { sp.edit().putBoolean("catEnabled", v).apply() }

    /** Optional fake 9:99 clock in cat mode (off by default; 1.3 field feedback). */
    var catNineLives: Boolean
        get() = sp.getBoolean("catNineLives", false)
        set(v) { sp.edit().putBoolean("catNineLives", v).apply() }

    /** MEOW/MRRR cycle sub-switch; the Cat mode master still gates all cat features. */
    var catWords: Boolean
        get() = sp.getBoolean("catWords", true)
        set(v) { sp.edit().putBoolean("catWords", v).apply() }

    /** In-app language override: "system" (follow Android) or en/pl/de. */
    var appLanguage: String
        get() = sp.getString("appLanguage", "system") ?: "system"
        set(v) { sp.edit().putString("appLanguage", v).apply() }

    /** "Send to HUD when connected" — persisted (default on) so a restart keeps the
     *  user's choice instead of silently re-enabling live pushes (field notes). */
    var sendToBt: Boolean
        get() = sp.getBoolean("sendToBt", true)
        set(v) { sp.edit().putBoolean("sendToBt", v).apply() }

    var speedOn: Boolean
        get() = sp.getBoolean("speedOn", false)
        set(v) { sp.edit().putBoolean("speedOn", v).apply() }

    /** Plain-HUD font lacks M → cat words switch to the M-free set (NEKO/PRRR). */
    var catNoM: Boolean
        get() = sp.getBoolean("catNoM", false)
        set(v) { sp.edit().putBoolean("catNoM", v).apply() }

    /** Welcome / work message on nav start ("ME WORK NOW MEOW") — switch in the
     *  Cat corner window (field report 2026-12-15). */
    var catGreeting: Boolean
        get() = sp.getBoolean("catGreeting", true)
        set(v) { sp.edit().putBoolean("catGreeting", v).apply() }

    /** Set when the app shuts itself off (notification Stop / 10-min watchdog): the
     *  system re-binds NavDumper after process death, so the listener stays silent
     *  until the app is opened again, which clears the flag. */
    var shutDown: Boolean
        get() = sp.getBoolean("shutDown", false)
        set(v) { sp.edit().putBoolean("shutDown", v).apply() }

    /** Time field shows the ETA clock ("18:26") instead of remaining time ("1:39"). */
    var etaMode: Boolean
        get() = sp.getBoolean("etaMode", false)
        set(v) { sp.edit().putBoolean("etaMode", v).apply() }

    /** Play a random KittyCatMeowMeow clip when the link lands (switch in Live nav). */
    var catSounds: Boolean
        get() = sp.getBoolean("catSounds", false)
        set(v) { sp.edit().putBoolean("catSounds", v).apply() }

    /** Development mode (2026-12-14 cleanup): wire profile, verification matrix,
     *  raw sender, packet log, dumps and sim-nav hide behind this switch. */
    var devMode: Boolean
        get() = sp.getBoolean("devMode", false)
        set(v) { sp.edit().putBoolean("devMode", v).apply() }

    /** List every paired/scanned device, not just names containing "HUD" — reaches a plain
     *  HUD or an unnamed paired device whose advertised name lacks "HUD" (Setup / wizard). */
    var showAllBt: Boolean
        get() = sp.getBoolean("showAllBt", false)
        set(v) { sp.edit().putBoolean("showAllBt", v).apply() }

    /**
     * Onboarding wizard completed (finished or skipped)? Defaults to true when a HUD was
     * already connected (existing installs skip the wizard after an update) and false on
     * a fresh install. "Skip setup" / "Go to Home" write true; "Run setup wizard" writes
     * false so the wizard is shown again (existing users / testing).
     */
    var onboardingDone: Boolean
        get() = sp.getBoolean("onboardingDone", lastAddr != null)
        set(v) { sp.edit().putBoolean("onboardingDone", v).apply() }

    /** Per-device wire profile id — a plain HUD may speak a different framing than a HUD+. */
    fun profileIdFor(addr: String?): String? = addr?.let { sp.getString("profile_$it", null) }

    fun saveProfileFor(addr: String?, id: String) {
        if (addr == null) return
        sp.edit().putString("profile_$addr", id).apply()
    }
}
