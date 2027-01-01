package org.ntust.app.tigerduck.push

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the backend tells this device of pen pal requests and new pen pals
 * (`pen_pal_push_enabled`), as iOS's `Defaults[.penPalPushEnabled]`. Settings turns it ([set]). The
 * backend sends none to a device that never said.
 */
@Singleton
class PenPalPushSwitch internal constructor(
    context: Context,
    deviceId: () -> String,
    api: PushApiClient,
) : DevicePushSwitch(
    context, KEY_PEN_PAL_PUSH,
    { on, signIn -> api.updateDevicePreferences(deviceId(), signIn, penPalPushEnabled = on).penPalPushEnabled },
) {
    @Inject
    constructor(@ApplicationContext context: Context, identity: PushIdentity, api: PushApiClient) :
        this(context, identity::uuid, api)
}
