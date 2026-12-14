package com.yin.podsdroid.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.yin.podsdroid.R
import com.yin.podsdroid.feedback.FeedbackImage
import com.yin.podsdroid.feedback.MAX_IMAGES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ImagePickerRow(
    images: List<FeedbackImage>, loading: Boolean, enabled: Boolean, onChange: (List<Uri>) -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val remaining = MAX_IMAGES - images.size
    val selected = images.map { it.uri }
    fun add(uris: List<Uri>) {
        val result = (selected + uris).distinct()
        if (result.size > MAX_IMAGES) Toast.makeText(context, R.string.feedback_image_limit, Toast.LENGTH_SHORT).show()
        onChange(result.take(MAX_IMAGES))
    }
    val single = rememberLauncherForActivityResult(PickVisualMedia()) { it?.let { add(listOf(it)) } }
    val multiple = rememberLauncherForActivityResult(remember(remaining) {
        PickMultipleVisualMedia(remaining.coerceAtLeast(2))
    }) { if (it.isNotEmpty()) add(it) }
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            enabled = enabled && !loading && remaining > 0,
            onClick = {
                focus.clearFocus()
                val request = PickVisualMediaRequest(PickVisualMedia.ImageOnly)
                runCatching {
                    if (remaining == 1) single.launch(request) else multiple.launch(request)
                }.onFailure { Toast.makeText(context, R.string.feedback_image_error, Toast.LENGTH_SHORT).show() }
            },
            contentPadding = PaddingValues(horizontal = Ds.s1),
        ) {
            Icon(Icons.Rounded.AddPhotoAlternate, null, Modifier.size(20.dp))
            Spacer(Modifier.width(Ds.s2))
            Text(stringResource(if (loading) R.string.feedback_image_loading else R.string.feedback_add_image),
                style = Ds.Label)
        }
        Spacer(Modifier.width(Ds.s2))
        Text(stringResource(R.string.feedback_count, images.size, MAX_IMAGES), style = Ds.Foot, color = p.ink2)
    }
    if (images.isNotEmpty()) {
        ImageStrip(images, onRemove = if (enabled && !loading) { index ->
            onChange(selected.filterIndexed { i, _ -> i != index })
        } else null)
        Text(stringResource(R.string.feedback_image_privacy), style = Ds.Foot, color = p.ink2)
    }
}

@Composable
fun ImageStrip(images: List<FeedbackImage>, onRemove: ((Int) -> Unit)? = null) {
    val p = LocalPalette.current
    var enlarged by remember { mutableStateOf<Int?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = Ds.s2),
        horizontalArrangement = Arrangement.spacedBy(Ds.s2)) {
        images.forEachIndexed { index, image ->
            Box {
                Image(image.thumbnail.asImageBitmap(), stringResource(R.string.feedback_view_image, index + 1),
                    Modifier.size(84.dp).clip(Ds.SmallShape).background(p.ghost).clickable { enlarged = index },
                    contentScale = ContentScale.Crop)
                if (onRemove != null) {
                    IconButton(onClick = { onRemove(index) }, modifier = Modifier.align(Alignment.TopEnd).size(36.dp)) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.feedback_delete_image, index + 1),
                            Modifier.size(24.dp).background(p.ink, Ds.FullShape).padding(Ds.s1), tint = p.onInk)
                    }
                }
            }
        }
    }
    enlarged?.let { initial ->
        ImageGallery(images, initial) { enlarged = null }
    }
}

@Composable
private fun ImageGallery(images: List<FeedbackImage>, initial: Int, close: () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        val pager = rememberPagerState(initialPage = initial) { images.size }
        var controls by remember { mutableStateOf(true) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                val image = images[page]
                val full by produceState(image.thumbnail, image) {
                    value = withContext(Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(image.jpeg, 0, image.jpeg.size) ?: image.thumbnail
                    }
                }
                var size by remember { mutableStateOf(IntSize.Zero) }
                var scale by remember { mutableFloatStateOf(1f) }
                var offset by remember { mutableStateOf(Offset.Zero) }
                fun transform(zoom: Float, pan: Offset, pivot: Offset = Offset.Zero) {
                    val next = (scale * zoom).coerceIn(1f, 4f)
                    val ratio = next / scale
                    val position = offset * ratio + pan + pivot * (1f - ratio)
                    val fit = minOf(size.width.toFloat() / full.width, size.height.toFloat() / full.height)
                    fun bound(pixels: Int, extent: Int) = ((pixels * fit * next - extent) / 2f).coerceAtLeast(0f)
                    val x = bound(full.width, size.width)
                    val y = bound(full.height, size.height)
                    offset = Offset(position.x.coerceIn(-x, x), position.y.coerceIn(-y, y))
                    scale = next
                }
                val gestures = rememberTransformableState { zoom, pan, _ -> transform(zoom, pan) }
                Image(
                    full.asImageBitmap(), stringResource(R.string.feedback_view_image, page + 1),
                    Modifier.fillMaxSize().onSizeChanged { size = it }
                        .transformable(state = gestures, canPan = { scale > 1f })
                        .pointerInput(full) {
                            detectTapGestures(
                                onTap = { controls = !controls },
                                onDoubleTap = { point ->
                                    transform(if (scale > 1f) 1f / scale else 2.5f, Offset.Zero,
                                        point - Offset(size.width / 2f, size.height / 2f))
                                },
                            )
                        }
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                    contentScale = ContentScale.Fit,
                )
            }
            if (controls) {
                val scrim = Color.Black.copy(alpha = 0.64f)
                Box(Modifier.fillMaxWidth().safeDrawingPadding().padding(Ds.s3)) {
                    Text(stringResource(R.string.feedback_count, pager.currentPage + 1, images.size),
                        Modifier.align(Alignment.Center).background(scrim, Ds.FullShape)
                            .padding(horizontal = Ds.s4, vertical = Ds.s2),
                        color = Color.White, style = Ds.Label)
                    IconButton(onClick = close, modifier = Modifier.align(Alignment.CenterEnd)) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.back),
                            Modifier.size(40.dp).background(scrim, Ds.FullShape).padding(Ds.s2), tint = Color.White)
                    }
                }
            }
        }
    }
}
