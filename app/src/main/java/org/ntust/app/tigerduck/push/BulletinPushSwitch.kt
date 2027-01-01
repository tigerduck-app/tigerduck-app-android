package org.ntust.app.tigerduck.push

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the backend sends this device bulletin pushes (`bulletin_push_enabled`), as iOS's
 * `Defaults[.bulletinPushEnabled]`. The bulletin notifications page turns it ([set]).
 */
@Singleton
class BulletinPushSwitch internal constructor(
    context: Context,
    deviceId: () -> String,
    api: PushApiClient,
) : DevicePushSwitch(
    context, KEY_BULLETIN_PUSH,
    { on, signIn -> api.updateDevicePreferences(deviceId(), signIn, bulletinPushEnabled = on).bulletinPushEnabled },
) {
    @Inject
    constructor(@ApplicationContext context: Context, identity: PushIdentity, api: PushApiClient) :
        this(context, identity::uuid, api)
}
