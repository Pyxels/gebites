package de.gebites.app.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import de.gebites.app.R
import de.gebites.app.landmark.PhotoPrep
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import java.io.File

/** What the cards do with landmark photos: load a picture, add, use again or remove one (see [LandmarkPhotoController]). */
class LandmarkPhotoActions(
    val load: suspend (LandmarkPhotoUi) -> Bitmap? = { null },
    /** A small thumbnail of a picture, for a list. */
    val loadThumb: suspend (LandmarkPhotoUi) -> Bitmap? = { null },
    /** A new picture at the content [Uri] for a landmark; [read] makes the JPEG to send. */
    val onAdd: (landmarkId: String, read: () -> ByteArray) -> Unit = { _, _ -> },
    val onReuse: (landmarkId: String, pictureId: String) -> Unit = { _, _ -> },
    /** Removes the photo of a landmark, the server's picture shown (null: none known). */
    val onRemove: (landmarkId: String, shown: String?) -> Unit = { _, _ -> },
) {
    companion object {
        /** For [LandmarkPhotoController]. */
        fun of(c: LandmarkPhotoController) =
            LandmarkPhotoActions(
                load = c::load,
                loadThumb = c::loadThumb,
                onAdd = c::add,
                onReuse = c::reuse,
                onRemove = c::remove,
            )
    }
}

/** The photo actions for every card below; none by default (previews, tests). */
val LocalLandmarkPhotos = staticCompositionLocalOf { LandmarkPhotoActions() }

private val PhotoShape = RoundedCornerShape(14.dp)

/**
 * The photo of [landmark]'s holding, 4:3 and cropped, "by Y" in a corner on co-owned land; a tap shows it whole. A
 * holder gets a menu in the other corner: Replace and Remove (asked first). Nothing without a photo.
 */
@Composable
fun LandmarkPhoto(
    landmark: LandmarkUi,
    modifier: Modifier = Modifier,
) {
    val photo = landmark.photo ?: return
    val actions = LocalLandmarkPhotos.current
    val colors = LocalGebitesColors.current
    val bitmap by produceState<Bitmap?>(null, photo) { value = actions.load(photo) }
    var whole by remember { mutableStateOf(false) }
    val description = stringResource(R.string.landmark_photo_of, landmark.name)
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(4f / 3f)
            .clip(PhotoShape)
            .background(colors.inkSecondary.copy(alpha = 0.12f)),
    ) {
        bitmap?.let { b ->
            Image(
                b.asImageBitmap(),
                contentDescription = description,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clickable(role = Role.Image) { whole = true },
            )
        }
        photo.by?.let { by ->
            Text(
                stringResource(R.string.landmark_photo_by, by.name ?: stringResource(R.string.you)),
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                style = boardText(12.sp, FontWeight.W800),
                color = Color.White,
            )
        }
        if (landmark.mayChangePhoto) {
            PhotoMenu(landmark, Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
    }
    if (whole) {
        bitmap?.let { WholePhoto(it, description) { whole = false } }
    }
}

/**
 * The photo of [landmark]'s holding as a small square thumbnail for a list row, cropped; a soft square while it loads.
 * Nothing without a photo. Read out "With a photo", as part of its row.
 */
@Composable
fun LandmarkPhotoThumb(
    landmark: LandmarkUi,
    modifier: Modifier = Modifier,
) {
    val photo = landmark.photo ?: return
    val actions = LocalLandmarkPhotos.current
    val colors = LocalGebitesColors.current
    val bitmap by produceState<Bitmap?>(null, photo) { value = actions.loadThumb(photo) }
    val description = stringResource(R.string.landmark_with_photo)
    Box(
        modifier
            .semantics { contentDescription = description }
            .size(48.dp)
            .clip(ThumbShape)
            .background(colors.inkSecondary.copy(alpha = 0.12f)),
    ) {
        bitmap?.let { b ->
            Image(
                b.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private val ThumbShape = RoundedCornerShape(10.dp)

/** Replace and Remove for a holder, behind a round menu button over the photo. */
@Composable
private fun PhotoMenu(
    landmark: LandmarkUi,
    modifier: Modifier = Modifier,
) {
    val actions = LocalLandmarkPhotos.current
    var open by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val pick = rememberPhotoPickers(landmark)
    Box(modifier) {
        Icon(
            painterResource(R.drawable.ic_more),
            contentDescription = stringResource(R.string.landmark_photo_menu),
            modifier =
                Modifier
                    .clip(CircleShape)
                    .background(Color(0xCCFFFFFF), CircleShape)
                    .clickable(role = Role.Button) { open = true }
                    // 48 dp to tap
                    .padding(12.dp)
                    .size(20.dp),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            PhotoSourceItems(landmark, pick) { open = false }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.landmark_photo_remove)) },
                onClick = {
                    open = false
                    confirmRemove = true
                },
            )
        }
    }
    if (confirmRemove) {
        val colors = LocalGebitesColors.current
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    actions.onRemove(landmark.id, landmark.photo?.pictureId)
                }) { Text(stringResource(R.string.landmark_photo_remove), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.cancel)) }
            },
            title = { Text(stringResource(R.string.landmark_photo_remove_title, landmark.name)) },
            text = { Text(stringResource(R.string.landmark_photo_remove_body)) },
            containerColor = colors.surface,
        )
    }
}

/**
 * "Add a photo" for a holder whose holding has none: the camera, the phone's pictures, or the last photo of mine
 * (rule 40). Nothing for anyone else, or while a photo shows (its menu replaces it).
 */
@Composable
fun AddLandmarkPhotoButton(
    landmark: LandmarkUi,
    modifier: Modifier = Modifier,
) {
    if (!landmark.mayChangePhoto || landmark.photo != null) return
    var open by remember { mutableStateOf(false) }
    val pick = rememberPhotoPickers(landmark)
    Box(modifier) {
        TextButton(onClick = { open = true }) {
            Text(stringResource(R.string.landmark_photo_add), style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            PhotoSourceItems(landmark, pick) { open = false }
        }
    }
}

/** Where a new photo comes from: the camera, the phone's pictures, the last photo of mine again. */
@Composable
private fun ColumnScope.PhotoSourceItems(
    landmark: LandmarkUi,
    pick: PhotoPickers,
    dismiss: () -> Unit,
) {
    val actions = LocalLandmarkPhotos.current
    DropdownMenuItem(
        text = { Text(stringResource(R.string.landmark_photo_take)) },
        onClick = {
            dismiss()
            pick.camera()
        },
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.landmark_photo_choose)) },
        onClick = {
            dismiss()
            pick.gallery()
        },
    )
    landmark.reusablePhoto?.let { picture ->
        DropdownMenuItem(
            text = { Text(stringResource(R.string.landmark_photo_reuse)) },
            onClick = {
                dismiss()
                actions.onReuse(landmark.id, picture)
            },
        )
    }
}

/** Opens the camera or the system's photo picker for a new photo of [landmark]. */
private class PhotoPickers(
    val camera: () -> Unit,
    val gallery: () -> Unit,
)

@Composable
private fun rememberPhotoPickers(landmark: LandmarkUi): PhotoPickers {
    val context = LocalContext.current
    val actions = LocalLandmarkPhotos.current
    val resolver = context.contentResolver

    fun add(
        uri: Uri,
        then: () -> Unit = {},
    ) = actions.onAdd(landmark.id) {
        try {
            PhotoPrep.prepare(resolver, uri)
        } finally {
            then()
        }
    }

    // The camera writes into a file of the app's cache, kept across the camera's round trip. It holds the camera's
    // original (with its location): gone once read, or when nothing was taken
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    val cameraFile = File(File(context.cacheDir, "camera"), "landmark-${landmark.id}.jpg")
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
            val uri = cameraUri?.let(Uri::parse)
            if (taken && uri != null) add(uri) { cameraFile.delete() } else cameraFile.delete()
        }
    val gallery =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::add) }
    return PhotoPickers(
        camera = {
            cameraFile.parentFile?.mkdirs()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.photos", cameraFile)
            cameraUri = uri.toString()
            try {
                camera.launch(uri)
            } catch (_: android.content.ActivityNotFoundException) {
                // No camera app: the phone's pictures still work
                gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        },
        gallery = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
    )
}

/** [bitmap] whole on black, over everything; a tap or Back closes it. */
@Composable
private fun WholePhoto(
    bitmap: Bitmap,
    description: String,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap.asImageBitmap(),
                contentDescription = description,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.close),
                tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(24.dp).size(24.dp),
            )
        }
    }
}
