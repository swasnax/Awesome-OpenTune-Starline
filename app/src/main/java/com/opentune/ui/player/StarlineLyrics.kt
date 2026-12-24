package com.opentune.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opentune.data.lyrics.LyricLine
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private val Lilac = Color(0xFFB896FF)
private val Indigo = Color(0xFF563EFF)
private val Ink = Color(0xFFF1EDFF)

/** A whole word with its timing; syllable-synced sources are joined back into words. */
internal data class StarWord(val text: String, val startMs: Long, val line: Int)

internal fun starWords(lines: List<LyricLine>): List<StarWord> = buildList {
    lines.forEachIndexed { index, line ->
        if (line.words.isEmpty()) {
            val parts = line.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val step = ((line.endMs - line.startMs).coerceAtLeast(0) / parts.size.coerceAtLeast(1)).coerceAtMost(600)
            parts.forEachIndexed { i, part -> add(StarWord(part, line.startMs + i * step, index)) }
        } else {
            val word = StringBuilder()
            var start = 0L
            line.words.forEachIndexed { i, piece ->
                if (word.isEmpty()) start = piece.startMs
                word.append(piece.text)
                if (piece.text.lastOrNull()?.isWhitespace() == true || i == line.words.lastIndex) {
                    val text = word.toString().trim()
                    if (text.isNotEmpty()) add(StarWord(text, start, index))
                    word.clear()
                }
            }
        }
    }
}

/** Words move from star to star; each page of words draws one constellation. */
@Composable
internal fun ConstellationLyrics(
    lines: List<LyricLine>,
    position: () -> Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val words = remember(lines) { starWords(lines) }
    val starts = remember(words) { LongArray(words.size) { words[it].startMs } }
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val layouts = remember(words) {
        words.map { measurer.measure(it.text, TextStyle(fontSize = 40.sp, fontWeight = FontWeight.ExtraBold), maxLines = 1) }
    }
    val clock by rememberUpdatedState(position)
    val seek by rememberUpdatedState(onSeek)
    // Where the stars of the page on screen are, for tapping one to seek.
    val drawn = remember(words) { mutableListOf<Pair<Offset, Long>>() }

    Canvas(
        modifier.pointerInput(words) {
            detectTapGestures { tap ->
                drawn.minByOrNull { hypot(it.first.x - tap.x, it.first.y - tap.y) }
                    ?.takeIf { hypot(it.first.x - tap.x, it.first.y - tap.y) < 48.dp.toPx() }
                    ?.let { seek(it.second) }
            }
        },
    ) {
        val now = clock()
        val current = lastStartedBy(starts, now)
        drawn.clear()
        if (current < 0) {
            star(center, 8.dp.toPx(), 0.6f)
            return@Canvas
        }
        val columns = if (size.width > size.height) 6 else 3
        val rows = if (size.width > size.height) 3 else 5
        val perPage = columns * rows - 1
        val page = current / perPage
        val first = page * perPage
        val cells = (0 until columns * rows).shuffled(Random(page))
        val margin = 16.dp.toPx()
        fun place(i: Int): Offset {
            val cell = cells[i - first]
            val jitter = Random(i)
            val cellWidth = (size.width - margin * 2) / columns
            val cellHeight = size.height * 0.8f / rows
            return Offset(
                margin + cellWidth * (cell % columns + 0.3f + jitter.nextFloat() * 0.4f),
                size.height * 0.08f + cellHeight * (cell / columns + 0.25f + jitter.nextFloat() * 0.4f),
            )
        }

        for (i in first + 1..current) {
            val from = place(i - 1)
            val to = place(i)
            val k = if (i == current) ease((now - words[i].startMs) / 280f) else 1f
            val tip = from + (to - from) * k
            drawLine(Lilac.copy(alpha = if (i == current) 0.8f else 0.3f), from, tip, 1.dp.toPx())
            if (i == current && k < 1f) star(tip, 7.dp.toPx(), 1f)
            if (i - first > 4 && i % 4 == 0) drawLine(Lilac.copy(alpha = 0.14f), place(i - 4), tip, 1.dp.toPx())
        }

        for (i in first..current) {
            val at = place(i)
            val active = i == current
            val big = words[i].text.length > 5 && words.getOrNull(i + 1)?.line != words[i].line
            val held = if (active) 1f else 1f - ease((now - words[i + 1].startMs) / 350f)
            val top = if (big) 44.sp.toPx() else 28.sp.toPx()
            val low = if (big) 20.sp.toPx() else 13.sp.toPx()
            val pop = if (active) 1.25f - 0.25f * ease((now - words[i].startMs) / 250f) else 1f
            val layout = layouts[i]
            var scale = (low + (top - low) * held * pop) / 40.sp.toPx()
            scale = scale.coerceAtMost((size.width - margin) / layout.size.width)
            val half = layout.size.width * scale / 2
            val x = at.x.coerceIn(half, (size.width - half).coerceAtLeast(half))
            drawn += at to words[i].startMs
            star(at, (4 + (if (big) 9 else 5) * held).dp.toPx(), 0.55f + 0.45f * held)
            val textTop = at.y + 10.dp.toPx()
            withTransform({
                translate(x - half, textTop)
                scale(scale, scale, Offset.Zero)
            }) {
                drawText(
                    layout,
                    color = if (active) Ink else Color(0xFFBEB4E1).copy(alpha = 0.55f + 0.3f * held),
                    shadow = if (active) Shadow(Lilac, Offset.Zero, 36f) else Shadow.None,
                )
            }
        }
    }
}

private fun ease(x: Float): Float = 1f - (1f - x.coerceIn(0f, 1f)).pow(3)

private fun DrawScope.star(at: Offset, radius: Float, alpha: Float) {
    val path = Path().apply {
        moveTo(at.x, at.y - radius)
        quadraticTo(at.x, at.y, at.x + radius, at.y)
        quadraticTo(at.x, at.y, at.x, at.y + radius)
        quadraticTo(at.x, at.y, at.x - radius, at.y)
        quadraticTo(at.x, at.y, at.x, at.y - radius)
        close()
    }
    drawPath(path, Color(0xFFD6CCFF).copy(alpha = alpha))
}

/** Chat bubbles for a few lines, then a map card, repeating. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MessageLyrics(
    lines: List<LyricLine>,
    position: () -> Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val words = remember(lines) { starWords(lines) }
    val byLine = remember(words) { words.groupBy { it.line } }
    // Only lines with words in them; synced lyrics carry empty ones for the gaps.
    val sung = remember(byLine) { byLine.keys.sorted() }
    val starts = remember(sung) { LongArray(sung.size) { lines[sung[it]].startMs } }
    val clock by rememberUpdatedState(position)
    val at by remember(starts) { derivedStateOf { lastStartedBy(starts, clock()) } }
    val card = at >= 0 && at % 7 >= 4

    AnimatedContent(
        targetState = card,
        transitionSpec = {
            (fadeIn(tween(280)) + scaleIn(tween(280), 0.85f)).togetherWith(fadeOut(tween(180)) + scaleOut(tween(180), 1.15f))
        },
        modifier = modifier,
        label = "messageKind",
    ) { asCard ->
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (at < 0) return@Column
            if (asCard) {
                Column(
                    Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF0D0C1C)),
                ) {
                    MapArt(Modifier.fillMaxWidth().height(96.dp))
                    FlowRow(Modifier.padding(16.dp)) {
                        byLine[sung[at]].orEmpty().forEach { PoppingWord(it, position, 20) }
                    }
                    Text("Somewhere under Orion", Modifier.padding(start = 16.dp, bottom = 12.dp), color = Color(0xFF8D87A8), fontSize = 13.sp)
                }
            } else {
                for (i in maxOf(at - 2, at - at % 7)..at) {
                    val mine = i % 3 == 2
                    val line = sung[i]
                    Box(Modifier.fillMaxWidth(), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
                        FlowRow(
                            Modifier
                                .widthIn(max = 300.dp)
                                .clip(RoundedCornerShape(19.dp))
                                .background(if (mine) Color(0xFF2F7CF6) else Color(0xF21A1826))
                                .pointerInput(line) { detectTapGestures { onSeek(lines[line].startMs) } }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            byLine[line].orEmpty().forEach { PoppingWord(it, position, 18) }
                        }
                    }
                }
            }
        }
    }
}

/** A word that appears, a little large, the moment it is sung. */
@Composable
private fun PoppingWord(word: StarWord, position: () -> Long, size: Int) {
    val visible by remember(word) { derivedStateOf { position() >= word.startMs } }
    if (!visible) return
    Text(
        word.text + " ",
        Modifier.graphicsLayer {
            val k = ease((position() - word.startMs) / 320f)
            alpha = k
            scaleX = 1.35f - 0.35f * k
            scaleY = scaleX
        },
        color = Color.White,
        fontSize = size.sp,
    )
}

@Composable
private fun MapArt(modifier: Modifier) {
    Canvas(modifier.background(Color(0xFF1D2F7A))) {
        var x = -size.height
        while (x < size.width) {
            drawLine(Color.White.copy(alpha = 0.11f), Offset(x, 0f), Offset(x + size.height, size.height), 3.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.08f), Offset(x + size.height, 0f), Offset(x, size.height), 3.dp.toPx())
            x += 36.dp.toPx()
        }
        drawCircle(Color(0xFF54C3FF), 14.dp.toPx())
        drawCircle(Color.White, 6.dp.toPx())
    }
}

/** A soft dot, drawn many times along the screen's edge to make the light. */
private fun dot(color: Color) = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888).also { bitmap ->
    val paint = android.graphics.Paint().apply {
        shader = android.graphics.RadialGradient(
            32f, 32f, 32f,
            intArrayOf(color.toArgb(), color.copy(alpha = 0.45f).toArgb(), color.copy(alpha = 0f).toArgb()),
            floatArrayOf(0f, 0.4f, 1f),
            android.graphics.Shader.TileMode.CLAMP,
        )
    }
    android.graphics.Canvas(bitmap).drawCircle(32f, 32f, 32f, paint)
}.asImageBitmap()

/** Two bright heads circling the screen's edges, each trailing a wavy tail. */
@Composable
internal fun EdgeLight(playing: Boolean, animate: Boolean, modifier: Modifier = Modifier) {
    val time = remember { mutableFloatStateOf(0f) }
    val moving by rememberUpdatedState(playing)
    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                time.floatValue += (now - last) / 1e9f * (if (moving) 1f else 0.25f)
                last = now
            }
        }
    }
    val lilac = remember { dot(Lilac) }
    val indigo = remember { dot(Indigo) }
    Box(
        modifier.drawWithCache {
            val outline = Path().apply {
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(30.dp.toPx())))
            }
            val measure = PathMeasure().apply { setPath(outline, true) }
            val length = measure.length
            val count = (length / 5.dp.toPx()).toInt().coerceAtLeast(1)
            val points = Array(count) { measure.getPosition(length * it / count) }

            onDrawBehind {
                val t = time.floatValue
                val turn = t / 4.5f
                val tau = (2 * PI).toFloat()
                for (n in 0 until count) {
                    val u = n.toFloat() / count
                    var brightness = 0f
                    for (offset in floatArrayOf(0f, 0.5f)) {
                        val behind = ((turn + offset - u) % 1f + 1f) % 1f
                        val here = if (behind < 0.5f) (1f - behind / 0.5f).pow(1.6f) else (1f - (1f - behind) / 0.04f).coerceAtLeast(0f)
                        brightness = maxOf(brightness, here)
                    }
                    // Whole numbers of waves round the edge, so there is no seam where it closes.
                    val wave = sin(u * tau * 7 - t * 5) * 0.6f + sin(u * tau * 3 + t * 3) * 0.4f
                    fun stamp(image: androidx.compose.ui.graphics.ImageBitmap, across: Float, alpha: Float) {
                        val side = across.toInt()
                        drawImage(
                            image,
                            dstOffset = IntOffset((points[n].x - side / 2).toInt(), (points[n].y - side / 2).toInt()),
                            dstSize = IntSize(side, side),
                            alpha = alpha.coerceIn(0f, 1f),
                            blendMode = BlendMode.Plus,
                        )
                    }
                    stamp(if (brightness > 0.5f) lilac else indigo, (16 + brightness * (34 + 16 * wave)).dp.toPx(), 0.04f + brightness * 0.2f)
                    stamp(lilac, 12.dp.toPx(), 0.05f + brightness * 0.38f)
                }
            }
        },
    )
}
