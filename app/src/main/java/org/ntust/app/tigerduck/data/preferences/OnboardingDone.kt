package org.ntust.app.tigerduck.data.preferences

/**
 * Whether [version], the revision of the wizard an install finished ([AppPreferences.onboardingVersion]),
 * is the one this build ships; an older one is shown again (AppState.needsOnboardingRerun).
 */
fun isCurrentOnboarding(version: Int): Boolean = version >= AppPreferences.ONBOARDING_VERSION

/**
 * Whether this install finished the wizard this build ships, as stored: until it has, the wizard
 * owns the screen (AppState.showOnboarding), whether it was never finished or is shown again for a
 * newer revision. The demo's wizard counts as done without either, so this is false there.
 */
val AppPreferences.finishedCurrentOnboarding: Boolean
    get() = hasCompletedOnboarding && isCurrentOnboarding(onboardingVersion)
