package org.ntust.app.tigerduck.ui.screen.evaluation

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.evaluation.CaptchaDigits
import org.ntust.app.tigerduck.ui.component.FieldShape
import org.ntust.app.tigerduck.ui.component.TigerDuckDialog
import org.ntust.app.tigerduck.ui.component.TigerDuckTextField

/**
 * The captcha the student types: its image, a new one, and a box for four digits, as the
 * iPhone's `CourseEvaluationCaptchaRow`. The image is drawn with its pixels kept sharp. Neither a
 * new image nor typing while not [enabled], as while a send is under way.
 */
@Composable
internal fun CaptchaRow(image: ByteArray, code: String, onCode: (String) -> Unit, onNewImage: () -> Unit, enabled: Boolean = true) {
    val bitmap = remember(image) { runCatching { BitmapFactory.decodeByteArray(image, 0, image.size)?.asImageBitmap() }.getOrNull() }
    val imageLabel = stringResource(R.string.a11y_course_evaluation_code_image)
    val codeLabel = stringResource(R.string.course_evaluation_code)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = imageLabel,
                filterQuality = FilterQuality.None,
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(44.dp).width(110.dp),
            )
        }
        IconButton(onClick = onNewImage, enabled = enabled) {
            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.a11y_course_evaluation_new_code))
        }
        TigerDuckTextField(
            value = code,
            // The number pad alone, which still takes pasted text: anything but four digits is refused.
            onValueChange = { if (CaptchaDigits.accepts(it)) onCode(it) },
            enabled = enabled,
            singleLine = true,
            shape = FieldShape,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            modifier = Modifier.width(110.dp).semantics { contentDescription = codeLabel },
        )
    }
}

/**
 * One tap's request for a code the backend could not read: Send passes it on, Cancel stops the run.
 * While a new image is read ([renewing]) nothing can be typed or sent: the code is the new image's.
 */
@Composable
internal fun CaptchaPromptDialog(image: ByteArray, renewing: Boolean, onNewImage: () -> Unit, onDone: (String?) -> Unit) {
    // A new image starts an empty box.
    var code by rememberSaveable(image) { mutableStateOf("") }
    TigerDuckDialog(
        onDismissRequest = { onDone(null) },
        title = stringResource(R.string.course_evaluation_enter_code),
        confirmText = stringResource(R.string.action_send),
        onConfirm = { onDone(code) },
        confirmEnabled = !renewing && code.length == CaptchaDigits.LENGTH,
        dismissText = stringResource(R.string.action_cancel),
        onDismiss = { onDone(null) },
        dismissable = false,
    ) {
        CaptchaRow(image = image, code = code, onCode = { code = it }, enabled = !renewing, onNewImage = {
            code = ""
            onNewImage()
        })
    }
}
