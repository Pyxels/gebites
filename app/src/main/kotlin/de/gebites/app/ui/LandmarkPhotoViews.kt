package de.gebites.app.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.gebites.app.R
import de.gebites.app.landmark.PhotoPrep
import de.gebites.app.ui.theme.LocalGebitesColors
import de.gebites.app.ui.theme.boardText
import de.gebites.core.landmark.Reaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    /** The reactions to every picture (rule 47); null: none show. */
    val reactions: StateFlow<ReactionsUi?> = MutableStateFlow(null),
    /** A tap on an emoji for a picture: mine now, or taken back. */
    val onReact: (pictureId: String, reaction: Reaction) -> Unit = { _, _ -> },
    /** The picture a notification asked to show whole; [onWhole] once it does. */
    val whole: StateFlow<String?> = MutableStateFlow(null),
    val onWhole: () -> Unit = {},
    /** The notice on screen: a photo shown whole covers it, so it shows there too. */
    val message: StateFlow<UiMessage?> = MutableStateFlow(null),
) {
    companion object {
        /** For the controllers of the photos, their reactions, the landmark's card and the notices. */
        fun of(
            c: LandmarkPhotoController,
            reactions: ReactionController,
            landmark: LandmarkViewController,
            messages: MessageController,
        ) = LandmarkPhotoActions(
            load = c::load,
            loadThumb = c::loadThumb,
            onAdd = c::add,
            onReuse = c::reuse,
            onRemove = c::remove,
            reactions = reactions.reactions,
            onReact = reactions::tap,
            whole = landmark.whole,
            onWhole = landmark::wholeShown,
            message = messages.message,
        )
    }
}

/** The photo actions for every card below; none by default (previews, tests). */
val LocalLandmarkPhotos = staticCompositionLocalOf { LandmarkPhotoActions() }

private val PhotoShape = RoundedCornerShape(14.dp)
private val MenuShape = RoundedCornerShape(20.dp)

/**
 * The photo of [landmark]'s holding, cropped to 4:3 or to a [height], "by Y" in a corner on co-owned land; a tap shows
 * it whole. With [menu] a holder gets a button in the other corner: Replace and Remove (asked first); without it the
 * caller has the same as rows ([landmarkPhotoRows]). Nothing without a photo.
 */
@Composable
fun LandmarkPhoto(
    landmark: LandmarkUi,
    modifier: Modifier = Modifier,
    height: Dp? = null,
    menu: Boolean = true,
) {
    val photo = landmark.photo ?: return
    val actions = LocalLandmarkPhotos.current
    val colors = LocalGebitesColors.current
    val bitmap by produceState<Bitmap?>(null, photo) { value = actions.load(photo) }
    var whole by remember { mutableStateOf(false) }
    val asked by actions.whole.collectAsStateWithLifecycle()
    val loaded = bitmap != null
    LaunchedEffect(asked, photo.pictureId, loaded) {
        if (loaded && asked != null && asked == photo.pictureId) {
            whole = true
            actions.onWhole()
        }
    }
    val description = stringResource(R.string.landmark_photo_of, landmark.name)
    Box(
        modifier
            .fillMaxWidth()
            .then(if (height != null) Modifier.height(height) else Modifier.aspectRatio(4f / 3f))
            .clip(PhotoShape)
            .background(colors.line),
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
        if (menu && landmark.mayChangePhoto) {
            PhotoMenu(landmark, Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
    }
    if (whole) {
        bitmap?.let { WholePhoto(it, photo, description) { whole = false } }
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
            .background(colors.line),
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
    var open by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val pick = rememberPhotoPickers(landmark)
    Box(modifier) {
        FloatingIconButton(R.drawable.ic_more, stringResource(R.string.landmark_photo_menu), { open = true })
        PhotoDropdown(open, { open = false }) {
            PhotoSourceItems(landmark, pick) { open = false }
            PhotoItem(stringResource(R.string.landmark_photo_remove)) {
                open = false
                confirmRemove = true
            }
        }
    }
    if (confirmRemove) RemovePhotoDialog(landmark) { confirmRemove = false }
}

/** "Remove the photo of X?": it goes for everyone, so it is asked first. */
@Composable
private fun RemovePhotoDialog(
    landmark: LandmarkUi,
    onDismiss: () -> Unit,
) {
    val actions = LocalLandmarkPhotos.current
    AppDialog(
        stringResource(R.string.landmark_photo_remove_title, landmark.name),
        onDismiss,
        buttons = {
            DialogButton(stringResource(R.string.cancel), onDismiss)
            DialogButton(
                stringResource(R.string.landmark_photo_remove),
                onClick = {
                    onDismiss()
                    actions.onRemove(landmark.id, landmark.photo?.pictureId)
                },
                look = ButtonLook.DANGER,
            )
        },
    ) {
        DialogText(stringResource(R.string.landmark_photo_remove_body))
    }
}

/**
 * What a holder may do with the photo of [landmark]'s holding, as rows of its card: "Add a photo" or "Replace photo"
 * (the camera or the phone's pictures), "Use your last photo" (rule 40) and "Remove photo" (asked first). None for
 * anyone else.
 */
internal fun BlockScope.landmarkPhotoRows(landmark: LandmarkUi) {
    if (!landmark.mayChangePhoto) return
    item {
        var open by remember { mutableStateOf(false) }
        val pick = rememberPhotoPickers(landmark)
        Box {
            BlockRow(
                stringResource(
                    if (landmark.photo == null) R.string.landmark_photo_add else R.string.landmark_photo_replace,
                ),
                icon = R.drawable.ic_camera,
                onClick = { open = true },
                chevron = true,
            )
            PhotoDropdown(open, { open = false }) { PhotoPickItems(pick) { open = false } }
        }
    }
    landmark.reusablePhoto?.let { picture ->
        item {
            val actions = LocalLandmarkPhotos.current
            BlockRow(
                stringResource(R.string.landmark_photo_reuse),
                icon = R.drawable.ic_history,
                onClick = { actions.onReuse(landmark.id, picture) },
                chevron = true,
            )
        }
    }
    if (landmark.photo != null) {
        item {
            var confirm by remember { mutableStateOf(false) }
            BlockRow(
                stringResource(R.string.landmark_photo_remove_row),
                icon = R.drawable.ic_bin,
                onClick = { confirm = true },
                chevron = true,
            )
            if (confirm) RemovePhotoDialog(landmark) { confirm = false }
        }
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
        TextAction(stringResource(R.string.landmark_photo_add), onClick = { open = true })
        PhotoDropdown(open, { open = false }) { PhotoSourceItems(landmark, pick) { open = false } }
    }
}

/** A small white menu under the button or row that opened it. */
@Composable
private fun PhotoDropdown(
    open: Boolean,
    onDismiss: () -> Unit,
    items: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = open,
        onDismissRequest = onDismiss,
        shape = MenuShape,
        containerColor = LocalGebitesColors.current.surface,
        content = items,
    )
}

@Composable
private fun PhotoItem(
    label: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(label, style = boardText(16.sp, FontWeight.W800), color = LocalGebitesColors.current.ink)
        },
        onClick = onClick,
    )
}

/** A new photo from the camera or the phone's pictures. */
@Composable
private fun ColumnScope.PhotoPickItems(
    pick: PhotoPickers,
    dismiss: () -> Unit,
) {
    PhotoItem(stringResource(R.string.landmark_photo_take)) {
        dismiss()
        pick.camera()
    }
    PhotoItem(stringResource(R.string.landmark_photo_choose)) {
        dismiss()
        pick.gallery()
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
    PhotoPickItems(pick, dismiss)
    landmark.reusablePhoto?.let { picture ->
        PhotoItem(stringResource(R.string.landmark_photo_reuse)) {
            dismiss()
            actions.onReuse(landmark.id, picture)
        }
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

/**
 * [bitmap], the picture of [photo], whole on black over everything, with its reactions below; a tap beside those or Back
 * closes it.
 */
@Composable
private fun WholePhoto(
    bitmap: Bitmap,
    photo: LandmarkPhotoUi,
    description: String,
    onClose: () -> Unit,
) {
    val message by LocalLandmarkPhotos.current.message.collectAsStateWithLifecycle()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(role = Role.Button, onClick = onClose),
        ) {
            Column(Modifier.fillMaxSize()) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = description,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                PhotoReactions(
                    photo,
                    Modifier
                        // A tap between the chips is not one on the photo
                        .pointerInput(Unit) { detectTapGestures {} }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        // Room for the line below one row of chips, so the photo keeps its place when one opens; with
                        // more rows (large letters) it makes way
                        .heightIn(min = 100.dp),
                    onBlack = true,
                )
            }
            Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.close),
                tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(24.dp).size(24.dp),
            )
            message?.let {
                MessageCard(it, Modifier.align(Alignment.TopCenter).padding(start = 16.dp, end = 72.dp, top = 12.dp))
            }
        }
    }
}
