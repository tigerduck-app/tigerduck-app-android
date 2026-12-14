package org.ntust.app.tigerduck.liveactivity

import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Parcelable
import android.os.SystemClock
import androidx.annotation.DrawableRes
import org.json.JSONObject

/**
 * vivo's SuperX island, which runs a countdown itself.
 *
 * OriginOS's island never reads the AOSP chronometer, so a promoted Live Update there shows
 * the minutes left as text, re-posted each minute; with the app frozen, as OriginOS freezes it
 * on its default battery setting, that text stops (tigerduck-app-android#921). vivo's own clock
 * gets a countdown that ticks every second on the same island by sending these extras instead
 * (BBKTimer, `TimerNotificationUtils`): the countdown is a JSON string whose `base` is
 * [SystemClock.elapsedRealtime] at its end, and that string fills the title, capsule, short
 * info and island slots. SystemUI takes a post as SuperX on `operation` and `template` alone
 * (`SuperXUtils.isSuperXNotification`), with no package check, and the framework marks one it
 * takes with `SUPERX_VALUE=true`.
 *
 * Measured with IslandCheck on a vivo V60 Lite (overseas OriginOS 6): posted once, the island
 * counted down by itself, and went on with the app force-stopped. The same extras on a post
 * that requests promotion took the AOSP path and showed the title, so a SuperX post asks for
 * none.
 */
internal object VivoSuperX {
    /** The tag vivo's clock posts under. */
    const val TAG = "VIVO_SUPERX_TAG"

    /**
     * The extras for a countdown [remainingMs] long, labelled [label], with [icon] in the
     * island and [click] for a tap on it. The island stops at zero; the post stays until the
     * caller takes it down.
     */
    fun extras(
        context: Context,
        remainingMs: Long,
        label: String,
        @DrawableRes icon: Int,
        click: PendingIntent,
        elapsedRealtimeMs: Long = SystemClock.elapsedRealtime(),
    ): Bundle {
        val countdown = JSONObject()
            .put("base", elapsedRealtimeMs + remainingMs)
            .put("countDown", true)
            .put("started", true)
            .put("elapsedFormatS", "%1\$d")
            .put("elapsedFormatMS", "%1\$02d:%2\$02d")
            .put("elapsedFormatHMS", "%1\$02d:%2\$02d:%3\$02d")
            .put("minUnit", "M")
            .put("contentFormat", "%s")
            .toString()
        val image = Icon.createWithResource(context, icon)
        val baseInfos = Bundle().apply {
            putParcelable("$BASE.icon", image)
            putString("$BASE.title", countdown)
            putString("$BASE.content", label)
            putInt("$BASE.subInfo", 4)
            putParcelableArrayList("$BASE.subImageList", ArrayList<Parcelable>())
            putParcelableArrayList("$BASE.subInfoClickRespList", ArrayList<Parcelable>())
        }
        return Bundle().apply {
            putInt("$PREFIX.operation", 0)
            putInt("$PREFIX.template", 4)
            putBoolean("$PREFIX.showNotify", true)
            putBoolean("$PREFIX.islandNotify", false)
            putBoolean("$PREFIX.sound", false)
            putString("$PREFIX.scene", "TIMER")
            putInt("$PREFIX.displays", 273)
            putParcelable("$PREFIX.clickResp", click)
            putBundle(BASE, baseInfos)
            putBundle("$PREFIX.capsule", Bundle().apply {
                putInt("$PREFIX.capsule.state", 1)
                putParcelable("$PREFIX.capsule.icon", image)
                putString("$PREFIX.capsule.content", countdown)
                putInt("$PREFIX.capsule.showTime", -1)
            })
            putBundle("$PREFIX.shortInfos", Bundle().apply {
                putParcelable("$PREFIX.shortInfos.image", image)
                putParcelable("$PREFIX.shortInfos.OriginBImage", image)
                putString("$PREFIX.shortInfos.coreInfoShort", countdown)
                putString("$PREFIX.shortInfos.describeShort", label)
            })
            putBundle("$PREFIX.island", Bundle().apply {
                putInt("island.superx.leftTemplate", 1)
                putInt("island.superx.rightTemplate", 4)
                putInt("island.superx.showTime", -1)
                putString("island.superx.landingInfo", "{ mType: \"app\", mPkgName: \"${context.packageName}\"}")
                putBundle("island.superx.leftInfo", Bundle().apply { putParcelable("island.superx.leftInfo.icon", image) })
                putBundle("island.superx.rightInfo", Bundle().apply { putString("island.superx.rightInfo.content", countdown) })
                putBundle("island.superx.baseInfos", baseInfos)
            })
        }
    }

    private const val PREFIX = "notification.superx"
    private const val BASE = "$PREFIX.baseInfos"
}
