package org.ntust.app.tigerduck.ui.screen.mail

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.ui.component.PageDefaults
import org.ntust.app.tigerduck.ui.launchOrSay
import org.ntust.app.tigerduck.util.fileProviderAuthority
import java.io.File

/** The compose page's paperclip: a file, a document scanned now, photos from the library, or a photo taken now, each joining [viewModel]'s mail. */
@Composable
internal fun MailAttachMenu(enabled: Boolean, viewModel: SchoolMailComposeViewModel, scanner: DocumentScanner? = rememberBuildScanner()) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val onPicked: (List<Uri>) -> Unit = { viewModel.addPicked(it) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onPicked)
    val scanName = stringResource(R.string.school_mail_scan_document) + ".pdf"
    val scan = rememberDocumentScan(scanner, viewModel.captures, enabled) { pdf ->
        val taken = pdf?.let { viewModel.captures.takeScan(it, scanName) }
        // One turned down is gone without a word; one that is not there says so.
        if (viewModel.captures.takesScans()) viewModel.addPicked(listOf(taken?.let(context::uriOf)))
    }
    // Photos through the system Photo Picker, the usual way to send one, as the iPhone's Photos
    // picker sits beside its file importer. The same size checks as a picked file.
    val pickPhotos = rememberPhotoPicker(onPicked)
    val takePhoto = rememberCamera(viewModel.captures::newPhoto) { onPicked(listOf(it)) }
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }

    @Composable
    fun Item(title: Int, icon: ImageVector, onClick: () -> Unit) = DropdownMenuItem(
        text = { Text(stringResource(title)) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = { expanded = false; onClick() },
    )
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(Icons.Filled.AttachFile, contentDescription = stringResource(R.string.school_mail_attachments))
        }
        // Closed with the button turned off: nothing in it may still attach.
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }, shape = PageDefaults.MenuShape) {
            Item(R.string.school_mail_add_attachment, Icons.AutoMirrored.Filled.InsertDriveFile) { pickFiles.launchOrSay(context, arrayOf("*/*"), R.string.school_mail_error_generic) }
            if (hasCamera && scan != null) Item(R.string.school_mail_scan_document, Icons.Filled.DocumentScanner, scan)
            Item(R.string.school_mail_photo_library, Icons.Filled.PhotoLibrary, pickPhotos)
            if (hasCamera) Item(R.string.school_mail_take_photo, Icons.Filled.PhotoCamera, takePhoto)
        }
    }
}

/** Opens the camera app on a file [newPhoto] makes, and hands [onTaken] its URI once a photo is in it. */
@Composable
private fun rememberCamera(newPhoto: () -> File, onTaken: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    // Kept as text over a rotation, which the camera app often causes.
    var taking by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val photo = taking
        taking = null
        if (taken && photo != null) onTaken(Uri.parse(photo))
    }
    fun open() {
        runCatching {
            val photo = context.uriOf(newPhoto())
            taking = photo.toString()
            camera.launch(photo)
        }.onFailure { Toast.makeText(context, R.string.school_mail_error_generic, Toast.LENGTH_SHORT).show() }
    }
    // The app declares CAMERA for scanning share codes, so the system asks for it here too.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) open() else Toast.makeText(context, R.string.school_mail_camera_denied, Toast.LENGTH_SHORT).show()
    }
    return { if (context.mayUseCamera()) open() else permission.launch(Manifest.permission.CAMERA) }
}

@Composable
private fun rememberBuildScanner(): DocumentScanner? {
    val context = LocalContext.current.applicationContext
    return remember { DocumentScannerBuild.scanner(context) }
}

private fun Context.uriOf(file: File): Uri = FileProvider.getUriForFile(this, fileProviderAuthority(this), file)

private fun Context.mayUseCamera() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
