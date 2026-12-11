package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.security.ForceUpdateInfo
import com.example.security.RuntimeEndpointAssembler
import com.example.ui.theme.InterFont
import com.example.ui.theme.SpaceGroteskFont

@Composable
fun ForceUpdateScreen(
    updateInfo: ForceUpdateInfo,
    isRefreshing: Boolean,
    onCheckAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = true) {}

    val context = LocalContext.current
    val infiniteTransition = rememberInfiniteTransition(label = "update_orbit")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = LinearEasing),
        ),
        label = "update_spin",
    )

    val bgColor = Color(4278717206L)
    val cyan = Color(4284868338L)
    val violet = Color(4288379135L)
    val amber = Color(4294953592L)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor),
        contentAlignment = Alignment.TopCenter,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(726099967), Color.Transparent),
                    center = Offset(size.width * 0.2f, size.height * 0.1f),
                    radius = size.width * 0.7f,
                ),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(677922002), Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.35f),
                    radius = size.width * 0.65f,
                ),
            )
        }

        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        Color(4287274239L),
                                        Color(4284050943L),
                                        Color(4287588863L),
                                    ),
                                ),
                            )
                            .border(1.dp, Color(1728053247), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = Color.White)) {
                                    append("M")
                                }
                                withStyle(SpanStyle(color = Color(4292410111L))) {
                                    append("A")
                                }
                            },
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = SpaceGroteskFont,
                        )
                    }
                    Spacer(modifier = Modifier.width(11.dp))
                    Column {
                        Text(
                            text = "META AUTO PRO",
                            color = Color(4294244095L),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = SpaceGroteskFont,
                            letterSpacing = 1.25.sp,
                        )
                        Text(
                            text = "UPDATE REQUIRED",
                            color = Color(4287404733L),
                            fontSize = 9.sp,
                            fontFamily = InterFont,
                            letterSpacing = 2.2.sp,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(4282987807L))
                        .border(1.dp, Color(1155902811), RoundedCornerShape(99.dp))
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "v${updateInfo.version}",
                        modifier = Modifier.testTag("update_version_badge"),
                        color = amber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = InterFont,
                        letterSpacing = 0.6.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(34.dp))

            Box(
                modifier = Modifier.size(120.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(1113947647), Color.Transparent),
                        ),
                    )
                    rotate(degrees = orbitAngle, pivot = center) {
                        drawCircle(
                            color = Color(947687423),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                        drawArc(
                            brush = Brush.sweepGradient(
                                colors = listOf(cyan, violet, Color.Transparent, Color.Transparent),
                            ),
                            startAngle = 0f,
                            sweepAngle = 170f,
                            useCenter = false,
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(4280759901L), Color(4279508277L)),
                            ),
                        )
                        .border(1.dp, Color(1168619519), RoundedCornerShape(26.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = "Required app update",
                        modifier = Modifier.size(38.dp),
                        tint = cyan,
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "MANDATORY UPDATE",
                color = cyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = InterFont,
                letterSpacing = 3.sp,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = updateInfo.title,
                modifier = Modifier.testTag("force_update_title"),
                color = Color(4294244095L),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = SpaceGroteskFont,
                letterSpacing = (-0.8).sp,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(18.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(3977584178L), Color(4061074725L)),
                        ),
                    )
                    .border(1.dp, Color(679714047), RoundedCornerShape(24.dp))
                    .padding(20.dp),
            ) {
                Text(
                    text = updateInfo.message,
                    modifier = Modifier.testTag("force_update_message"),
                    color = Color(4292272117L),
                    fontSize = 13.sp,
                    fontFamily = InterFont,
                    lineHeight = 21.sp,
                )
                if (updateInfo.updatedAt.isNotBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(cyan),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Published: ${updateInfo.updatedAt}",
                            color = Color(4287206578L),
                            fontSize = 11.sp,
                            fontFamily = InterFont,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(26.dp))

            val targetTelegramUrl = updateInfo.telegramChannelUrl.ifBlank {
                RuntimeEndpointAssembler.buildTelegramFallbackUrl()
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(4283592703L),
                                Color(4286080244L),
                                Color(4288309487L),
                            ),
                        ),
                    )
                    .border(1.dp, Color(1438698239), RoundedCornerShape(16.dp))
                    .clickable {
                        runCatching {
                            val parsed = Uri.parse(targetTelegramUrl)
                            val uri = if (parsed.scheme.equals("https", ignoreCase = true) ||
                                parsed.scheme.equals("http", ignoreCase = true)
                            ) {
                                parsed
                            } else {
                                Uri.parse(RuntimeEndpointAssembler.buildTelegramFallbackUrl())
                            }
                            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }
                    }
                    .testTag("join_telegram_button"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Join Telegram Group",
                    modifier = Modifier.size(18.dp),
                    tint = Color.White,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "JOIN TELEGRAM GROUP",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = InterFont,
                    letterSpacing = 0.4.sp,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(234881023))
                    .border(1.dp, Color(654311423), RoundedCornerShape(14.dp))
                    .clickable(enabled = !isRefreshing) { onCheckAgain() }
                    .testTag("check_update_again_button"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color(4293849855L),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(9.dp))
                    Text(
                        text = "CHECKING...",
                        color = Color(4293849855L),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = InterFont,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Check Again",
                        modifier = Modifier.size(16.dp),
                        tint = Color(4293849855L),
                    )
                    Spacer(modifier = Modifier.width(9.dp))
                    Text(
                        text = "CHECK AGAIN",
                        color = Color(4293849855L),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = InterFont,
                        letterSpacing = 0.4.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "Access remains locked until the update is cleared.",
                color = Color(4284838286L),
                fontSize = 10.sp,
                fontFamily = InterFont,
                textAlign = TextAlign.Center,
            )
        }
    }
}
