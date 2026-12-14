package de.gebites.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.nayuki.qrcodegen.QrCode

/** Modules of white around a QR code, as the standard asks, so scanners find its edge on any background. */
private const val QUIET_ZONE = 4

/**
 * [text] as a QR code (error correction M), dark on white with its quiet zone, filling [modifier]'s square; read out
 * as [description].
 */
@Composable
fun QrCodeView(
    text: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val qr = remember(text) { QrCode.encodeText(text, QrCode.Ecc.MEDIUM) }
    Canvas(modifier.semantics { contentDescription = description }) {
        val modules = qr.size + 2 * QUIET_ZONE
        val cell = minOf(size.width, size.height) / modules
        drawRect(Color.White, size = Size(cell * modules, cell * modules))
        // Slightly larger cells, so neighbours overlap instead of leaving hairlines between them
        val drawn = Size(cell + 0.5f, cell + 0.5f)
        for (y in 0 until qr.size) {
            for (x in 0 until qr.size) {
                if (qr.getModule(x, y)) {
                    drawRect(Color.Black, Offset((x + QUIET_ZONE) * cell, (y + QUIET_ZONE) * cell), drawn)
                }
            }
        }
    }
}
