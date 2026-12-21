package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.model.PlayerPosition
import com.example.model.PlayerStats
import com.example.ui.theme.PitchEmerald
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

private val remoteAvatarCache = LruCache<String, Bitmap>(32)

fun buildPositionList(
    primary: PlayerPosition,
    secondary: PlayerPosition?,
): List<PlayerPosition> = listOfNotNull(primary, secondary?.takeIf { it != primary })

/**
 * Redimensiona y comprime una imagen seleccionada de la galería a JPEG <= ~28 KB
 * y la devuelve en Base64 (<= ~38.000 caracteres, apta para Firestore).
 */
fun encodeUriToAvatarBase64(
    context: Context,
    uri: Uri,
    maxSizePx: Int = 160,
): String? {
    return try {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outHeight / (sampleSize * 2) >= maxSizePx &&
            bounds.outWidth / (sampleSize * 2) >= maxSizePx
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val orientation = try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val rotated = rotateIfNeeded(decoded, orientation)
        if (rotated !== decoded) decoded.recycle()

        val cropSize = minOf(rotated.width, rotated.height)
        val x = (rotated.width - cropSize) / 2
        val y = (rotated.height - cropSize) / 2
        val square = if (cropSize > 0 && (rotated.width != rotated.height)) {
            Bitmap.createBitmap(rotated, x, y, cropSize, cropSize)
        } else {
            rotated
        }
        if (square !== rotated) rotated.recycle()

        val targetSize = minOf(cropSize, maxSizePx).coerceAtLeast(1)
        val scaled = if (square.width > targetSize || square.height > targetSize) {
            Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
        } else {
            square
        }
        if (scaled !== square) square.recycle()

        val qualities = listOf(75, 60, 45, 30)
        var resultBytes: ByteArray? = null
        for (q in qualities) {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, q, out)
            resultBytes = out.toByteArray()
            if (resultBytes.size <= 28_000) break
        }
        scaled.recycle()

        val finalBytes = resultBytes ?: return null
        if (finalBytes.size > 32_000) return null
        Base64.encodeToString(finalBytes, Base64.NO_WRAP)
    } catch (_: Exception) {
        null
    }
}

private fun rotateIfNeeded(bitmap: Bitmap, orientation: Int): Bitmap {
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> return bitmap
    }
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

@Composable
fun PlayerAvatar(
    displayName: String,
    avatarBase64: String = "",
    photoUrl: String = "",
    size: Dp = 42.dp,
    containerColor: Color = PitchEmerald,
    contentColor: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    val localBitmap: ImageBitmap? = remember(avatarBase64) {
        if (avatarBase64.isBlank()) null
        else try {
            val bytes = Base64.decode(avatarBase64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } catch (_: Exception) {
            null
        }
    }

    var remoteBitmap by remember(photoUrl, avatarBase64) {
        mutableStateOf(
            if (avatarBase64.isBlank() && photoUrl.isNotBlank()) remoteAvatarCache.get(photoUrl)?.asImageBitmap()
            else null
        )
    }

    LaunchedEffect(photoUrl, avatarBase64) {
        if (avatarBase64.isNotBlank() || photoUrl.isBlank() || remoteBitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            remoteAvatarCache.get(photoUrl)?.let { return@withContext it }
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(photoUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                }
                conn.inputStream.use { stream ->
                    BitmapFactory.decodeStream(stream)?.also { bmp ->
                        remoteAvatarCache.put(photoUrl, bmp)
                    }
                }
            } catch (_: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }
        if (loaded != null) {
            remoteBitmap = loaded.asImageBitmap()
        }
    }

    val shownBitmap = localBitmap ?: remoteBitmap

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        if (shownBitmap != null) {
            Image(
                bitmap = shownBitmap,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = displayName.trim().take(2).uppercase().ifEmpty { "FC" },
                style = if (size >= 52.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge,
                color = contentColor,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun DualPositionSelector(
    primary: PlayerPosition,
    secondary: PlayerPosition?,
    onPrimarySelected: (PlayerPosition) -> Unit,
    onSecondarySelected: (PlayerPosition?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Posición principal",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PlayerPosition.entries.forEach { pos ->
                    FilterChip(
                        selected = primary == pos,
                        onClick = {
                            onPrimarySelected(pos)
                            if (secondary == pos) onSecondarySelected(null)
                        },
                        label = { Text(pos.code, fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.height(44.dp)
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Posición secundaria (opcional)",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = secondary == null,
                    onClick = { onSecondarySelected(null) },
                    label = { Text("Ninguna") },
                    modifier = Modifier.height(44.dp)
                )
                PlayerPosition.entries.filter { it != primary }.forEach { pos ->
                    FilterChip(
                        selected = secondary == pos,
                        onClick = {
                            onSecondarySelected(if (secondary == pos) null else pos)
                        },
                        label = { Text(pos.code) },
                        modifier = Modifier.height(44.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun OverallBadge(
    overall: Int,
    modifier: Modifier = Modifier,
) {
    val safeRating = overall.coerceIn(1, 99)
    val (bg, fg) = when {
        safeRating >= 85 -> Color(0xFFF5C542) to Color(0xFF1F1600)
        safeRating >= 70 -> PitchEmerald to Color.White
        else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
    ) {
        Text(
            text = "$safeRating",
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun PlayerStatsEditor(
    stats: PlayerStats,
    onStatsChange: (PlayerStats) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val overall = stats.calculateOverall()
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Estadísticas de jugador", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (enabled) "Del 1 al 99 (ponte lo que creas… o lo que te atrevas)."
                    else "Tus notas han sido fijadas por el administrador.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("MED", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OverallBadge(overall = overall)
            }
        }

        StatSliderRow("Ritmo (RIT)", stats.ritmo, enabled) { onStatsChange(stats.copy(ritmo = it)) }
        StatSliderRow("Tiro (TIR)", stats.tiro, enabled) { onStatsChange(stats.copy(tiro = it)) }
        StatSliderRow("Pase (PAS)", stats.pase, enabled) { onStatsChange(stats.copy(pase = it)) }
        StatSliderRow("Regate (REG)", stats.regate, enabled) { onStatsChange(stats.copy(regate = it)) }
        StatSliderRow("Defensa (DEF)", stats.defensa, enabled) { onStatsChange(stats.copy(defensa = it)) }
        StatSliderRow("Físico (FIS)", stats.fisico, enabled) { onStatsChange(stats.copy(fisico = it)) }
    }
}

@Composable
private fun StatSliderRow(
    label: String,
    value: Int,
    enabled: Boolean,
    onValueChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(
                text = "${value.coerceIn(1, 99)}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (enabled) PitchEmerald else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Slider(
            value = value.coerceIn(1, 99).toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(1, 99)) },
            valueRange = 1f..99f,
            enabled = enabled,
            modifier = Modifier.height(30.dp)
        )
    }
}