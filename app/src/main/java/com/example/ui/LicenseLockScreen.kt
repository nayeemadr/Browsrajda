package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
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
import com.example.security.GateUiState
import com.example.security.LockReason
import com.example.ui.theme.InterFont
import com.example.ui.theme.SpaceGroteskFont
import kotlinx.coroutines.delay

@Composable
fun LicenseLockScreen(
    gateState: GateUiState,
    onRetryVerify: () -> Unit,
    onOpenGitHubApprove: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = true) {}

    val context = LocalContext.current
    val hwid = gateState.hwid
    val isChecking = gateState is GateUiState.Checking
    val lockedState = gateState as? GateUiState.Locked
    val reason = lockedState?.reason

    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "lock_orbit")
    val outerAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8000, easing = LinearEasing),
        ),
        label = "outer_spin",
    )
    val innerAngle by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 18000, easing = LinearEasing),
        ),
        label = "inner_spin",
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.28f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse",
    )

    val bgColor = Color(0xFF070C16)
    val cyan = Color(0xFF66D9F2)
    val violet = Color(0xFF9B9BFF)
    val green = Color(0xFF55DFB0)
    val amber = Color(0xFFFFB768)
    val muted = Color(0xFF8A9AB2)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor),
        contentAlignment = Alignment.TopCenter,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x2B46CFFF), Color.Transparent),
                    center = Offset(size.width * 0.15f, size.height * 0.08f),
                    radius = size.width * 0.72f,
                ),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x26685CFF), Color.Transparent),
                    center = Offset(size.width * 0.92f, size.height * 0.34f),
                    radius = size.width * 0.65f,
                ),
            )
            val step = 34.dp.toPx()
            val gridColor = Color(0x07FFFFFF)
            var x = 0f
            while (x < size.width) {
                drawLine(
                    color = gridColor,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height * 0.88f),
                    strokeWidth = 1f,
                )
                x += step
            }
            var y = 0f
            while (y < size.height * 0.88f) {
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1f,
                )
                y += step
            }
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
                                    listOf(Color(0xFF88F2FF), Color(0xFF57C0FF), Color(0xFF8D94FF)),
                                ),
                            )
                            .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val badgeText = remember {
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = Color.White)) {
                                    append("M")
                                }
                                withStyle(SpanStyle(color = Color(0xFFD7E2FF))) {
                                    append("A")
                                }
                            }
                        }
                        Text(
                            text = badgeText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = SpaceGroteskFont,
                            letterSpacing = (-1).sp,
                        )
                    }

                    Spacer(modifier = Modifier.width(11.dp))

                    Column {
                        Text(
                            text = "META AUTO PRO",
                            modifier = Modifier.testTag("lock_brand_title"),
                            color = Color(0xFFF3F6FF),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = SpaceGroteskFont,
                            letterSpacing = 1.25.sp,
                        )
                        Text(
                            text = "AUTOMATION SUITE",
                            color = Color(0xFF8D9ABD),
                            fontSize = 9.sp,
                            fontFamily = InterFont,
                            letterSpacing = 2.3.sp,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0x08FFFFFF))
                        .border(1.dp, Color(0x1FBECEFF), RoundedCornerShape(99.dp))
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (reason == LockReason.TAMPERED) amber else green),
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = "SECURE CHECK",
                        color = Color(0xFFB8C7DF),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = InterFont,
                        letterSpacing = 0.8.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(26.dp))

            Box(
                modifier = Modifier.size(124.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x4265E3FF), Color.Transparent),
                        ),
                        radius = size.minDimension * 0.45f,
                    )
                    rotate(degrees = outerAngle, pivot = center) {
                        drawCircle(
                            color = Color(0x407CE0FF),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                        drawArc(
                            brush = Brush.sweepGradient(
                                listOf(cyan, violet, Color.Transparent, Color.Transparent),
                            ),
                            startAngle = 0f,
                            sweepAngle = 150f,
                            useCenter = false,
                            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                    rotate(degrees = innerAngle, pivot = center) {
                        drawCircle(
                            color = Color(0x358CC5FF),
                            radius = (size.minDimension / 2f) - 10.dp.toPx(),
                            style = Stroke(
                                width = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f),
                            ),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF26305D), Color(0xFF131935)),
                            ),
                        )
                        .border(1.dp, Color(0x45A8BDFF), RoundedCornerShape(26.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = "Device authentication shield",
                        modifier = Modifier.size(38.dp),
                        tint = Color(0xFF8DF4F4),
                    )
                    if (isChecking) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(Color(0xFF8DF4F4)),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = amber,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "DEVICE AUTHENTICATION",
                color = cyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = InterFont,
                letterSpacing = 3.sp,
            )

            Spacer(modifier = Modifier.height(8.dp))

            val headline = when {
                isChecking -> "Verifying your device"
                reason == LockReason.OFFLINE_OR_ERROR -> "Connection required"
                reason == LockReason.TAMPERED -> "Security check failed"
                else -> "Activation required"
            }
            val subtitle = if (isChecking) {
                "Please wait while META AUTO PRO securely checks your license."
            } else {
                lockedState?.detailMessage ?: "This device is not registered in the license list yet."
            }

            Text(
                text = headline,
                modifier = Modifier.testTag("lock_headline"),
                color = Color(0xFFF3F6FF),
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = SpaceGroteskFont,
                letterSpacing = (-1).sp,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = subtitle,
                modifier = Modifier.widthIn(max = 310.dp),
                color = muted,
                fontSize = 13.sp,
                fontFamily = InterFont,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
            )

            Spacer(modifier = Modifier.height(22.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(25.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xED151D32), Color(0xF20D1325)),
                        ),
                    )
                    .border(1.dp, Color(0x1FBECEFF), RoundedCornerShape(25.dp))
                    .padding(19.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(start = 46.dp, top = 13.dp, end = 46.dp)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Color(0x1AFFFFFF)),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LockStepNode(
                            label = "CONNECTED",
                            state = if (reason == LockReason.OFFLINE_OR_ERROR) {
                                StepVisualState.WARNING
                            } else {
                                StepVisualState.DONE
                            },
                            pulseAlpha = pulseAlpha,
                        )
                        LockStepNode(
                            label = "DEVICE READ",
                            state = if (isChecking) StepVisualState.RUNNING else StepVisualState.DONE,
                            pulseAlpha = pulseAlpha,
                        )
                        LockStepNode(
                            label = "LICENSE",
                            state = if (isChecking) StepVisualState.RUNNING else StepVisualState.WARNING,
                            pulseAlpha = pulseAlpha,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(19.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF1B234B), Color(0xFF171E39), Color(0xFF212442)),
                            ),
                        )
                        .border(1.dp, Color(0x38849FFF), RoundedCornerShape(19.dp)),
                ) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0x3374B8D6), Color.Transparent),
                            ),
                            radius = size.width * 0.45f,
                            center = Offset(size.width, 0f),
                        )
                        val cornerCenter = Offset(
                            size.width - 10.dp.toPx(),
                            size.height + 30.dp.toPx(),
                        )
                        drawCircle(
                            color = Color(0x12A699FF),
                            radius = 90.dp.toPx(),
                            center = cornerCenter,
                            style = Stroke(width = 1.dp.toPx()),
                        )
                        drawCircle(
                            color = Color(0x08A699FF),
                            radius = 110.dp.toPx(),
                            center = cornerCenter,
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(17.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "YOUR DEVICE ID",
                                color = Color(0xFF9FADCB),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = InterFont,
                                letterSpacing = 1.5.sp,
                            )

                            val statusText = when {
                                isChecking -> "CHECKING"
                                reason == LockReason.OFFLINE_OR_ERROR -> "OFFLINE"
                                reason == LockReason.TAMPERED -> "BLOCKED"
                                else -> "NOT ACTIVATED"
                            }
                            val statusBg = if (isChecking) Color(0xFF16373C) else Color(0xFF482C1F)
                            val statusFg = if (isChecking) Color(0xFF6DD4BD) else Color(0xFFFFBD8A)
                            val statusBorder = if (isChecking) Color(0x354C9BAD) else Color(0x44E68F3B)

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(statusBg)
                                    .border(1.dp, statusBorder, RoundedCornerShape(99.dp))
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = statusText,
                                    color = statusFg,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = InterFont,
                                    letterSpacing = 0.8.sp,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        val formattedHwid = remember(hwid) {
                            buildAnnotatedString {
                                val segments = hwid.split("-")
                                segments.forEachIndexed { index, segment ->
                                    withStyle(SpanStyle(color = Color(0xFFF3F6FF))) {
                                        append(segment)
                                    }
                                    if (index < segments.lastIndex) {
                                        withStyle(SpanStyle(color = Color(0xFF7685A1))) {
                                            append("-")
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = formattedHwid,
                            modifier = Modifier.testTag("device_hwid_text"),
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = SpaceGroteskFont,
                            letterSpacing = 1.sp,
                            maxLines = 1,
                        )

                        Spacer(modifier = Modifier.height(15.dp))

                        val copyBg by animateColorAsState(
                            targetValue = if (copied) Color(0xFFDFEBDA) else Color(0x0DFFFFFF),
                            label = "copy_bg",
                        )
                        val copyFg by animateColorAsState(
                            targetValue = if (copied) Color(0xFF05835B) else Color(0xFFEDF2FF),
                            label = "copy_fg",
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(copyBg)
                                .border(
                                    width = 1.dp,
                                    color = if (copied) Color(0xFFDFEBDA) else Color(0x20FFFFFF),
                                    shape = RoundedCornerShape(13.dp),
                                )
                                .clickable {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Device ID", hwid))
                                    copied = true
                                }
                                .testTag("copy_hwid_button"),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                contentDescription = "Copy Device ID",
                                modifier = Modifier.size(16.dp),
                                tint = copyFg,
                            )
                            Spacer(modifier = Modifier.width(9.dp))
                            Text(
                                text = if (copied) "DEVICE ID COPIED" else "COPY DEVICE ID",
                                color = copyFg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = InterFont,
                                letterSpacing = 0.4.sp,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 3.dp, top = 16.dp, end = 3.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .size(23.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF263051)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "i",
                            color = Color(0xFFA08FFF),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = SpaceGroteskFont,
                        )
                    }

                    Spacer(modifier = Modifier.width(11.dp))

                    val infoText = remember {
                        buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    color = Color(0xFFE4E9F7),
                                    fontWeight = FontWeight.Bold,
                                ),
                            ) {
                                append("Activation required. ")
                            }
                            append("Copy your device ID and request license activation, then tap Verify Access to unlock.")
                        }
                    }

                    Text(
                        text = infoText,
                        color = muted,
                        fontSize = 11.sp,
                        fontFamily = InterFont,
                        lineHeight = 17.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            if (isChecking) {
                                listOf(Color(0xFF2B3563), Color(0xFF333563))
                            } else {
                                listOf(Color(0xFF5271FF), Color(0xFF7870F4), Color(0xFF9A71EF))
                            },
                        ),
                    )
                    .border(1.dp, Color(0x55B8D0FF), RoundedCornerShape(16.dp))
                    .clickable(enabled = !isChecking) { onRetryVerify() }
                    .testTag("verify_access_button"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color.White,
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "VERIFYING LICENSE...",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = InterFont,
                        letterSpacing = 0.3.sp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Verify Access",
                        modifier = Modifier.size(18.dp),
                        tint = Color.White,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (reason == LockReason.OFFLINE_OR_ERROR) {
                            "RETRY VERIFICATION"
                        } else {
                            "VERIFY ACCESS"
                        },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = InterFont,
                        letterSpacing = 0.3.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(Color(0x1455DFB0))
                    .border(1.dp, Color(0x5555DFB0), RoundedCornerShape(15.dp))
                    .clickable(enabled = !isChecking) { onOpenGitHubApprove() }
                    .testTag("open_github_approve_button"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.CloudDone,
                    contentDescription = "Approve key on GitHub",
                    modifier = Modifier.size(18.dp),
                    tint = green,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "APPROVE KEY ON GITHUB",
                    color = green,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = InterFont,
                    letterSpacing = 0.4.sp,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            val footerText = remember {
                buildAnnotatedString {
                    append("Protected access for ")
                    withStyle(SpanStyle(color = Color(0xFF90A7D5))) {
                        append("META AUTO PRO")
                    }
                    append("\nLicense status is checked online when the app opens.")
                }
            }

            Text(
                text = footerText,
                color = Color(0xFF64758E),
                fontSize = 10.sp,
                fontFamily = InterFont,
                letterSpacing = 0.25.sp,
                textAlign = TextAlign.Center,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun LockStepNode(
    label: String,
    state: StepVisualState,
    pulseAlpha: Float,
) {
    val dotBg = when (state) {
        StepVisualState.DONE -> Color(0xFF16373C)
        StepVisualState.RUNNING -> Color(0xFF1F2A55)
        StepVisualState.WARNING -> Color(0xFF482C1F)
    }
    val dotBorder = when (state) {
        StepVisualState.DONE -> Color(0x664BC29D)
        StepVisualState.RUNNING -> Color(0xFF7694FF)
        StepVisualState.WARNING -> Color(0xFFD7884B)
    }
    val dotFg = when (state) {
        StepVisualState.DONE -> Color(0xFF55DFB0)
        StepVisualState.RUNNING -> Color(0xFF90A8FF)
        StepVisualState.WARNING -> Color(0xFFFFB768)
    }
    val labelColor = when (state) {
        StepVisualState.DONE, StepVisualState.RUNNING -> Color(0xFFDBE2FF)
        StepVisualState.WARNING -> Color(0xFFF3B792)
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(27.dp)
                .clip(CircleShape)
                .background(dotBg)
                .border(1.dp, dotBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                StepVisualState.DONE -> {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = dotFg,
                    )
                }
                StepVisualState.RUNNING -> {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(dotFg),
                    )
                }
                StepVisualState.WARNING -> {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = dotFg,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        Text(
            text = label,
            color = labelColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = InterFont,
            letterSpacing = 0.2.sp,
        )
    }
}
