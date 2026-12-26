package io.github.keelmatrix.keelcent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.QrCode
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import io.github.keelmatrix.keelcent.R
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val invitationPattern = Regex("[a-f0-9]{64}")
internal const val QR_SIDE = 768

class InvitationFiles : FileProvider()

// Encode only the opaque invitation code. Keep the QR quiet zone and pixels unfiltered.
internal fun invitationPixels(code: String): IntArray {
    require(invitationPattern.matches(code))
    val matrix = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, QR_SIDE, QR_SIDE)
    return IntArray(QR_SIDE * QR_SIDE) { if (matrix[it % QR_SIDE, it / QR_SIDE]) 0xFF000000.toInt() else -1 }
}

// Keep at most four recently shared PNGs. Each grant applies to one randomly named file.
@Synchronized
private fun imageShare(context: Context, bitmap: Bitmap): Intent {
    val directory = File(context.cacheDir, "invitation-qr")
    check(directory.isDirectory || directory.mkdirs())
    val now = System.currentTimeMillis()
    checkNotNull(directory.listFiles()).filter { it.isFile }.sortedByDescending { it.lastModified() }
        .forEachIndexed { index, file ->
            if (index >= 3 || now - file.lastModified() !in 0L..900_000L) check(file.delete() || !file.exists())
        }
    val file = File.createTempFile("qr-", ".png", directory)
    try {
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.invitation-files", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
}

@Composable
internal fun InvitationCode(code: String) {
    val context = LocalContext.current
    val label = stringResource(R.string.co_code)
    val imageLabel = stringResource(R.string.co_share_image)
    val scope = rememberCoroutineScope()
    var sharing by remember(code) { mutableStateOf(false) }
    var feedback by remember(code) { mutableIntStateOf(0) }
    val image by produceState<Bitmap?>(null, code) {
        value = withContext(Dispatchers.Default) {
            Bitmap.createBitmap(invitationPixels(code), QR_SIDE, QR_SIDE, Bitmap.Config.ARGB_8888)
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        image?.let {
            Image(it.asImageBitmap(), stringResource(R.string.co_qr), modifier = Modifier.size(216.dp),
                filterQuality = FilterQuality.None)
        }
        Text(code, Modifier.padding(vertical = 12.dp), fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = {
                feedback = try {
                    val clip = ClipData.newPlainText(label, code)
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                    R.string.co_copied
                } catch (_: RuntimeException) {
                    R.string.co_share_error
                }
            }) {
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.co_copy))
            }
            Button(onClick = {
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, code)
                feedback = try {
                    context.startActivity(Intent.createChooser(share, label))
                    0
                } catch (_: RuntimeException) {
                    R.string.co_share_error
                }
            }) {
                Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.co_share))
            }
            OutlinedButton(enabled = image != null && !sharing, onClick = {
                val bitmap = image ?: return@OutlinedButton
                scope.launch {
                    sharing = true
                    try {
                        val intent = withContext(Dispatchers.IO) { imageShare(context.applicationContext, bitmap) }
                        context.startActivity(Intent.createChooser(intent, imageLabel))
                        feedback = 0
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        feedback = R.string.co_share_error
                    } finally {
                        sharing = false
                    }
                }
            }) {
                Icon(Icons.Rounded.QrCode, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(imageLabel)
            }
        }
        if (feedback != 0) ManagementHint(stringResource(feedback))
    }
}

// Read just the image the user picked. Limit decoded dimensions before allocating the pixel buffer.
private fun decode(context: Context, uri: Uri): String {
    require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val max = maxOf(info.size.width, info.size.height)
        if (max > 1600) decoder.setTargetSampleSize((max - 1) / 1600 + 1)
    }
    val width = bitmap.width
    val height = bitmap.height
    val pixels = try {
        require(width in 1..1600 && height in 1..1600)
        IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
    } finally {
        bitmap.recycle()
    }
    return decodeInvitationPixels(width, height, pixels)
}

internal fun decodeInvitationPixels(width: Int, height: Int, pixels: IntArray): String {
    val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels)))
    val value = QRCodeReader().decode(image, mapOf(DecodeHintType.TRY_HARDER to true)).text.trim()
    require(invitationPattern.matches(value))
    return value
}

@Composable
internal fun ScanInvitation(enabled: Boolean, onCode: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            reading = true
            failed = false
            try {
                onCode(withContext(Dispatchers.IO) { decode(context, uri) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                reading = false
            }
        }
    }
    ManagementAction(R.string.co_scan, Icons.Rounded.QrCodeScanner, enabled && !reading) {
        try {
            picker.launch("image/*")
        } catch (_: RuntimeException) {
            failed = true
        }
    }
    if (reading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (failed) Text(stringResource(R.string.co_qr_error), color = MaterialTheme.colorScheme.error)
}
