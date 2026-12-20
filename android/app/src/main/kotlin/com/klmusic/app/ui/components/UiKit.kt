package com.klmusic.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.klmusic.app.data.CoverLoader
import com.klmusic.app.ui.theme.Klm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// ------------------------------------------------------------------ 文本

@Composable
fun Label(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = Klm.BodySize,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Klm.TextMain,
    maxLines: Int = 1,
    align: TextAlign = TextAlign.Start,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    letterSpacing: TextUnit = TextUnit.Unspecified
) {
    com.klmusic.app.ui.skins.SkinText(
        text = text,
        modifier = modifier,
        size = size,
        weight = weight,
        color = color,
        maxLines = maxLines,
        align = align,
        lineHeight = lineHeight,
        overflow = overflow
    )
}

// ------------------------------------------------------------------ 点击动画

@Composable
fun Modifier.scaledClickable(
    enabled: Boolean = true,
    scaleTo: Float = 0.96f,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 按压反馈改成「着色 + 轻微内缩边距」：不使用 graphicsLayer，
    // 避免离屏图层让 COUI 的 backdrop 采样到空层（黑块）。
    val tint by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.10f else 0f,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = 0.45f,
            stiffness = 900f
        ),
        label = "press-tint"
    )
    return this
        .drawWithContent {
            drawContent()
            if (tint > 0.001f) {
                drawRect(color = Color.Black.copy(alpha = tint * 0.5f))
            }
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
}

/** 大块卡片的按压：整块缩放（含背景），不做变色。 */
@Composable
fun Modifier.pressedClickable(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier = scaledClickable(enabled = enabled, scaleTo = 0.972f, onClick = onClick)

/** 页面入场：淡入 + 轻微位移，带回弹。 */
@Composable
fun Modifier.pageEnter(fromRight: Boolean = false): Modifier {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(200),
        label = "page-alpha"
    )
    val shift by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (shown) 0.dp else 26.dp,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 340f),
        label = "page-shift"
    )
    return this.graphicsLayer {
        this.alpha = alpha
        translationX = if (fromRight) shift.toPx() else 0f
        translationY = if (fromRight) 0f else shift.toPx()
    }
}

// ------------------------------------------------------------------ 图标

@Composable
fun Glyph(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = Klm.TextMain
) {
    val painter = rememberVectorPainter(icon)
    Image(
        painter = painter,
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint)
    )
}

// ------------------------------------------------------------------ 容器

@Composable
fun KlmCard(
    modifier: Modifier = Modifier,
    corner: Dp = Klm.Corner,
    color: Color = Klm.Surface,
    border: Color = Klm.Line,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .shadow(elevation = 0.5.dp, shape = shape, ambientColor = Color(0x14000000), spotColor = Color(0x14000000))
            .clip(shape)
            .background(color)
            .border(1.dp, border, shape)
            .then(if (onClick != null) Modifier.pressedClickable(onClick = onClick) else Modifier)
    ) {
        content()
    }
}

// ------------------------------------------------------------------ 按钮

@Composable
fun PrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val bg = if (enabled) Klm.Primary else Color(0xFFBFD6F8)
    Row(
        modifier = modifier
            .heightIn(min = 46.dp)
            .clip(RoundedCornerShape(Klm.CornerSmall))
            .background(
                Brush.verticalGradient(listOf(bg, if (enabled) Klm.PrimaryDeep else bg))
            )
            .scaledClickable(enabled = enabled, scaleTo = 0.94f, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Glyph(icon, size = 18.dp, tint = Color.White)
            Spacer(Modifier.width(8.dp))
        }
        Label(text, size = 15.sp, weight = FontWeight.SemiBold, color = Color.White)
    }
}

@Composable
fun SoftButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = Klm.Primary,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Klm.CornerSmall))
            .background(Klm.SkyLight)
            .scaledClickable(scaleTo = 0.94f, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Glyph(icon, size = 18.dp, tint = tint)
            Spacer(Modifier.width(8.dp))
        }
        Label(text, size = 14.sp, weight = FontWeight.Medium, color = tint)
    }
}

@Composable
fun IconButtonSoft(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    tint: Color = Klm.TextMain,
    background: Color = Color.Transparent,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(background)
            .scaledClickable(scaleTo = 0.9f, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Glyph(icon, size = size * 0.5f, tint = tint)
    }
}

// ------------------------------------------------------------------ 封面（带 3 秒超时 + 3 次重试）

@Composable
fun CoverImage(
    url: String?,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    corner: Dp = 14.dp,
    fillWidth: Boolean = false,
    fallbackText: String = "",
    onFailed: () -> Unit = {}
) {
    var bitmap by remember(url) { mutableStateOf(url?.let { CoverLoader.cached(it) }) }
    var attempt by remember(url) { mutableIntStateOf(1) }

    LaunchedEffect(url, attempt) {
        if (url.isNullOrBlank() || bitmap != null) return@LaunchedEffect
        val loaded = withTimeoutOrNull(3000L) {
            withContext(Dispatchers.IO) { CoverLoader.load(url) }
        }
        if (loaded != null) {
            bitmap = loaded
        } else if (attempt < 3) {
            attempt += 1
        } else {
            onFailed()
        }
    }

    val shape = RoundedCornerShape(corner)
    val container = if (fillWidth) {
        modifier.fillMaxWidth().aspectRatio(1f)
    } else {
        modifier.size(size)
    }

    BoxWithConstraints(
        modifier = container
            .clip(shape)
            .background(Brush.linearGradient(listOf(Klm.SkyLight, Klm.SkyLighter))),
        contentAlignment = Alignment.Center
    ) {
        val side = maxWidth
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(shape),
                contentScale = ContentScale.Crop
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(Icons.Filled.MusicNote, size = side * 0.34f, tint = Klm.Primary.copy(alpha = 0.65f))
                if (fallbackText.isNotBlank() && side >= 44.dp) {
                    Label(
                        fallbackText.take(1),
                        size = (side.value * 0.16f).sp,
                        color = Klm.Primary.copy(alpha = 0.5f),
                        weight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 搜索输入框

@Composable
fun KlmSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String = "搜索歌曲、歌手",
    autoFocus: Boolean = false,
    onSubmit: () -> Unit = {}
) {
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    if (autoFocus) {
        LaunchedEffect(Unit) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(Klm.Corner))
            .background(Klm.SkyLight)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Glyph(Icons.Filled.Search, size = 19.dp, tint = Klm.Primary.copy(alpha = 0.85f))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Label(hint, size = 15.sp, color = Klm.TextFaint)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
                singleLine = true,
                textStyle = TextStyle(color = Klm.TextMain, fontSize = 15.sp),
                cursorBrush = SolidColor(Klm.Primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() })
            )
        }
        if (value.isNotEmpty()) {
            Glyph(
                Icons.Filled.Close,
                modifier = Modifier.scaledClickable(scaleTo = 0.85f) { onValueChange("") },
                size = 18.dp,
                tint = Klm.TextFaint
            )
        }
    }
}

// ------------------------------------------------------------------ 标签 chips

@Composable
fun KeywordChip(
    text: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(if (highlighted) Klm.SkyLight else Color(0xFFF3F7FD), label = "chip-bg")
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .scaledClickable(scaleTo = 0.93f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (highlighted) {
            Glyph(Icons.Filled.MusicNote, size = 13.dp, tint = Klm.Primary)
            Spacer(Modifier.width(5.dp))
        }
        Label(
            text,
            size = 13.sp,
            color = if (highlighted) Klm.PrimaryDeep else Klm.TextSub,
            weight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1
        )
    }
}

// ------------------------------------------------------------------ 小节标题

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null
) {
    val nonKlui = true
    // 没有副标题/右侧操作时，交给组件库的小节标题（Miuix SmallTitle / COUI GroupTitle + 分隔线）
    if (nonKlui && subtitle == null && (action == null || onAction == null)) {
        com.klmusic.app.ui.skins.SkinSectionTitle(title, modifier.fillMaxWidth())
        return
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!nonKlui) {
            Box(
                Modifier
                    .size(width = 4.dp, height = 16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Klm.Primary)
            )
            Spacer(Modifier.width(8.dp))
        }
        Label(
            title,
            size = if (nonKlui) 15.sp else Klm.SectionSize,
            weight = FontWeight.Bold,
            color = Klm.TextMain
        )
        if (subtitle != null) {
            Spacer(Modifier.width(8.dp))
            Label(subtitle, size = Klm.TinySize, color = Klm.TextFaint, maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        if (action != null && onAction != null) {
            Label(
                action,
                size = 13.sp,
                color = Klm.Primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .scaledClickable(scaleTo = 0.92f, onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ 进度条

@Composable
fun ThinProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = Klm.Primary,
    track: Color = Klm.SkyLight,
    height: Dp = 4.dp,
    rounded: Boolean = true
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(if (rounded) RoundedCornerShape(99.dp) else RoundedCornerShape(0.dp))
            .background(track)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .fillMaxSize()
                .background(color)
        )
    }
}

// ------------------------------------------------------------------ 空状态

@Composable
fun EmptyState(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.MusicNote
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(Klm.SkyLight),
            contentAlignment = Alignment.Center
        ) {
            Glyph(icon, size = 28.dp, tint = Klm.Primary.copy(alpha = 0.8f))
        }
        Spacer(Modifier.height(12.dp))
        Label(title, size = 15.sp, weight = FontWeight.Medium, color = Klm.TextSub, align = TextAlign.Center)
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Label(subtitle, size = 13.sp, color = Klm.TextFaint, align = TextAlign.Center)
        }
    }
}

// ------------------------------------------------------------------ 加载指示

@Composable
fun LoadingDot(size: Dp = 22.dp, color: Color = Klm.Primary) {
    val transition = rememberInfiniteTransition(label = "spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing)
        ),
        label = "angle"
    )
    androidx.compose.foundation.Canvas(
        modifier = Modifier
            .size(size)
            .graphicsLayer { rotationZ = angle }
    ) {
        drawArc(
            color = color,
            startAngle = 20f,
            sweepAngle = 280f,
            useCenter = false,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = size.toPx() / 8f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
        )
    }
}
