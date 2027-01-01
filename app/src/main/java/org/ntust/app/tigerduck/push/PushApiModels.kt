package org.ntust.app.tigerduck.push

import com.google.gson.annotations.SerializedName
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.sync.SyncCategory
import org.ntust.app.tigerduck.sync.SyncPolicies
import org.ntust.app.tigerduck.sync.EditStamp

// v3 device registration DTOs.
// @SerializedName is load-bearing on every field: these classes have no R8
// keep rule, so an unannotated field gets renamed in release builds and Gson
// silently leaves it null after deserialization.

data class PushTokenIn(
    @SerializedName("provider") val provider: String = "fcm",
    @SerializedName("token_kind") val tokenKind: String = "standard",
    @SerializedName("token_value") val tokenValue: String,
    @SerializedName("bundle_id") val bundleId: String = "org.ntust.app.tigerduck",
    @SerializedName("scope_key") val scopeKey: String = "",
)

data class DeviceRegisterRequest(
    @SerializedName("client_device_id") val clientDeviceId: String,
    @SerializedName("platform") val platform: String = "android",
    /**
     * Form factor, for operator targeting — see [PushIdentity.deviceClass].
     * `platform` is "android" for phones and tablets alike, so the
     * distinction has to ride here.
     */
    @SerializedName("device_class") val deviceClass: String? = null,
    @SerializedName("app_version") val appVersion: String? = null,
    /** The version code as text, e.g. "31", beside [appVersion]. */
    @SerializedName("app_build") val appBuild: String? = null,
    @SerializedName("os_version") val osVersion: String? = null,
    /** Hardware model, for the portal — see [deviceModelName]. */
    @SerializedName("device_model") val deviceModel: String? = null,
    @SerializedName("push_token") val pushToken: PushTokenIn? = null,
    @SerializedName("cloud_sync_enabled") val cloudSyncEnabled: Boolean? = null,
    /** The device's bulletin push switch ([BulletinPushSwitch]), which every registration with a token sends. */
    @SerializedName("bulletin_push_enabled") val bulletinPushEnabled: Boolean? = null,
    /** The device's pen pal push switch ([PenPalPushSwitch]), sent as the bulletins' is. */
    @SerializedName("pen_pal_push_enabled") val penPalPushEnabled: Boolean? = null,
    /**
     * BCP-47 tag for the language the app is actually rendering, so the
     * server can compose push copy in it. Sent unconditionally — a device
     * fact, not a preference.
     */
    @SerializedName("locale") val locale: String? = null,
    /** The device secret ([PushIdentity.secret]), by which the backend links the anonymous registration. */
    @SerializedName("device_secret") val deviceSecret: String? = null,
    /**
     * The icons the build ships, by name ([org.ntust.app.tigerduck.appicon.AppIcon.shippedNames]),
     * which the portal's Default icon order chooses among (MOCK-SPEC 3.5).
     */
    @SerializedName("app_icons") val appIcons: List<String>? = null,
    /**
     * The system's notification permission ([NotificationPermissionReport]), "allowed" or "denied";
     * null before the app has asked, which the backend reads as no change.
     */
    @SerializedName("notification_permission") val notificationPermission: String? = null,
)

data class DeviceRegisterResponse(
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("push_token_id") val pushTokenId: Int?,
)

/**
 * Device-only registration for an app that has never been signed in.
 *
 * Carries no account, just enough for an operator to see that an Android
 * device is running the app and to send it a custom push. Every field is
 * @SerializedName'd because this class is Gson-serialised and the `push`
 * package has no R8 keep rule — see the upgrade-safe-persistence skill.
 */
data class AnonymousDeviceRequest(
    @SerializedName("device_id") val deviceId: String,
    @SerializedName("platform") val platform: String = "android",
    @SerializedName("device_class") val deviceClass: String,
    @SerializedName("push_token") val pushToken: String? = null,
    @SerializedName("bundle_id") val bundleId: String = "",
    /**
     * The signed-out half of the server-push opt-out.
     *
     * `PATCH /devices/{id}/preferences` needs a session and writes
     * `user_devices`, but operator targeting resolves signed-out devices
     * from `device_registrations` — so without this the toggle had no way
     * to reach the row that actually decides, and a device that opted out
     * kept receiving custom push.
     */
    @SerializedName("server_push_enabled") val serverPushEnabled: Boolean? = null,
    /**
     * The device secret ([PushIdentity.secret]): the backend changes a registration that holds one
     * only with it. Null when a minted one could not be saved, and Gson leaves it out.
     */
    @SerializedName("device_secret") val deviceSecret: String? = null,
)

/**
 * "Keep reminding me about classes on this holiday."
 *
 * Only sent when cloud sync is on — the guard itself works without it, and
 * a device with sync off keeps the choice locally.
 */
data class HolidayOverrideRequest(
    @SerializedName("notify") val notify: Boolean,
    /** The choice's age at this send, in ms (`age_ms`), which the backend stamps it by; null for the oldest. */
    @SerializedName("age_ms") val ageMs: Long? = null,
    /** The oldest choice's stamp 0 (`hlc`), in place of an age; null for every other, which Gson leaves out. */
    @SerializedName("hlc") val hlc: Long? = null,
) {
    companion object {
        /** [notify] with [stamp]'s one field. */
        fun of(notify: Boolean, stamp: EditStamp) = HolidayOverrideRequest(notify, stamp.ageMs, stamp.hlc)
    }
}

data class UpdateDevicePreferencesRequest(
    @SerializedName("server_push_enabled") val serverPushEnabled: Boolean? = null,
    @SerializedName("sync_courses") val syncCourses: Boolean? = null,
    @SerializedName("sync_course_colors") val syncCourseColors: Boolean? = null,
    @SerializedName("sync_course_names") val syncCourseNames: Boolean? = null,
    @SerializedName("sync_assignments") val syncAssignments: Boolean? = null,
    /**
     * The two "同步內容" (Synced content) toggles added alongside the
     * TigerSync settings restructure (spec §6): whether this device wants
     * assignment due-date reminders and Live Activity/Live Updates state
     * synced across devices. Same wire names as the backend's
     * `sync_assignment_reminders` / `sync_live_activity` device-preference
     * columns (backend commit 67b03e3) — `@SerializedName` is mandatory,
     * same as every other field in this file: `push` has no R8 keep rule.
     */
    @SerializedName("sync_assignment_reminders") val syncAssignmentReminders: Boolean? = null,
    @SerializedName("sync_live_activity") val syncLiveActivity: Boolean? = null,
    @SerializedName("cloud_sync_enabled") val cloudSyncEnabled: Boolean? = null,
    /** The notification permission, at a return to the app when it changed ([NotificationPermissionReport]). */
    @SerializedName("notification_permission") val notificationPermission: String? = null,
    /**
     * BCP-47 tag for the language the in-app picker just switched to, sent
     * so server-composed push copy (the Moodle-reauth notification most of
     * all) stops arriving in the language the device happened to register
     * with. `@SerializedName` is mandatory here, same as every other field
     * in this file: `push` has no R8 keep rule, so an unannotated field
     * would serialize under a renamed key in release builds and the
     * backend would never see it. The backend applies `locale` only when
     * non-null (`server/routes/user_devices.py`), so every other PATCH
     * that omits it — every call site but the one that sends this — leaves
     * a previously-set value alone.
     */
    @SerializedName("locale") val locale: String? = null,
    /** The device's bulletin push switch, as [BulletinPushSwitch] turns it. */
    @SerializedName("bulletin_push_enabled") val bulletinPushEnabled: Boolean? = null,
    /** The device's pen pal push switch, as [PenPalPushSwitch] turns it. */
    @SerializedName("pen_pal_push_enabled") val penPalPushEnabled: Boolean? = null,
)

data class DevicePreferencesResponse(
    @SerializedName("device_id") val deviceId: String? = null,
    @SerializedName("server_push_enabled") val serverPushEnabled: Boolean = true,
    @SerializedName("sync_courses") val syncCourses: Boolean = true,
    @SerializedName("sync_course_colors") val syncCourseColors: Boolean = true,
    @SerializedName("sync_course_names") val syncCourseNames: Boolean = true,
    @SerializedName("sync_assignments") val syncAssignments: Boolean = true,
    @SerializedName("sync_assignment_reminders") val syncAssignmentReminders: Boolean = true,
    @SerializedName("sync_live_activity") val syncLiveActivity: Boolean = true,
    @SerializedName("cloud_sync_enabled") val cloudSyncEnabled: Boolean = true,
    /** Null from a backend that predates the field: a switch it was sent is not taken ([DevicePushSwitch]). */
    @SerializedName("bulletin_push_enabled") val bulletinPushEnabled: Boolean? = null,
    @SerializedName("pen_pal_push_enabled") val penPalPushEnabled: Boolean? = null,
)

/**
 * The body that turns this device's course sync off and leaves its other switches as the backend
 * holds them (iOS PushDeviceRequests.sendCourseSyncOff): a turn-off that a pen pal's question
 * confirmed, which goes on its own before the screen sends every switch again.
 */
internal val COURSE_SYNC_OFF = UpdateDevicePreferencesRequest(syncCourses = false)

/**
 * What this device syncs now by its 同步內容 switches: the body that sends them all (iOS
 * PushDeviceRequests.sendSyncPreferences). Colors and names go as the class table does. The
 * backend's reminder flag goes with assignments and its Live Activity flag with the class table, as
 * iOS sends them: this phone needs neither, as it raises both itself, and the backend keeps the
 * assignment list while any device has the reminders' on.
 */
internal fun syncPreferencesOf(prefs: AppPreferences) = syncPreferencesOf(SyncPolicies(prefs).switchedOn())

internal fun syncPreferencesOf(on: Set<SyncCategory>) = UpdateDevicePreferencesRequest(
    syncCourses = SyncCategory.COURSES in on,
    syncCourseColors = SyncCategory.COURSES in on,
    syncCourseNames = SyncCategory.COURSES in on,
    syncAssignments = SyncCategory.ASSIGNMENTS in on,
    syncAssignmentReminders = SyncCategory.ASSIGNMENTS in on,
    syncLiveActivity = SyncCategory.COURSES in on,
)

/** Whether this answer says the backend holds the device's TigerSync switch as [on]. */
internal fun DevicePreferencesResponse.holdsCloudSync(on: Boolean): Boolean = cloudSyncEnabled == on

/** Whether this answer says the backend holds the device's course sync off. */
internal val DevicePreferencesResponse.holdsCourseSyncOff: Boolean get() = !syncCourses
