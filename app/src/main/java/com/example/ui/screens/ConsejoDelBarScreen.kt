package com.example.ui.screens

import android.media.MediaPlayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.VolumeMute
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ConsejoDelBarCase
import com.example.ui.components.OverallBadge
import com.example.ui.components.PlayerAvatar

@Composable
fun ConsejoDelBarScreen(
    case: ConsejoDelBarCase,
    currentUserId: String,
    isBusy: Boolean,
    canCloseCase: Boolean,
    onVote: (voteYes: Boolean) -> Unit,
    onCloseCase: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var isMuted by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }

    val memeResId = remember(context) {
        context.resources.getIdentifier("meme_consejo_bar", "drawable", context.packageName)
    }

    val mediaPlayer = remember(context) {
        try {
            val resId = context.resources.getIdentifier("cantos_gregorianos", "raw", context.packageName)
            if (resId != 0) {
                MediaPlayer.create(context, resId)?.apply {
                    isLooping = true
                    setVolume(0.7f, 0.7f)
                    start()
                }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    DisposableEffect(mediaPlayer) {
        visible = true
        onDispose {
            try {
                if (mediaPlayer?.isPlaying == true) mediaPlayer.stop()
            } catch (_: Exception) {
            }
            mediaPlayer?.release()
        }
    }

    LaunchedEffect(isMuted, mediaPlayer) {
        val vol = if (isMuted) 0f else 0.7f
        try {
            mediaPlayer?.setVolume(vol, vol)
        } catch (_: Exception) {
        }
    }

    val isOffender = case.id == currentUserId
    val totalYes = case.votesYes.size
    val totalNo = case.votesNo.size
    val totalVotes = totalYes + totalNo
    val hasVoted = case.votesYes.containsKey(currentUserId) || case.votesNo.containsKey(currentUserId)
    val myVoteYes = case.votesYes.containsKey(currentUserId)
    val yesRatio = if (totalVotes > 0) totalYes.toFloat() / totalVotes else 0.5f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF07100B)),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Cabecera superior
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "PACHANGAS FC · CONSEJO DEL BAR",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE5C158),
                    fontWeight = FontWeight.Bold,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (mediaPlayer != null) {
                        IconButton(onClick = { isMuted = !isMuted }) {
                            Icon(
                                imageVector = if (isMuted) Icons.Rounded.VolumeMute else Icons.Rounded.VolumeUp,
                                contentDescription = if (isMuted) "Activar audio" else "Silenciar audio",
                                tint = Color(0xFFE5C158),
                            )
                        }
                    }
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cerrar vista",
                            tint = Color(0xFFE5C158),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(800)) + scaleIn(tween(600), initialScale = 0.88f),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "EL CONSEJO DEL BAR",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Black,
                        color = Color(0xFFF2D16B),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "HA SIDO CONVOCADO",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFD4AF37),
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // Alerta de blasfemia
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF2C1010), RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFF9E2A2B), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "EL JUGADOR ${case.offenderName.uppercase()} HA INCURRIDO EN BLASFEMIA",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFF6B6B),
                    textAlign = TextAlign.Center,
                )
            }

            // Imagen del meme (con fallback seguro si todavía no existe en res/drawable)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF111814))
                    .border(2.dp, Color(0xFFD4AF37), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (memeResId != 0) {
                    Image(
                        painter = painterResource(id = memeResId),
                        contentDescription = "El Consejo del BAR",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(20.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Gavel,
                            contentDescription = null,
                            tint = Color(0xFFE5C158),
                            modifier = Modifier.size(56.dp),
                        )
                        Text(
                            text = "Sube el meme como\nres/drawable/meme_consejo_bar.jpg",
                            color = Color(0xFFB7C2BA),
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .background(Color(0xFFEFE2B9), RoundedCornerShape(8.dp))
                        .border(1.5.dp, Color(0xFF8B5A2B), RoundedCornerShape(8.dp))
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "HORA DE DELIBERAR",
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF3B2314),
                        fontSize = 14.sp,
                    )
                }
            }

            // Ficha del acusado
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF161E1A)),
                border = BorderStroke(1.dp, Color(0xFF2F4538)),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            PlayerAvatar(
                                displayName = case.offenderName,
                                avatarBase64 = case.offenderAvatarBase64,
                                photoUrl = case.offenderPhotoUrl,
                                size = 44.dp,
                            )
                            Column {
                                Text(
                                    text = case.offenderName,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                                Text(
                                    text = "¿Pretende tener esta media de crack?",
                                    fontSize = 12.sp,
                                    color = Color(0xFFA7B3AC),
                                )
                            }
                        }
                        OverallBadge(overall = case.overall)
                    }

                    HorizontalDivider(color = Color(0xFF26332A))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ConsejoStatItem("RIT", case.stats.ritmo)
                        ConsejoStatItem("TIR", case.stats.tiro)
                        ConsejoStatItem("PAS", case.stats.pase)
                        ConsejoStatItem("REG", case.stats.regate)
                        ConsejoStatItem("DEF", case.stats.defensa)
                        ConsejoStatItem("FIS", case.stats.fisico)
                    }

                    Text(
                        text = "Se ha puesto ${case.overall} de media. ¿Se le mantiene o se le baja?",
                        fontSize = 12.sp,
                        color = Color(0xFFE5C158),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Votación o veredicto en vivo
            if (isOffender) {
                ScoreboardCard(
                    headerText = "Tu destino está en manos del Consejo (no puedes votarte)",
                    headerColor = Color(0xFFE5C158),
                    totalYes = totalYes,
                    totalNo = totalNo,
                    yesRatio = yesRatio,
                )
            } else if (!hasVoted) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(
                        onClick = { onVote(true) },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E5128)),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                    ) {
                        Icon(Icons.Rounded.ThumbUp, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("SÍ (Mantener)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                    }

                    Button(
                        onClick = { onVote(false) },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7A1C1C)),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                    ) {
                        Icon(Icons.Rounded.Gavel, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("NO (¡Bájale!)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.White)
                    }
                }
            } else {
                ScoreboardCard(
                    headerText = if (myVoteYes) {
                        "Has votado: SÍ, se la mantiene"
                    } else {
                        "Has votado: NO, ¡que se la baje!"
                    },
                    headerColor = if (myVoteYes) Color(0xFF66BB6A) else Color(0xFFFF6B6B),
                    totalYes = totalYes,
                    totalNo = totalNo,
                    yesRatio = yesRatio,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { onVote(!myVoteYes) },
                        enabled = !isBusy,
                        border = BorderStroke(1.dp, Color(0xFF3E5748)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = if (myVoteYes) "Cambiar a NO" else "Cambiar a SÍ",
                            color = Color(0xFFD5DDD8),
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            if (canCloseCase) {
                OutlinedButton(
                    onClick = onCloseCase,
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, Color(0xFFE5C158)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Gavel,
                        contentDescription = null,
                        tint = Color(0xFFE5C158),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Cerrar caso (dictar sentencia)",
                        color = Color(0xFFE5C158),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            TextButton(onClick = onClose) {
                Text(
                    text = if (hasVoted || isOffender) "Cerrar deliberación" else "Decidir más tarde",
                    color = Color(0xFFE5C158),
                )
            }
        }
    }
}

@Composable
private fun ScoreboardCard(
    headerText: String,
    headerColor: Color,
    totalYes: Int,
    totalNo: Int,
    yesRatio: Float,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A211D)),
        border = BorderStroke(1.dp, Color(0xFF2F4538)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = headerText,
                fontWeight = FontWeight.Bold,
                color = headerColor,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Votación actual: $totalYes SÍ vs $totalNo NO",
                fontSize = 12.sp,
                color = Color.LightGray,
            )
            LinearProgressIndicator(
                progress = { yesRatio },
                color = Color(0xFF4CAF50),
                trackColor = Color(0xFF7A1C1C),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
            )
        }
    }
}

@Composable
private fun ConsejoStatItem(label: String, value: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 11.sp, color = Color(0xFFA7B3AC), fontWeight = FontWeight.Bold)
        Text("$value", fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Bold)
    }
}