// What the student does with their own pairing link: paste it, share it, or save its picture.

package org.ntust.app.tigerduck.ui.screen.classtable.penpal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Environment
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.appicon.AppIcon
import org.ntust.app.tigerduck.data.sharing.ClassTableShare
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.ui.component.sensitive
import org.ntust.app.tigerduck.util.logSummary
import java.io.IOException

/** Copies [link], a pairing link as the backend writes it, in the form to paste, and says so. */
internal fun copyPenPalLink(context: Context, link: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("pen_pal_link", ClassTableShare.link(link)).sensitive())
    Toast.makeText(context, R.string.pen_pal_link_copied, Toast.LENGTH_SHORT).show()
}

/** Opens the system's share sheet with [link]. */
internal fun sharePenPalLink(context: Context, link: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, ClassTableShare.link(link))
    val _ = runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

/** The picture of a pairing link the student keeps or prints (iOS PenPalCodePicture). */
internal object PenPalCodePicture {
    private const val TAG = "PenPalCodePicture"
    private const val CODE_SIDE = 900f
    private const val MARGIN = 84f
    private const val NAME_SIZE = 84f
    private const val ID_SIZE = 60f

    /** The code of [link] with [icon] in its center, over who its [owner] is, black on white in any theme; null for no code. */
    fun draw(context: Context, link: String, owner: PenPalStudent?, icon: AppIcon): Bitmap? {
        val code = PenPalQrCode.bitmap(link) ?: return null
        val name = owner?.name?.takeIf { it.isNotEmpty() }
        val width = CODE_SIDE + 2 * MARGIN
        var height = CODE_SIDE + 2 * MARGIN
        if (name != null) height += NAME_SIZE * 1.3f
        if (owner != null) height += ID_SIZE * 1.3f
        val picture = createBitmap(width.toInt(), height.toInt())
        val canvas = Canvas(picture)
        canvas.drawColor(Color.WHITE)
        // Each module a crisp square, not a blur of its neighbors.
        canvas.drawBitmap(code, null, RectF(MARGIN, MARGIN, MARGIN + CODE_SIDE, MARGIN + CODE_SIDE), Paint().apply { isFilterBitmap = false })
        drawIcon(context, canvas, icon, center = MARGIN + CODE_SIDE / 2)
        var baseline = MARGIN + CODE_SIDE
        fun line(text: String, size: Float, bold: Boolean, color: Int) {
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                textAlign = Paint.Align.CENTER
            }
            baseline += size * 1.3f
            canvas.drawText(TextUtils.ellipsize(text, paint, CODE_SIDE, TextUtils.TruncateAt.END).toString(), width / 2, baseline, paint)
        }
        name?.let { line(it, NAME_SIZE, bold = true, Color.BLACK) }
        owner?.let { line(it.studentId, ID_SIZE, bold = false, Color.DKGRAY) }
        return picture
    }

    private fun drawIcon(context: Context, canvas: Canvas, icon: AppIcon, center: Float) {
        val drawable = ContextCompat.getDrawable(context, icon.icon) ?: return
        val half = CODE_SIDE * PenPalQrCode.ICON_SHARE / 2
        canvas.drawRoundRect(
            RectF(center - half, center - half, center + half, center + half), half / 2, half / 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE },
        )
        val inner = (half * 0.92f).toInt()
        drawable.setBounds(center.toInt() - inner, center.toInt() - inner, center.toInt() + inner, center.toInt() + inner)
        drawable.draw(canvas)
    }

    /** Saves [picture] among the phone's pictures, which takes no permission; answers whether it is there. Runs off the main thread. */
    fun save(context: Context, picture: Bitmap): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "TigerDuck QR code.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TigerDuck")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        return try {
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no place for a picture")
            try {
                resolver.openOutputStream(uri).use { out ->
                    if (out == null || !picture.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("the picture was not written")
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) > 0
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } catch (e: Exception) {
            Log.w(TAG, "pen pal code not saved: ${e.logSummary()}")
            false
        }
    }
}
