package com.opencode.ai.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencode.ai.ui.theme.rememberReduceMotion
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min

/** Фиксированная высота блока: ничего не «прыгает», пока символы меняются. */
val YouCodeCipherHeaderHeight: Dp = 300.dp

private const val TITLE = "YouCode"

/** Сколько длится «дешифровка» названия. */
private const val REVEAL_MS = 1500

/** Как часто (мс) меняются символы в заголовке во время сборки. */
private const val SCRAMBLE_STEP_MS = 45f

/** Максимальная прозрачность фоновых цифр — они остаются лёгким мерцанием. */
private const val RAIN_MAX_ALPHA = 0.16f

private const val GLYPHS = "0123456789ABCDEF01<>{}[]/\\*#\$%&=+;:_|~^"

private val GreetingHeight = 26.dp
private val WordHeight = 64.dp

/**
 * Заголовок экрана входа: быстро меняющиеся цифры и «хакерские» символы за ~1.5 с
 * слева направо «дешифруются» и складываются в слово `YouCode`. Вокруг — приглушённый
 * дождь из цифр с низкой прозрачностью.
 *
 * Как устроено, чтобы не нагружать экран:
 *  - всё состояние (прогресс сборки, тик фона) живёт внутри компонента и читается только
 *    в фазе рисования Canvas → ни тик символов, ни кадры анимации не вызывают рекомпозицию
 *    формы входа;
 *  - глифы измеряются один раз, на кадре только `drawText` готовых layout-ов;
 *  - после сборки слово не перерисовывается вовсе, фон обновляется ~10 раз в секунду;
 *  - таймер фона привязан к композиции и отменяется вместе с ней.
 *
 * Если в системе отключены анимации — сразу показывается итоговое `YouCode`, без фона.
 *
 * @param active ускоряет фоновый «дождь» (например, пока идёт вход через Telegram).
 */
@Composable
fun YouCodeCipherHeader(
    modifier: Modifier = Modifier,
    greeting: String = "Добро пожаловать в",
    active: Boolean = false,
    contentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val reduceMotion = rememberReduceMotion()
    val colors = MaterialTheme.colorScheme

    // Акцент из темы; на тёмном фоне экрана берём самый светлый из primary-тонов,
    // чтобы символы читались и при светлой, и при тёмной теме Material You.
    val accent = remember(colors.primary, colors.inversePrimary, colors.primaryContainer) {
        listOf(colors.primary, colors.inversePrimary, colors.primaryContainer)
            .maxBy { it.luminance() }
    }
    val finalColor = remember(contentColor, accent) { lerp(contentColor, accent, 0.15f) }

    // ── Измеряем глифы один раз ──
    val measurer = rememberTextMeasurer()
    val titleStyle = MaterialTheme.typography.displaySmall.copy(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 46.sp,
        lineHeight = 56.sp,
        letterSpacing = 0.sp,
        color = Color.Unspecified
    )
    val rainStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.sp,
        color = Color.Unspecified
    )
    val finalGlyphs = remember(measurer, titleStyle) {
        TITLE.map { measurer.measureGlyph(it, titleStyle) }
    }
    val scrambleGlyphs = remember(measurer, titleStyle) {
        GLYPHS.map { measurer.measureGlyph(it, titleStyle) }
    }
    val rainGlyphs = remember(measurer, rainStyle) {
        GLYPHS.map { measurer.measureGlyph(it, rainStyle) }
    }

    // ── Состояние анимации (читается только в draw) ──
    val reveal = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val rainFade = remember { Animatable(0f) }
    val rainTick = remember { mutableIntStateOf(0) }
    val activeState = rememberUpdatedState(active)

    LaunchedEffect(reduceMotion) {
        if (reduceMotion) reveal.snapTo(1f)
        else reveal.animateTo(1f, tween(REVEAL_MS, easing = LinearEasing))
    }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        rainFade.animateTo(1f, tween(900, delayMillis = 300))
    }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        while (true) {
            delay(if (activeState.value) 55L else 95L)
            rainTick.intValue += 1
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(YouCodeCipherHeaderHeight)
    ) {
        if (!reduceMotion) {
            CipherRain(
                tick = rainTick,
                glyphs = rainGlyphs,
                color = accent,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = rainFade.value }
            )
        }

        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (greeting.isNotBlank()) {
                Text(
                    greeting,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 18.sp,
                        lineHeight = 26.sp,
                        letterSpacing = 0.4.sp
                    ),
                    color = contentColor.copy(alpha = 0.72f),
                    maxLines = 1,
                    modifier = Modifier.height(GreetingHeight)
                )
            } else {
                Spacer(Modifier.height(GreetingHeight))
            }
            Spacer(Modifier.height(6.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .height(WordHeight)
                    .semantics { contentDescription = TITLE }
            ) {
                val n = TITLE.length
                val cw = finalGlyphs[0].size.width.toFloat()
                val ch = finalGlyphs[0].size.height.toFloat()
                if (cw <= 0f || ch <= 0f) return@Canvas

                // Вписываем слово в доступную область (большой системный шрифт / узкий экран).
                val total = cw * n
                val fit = min(1f, min(size.width * 0.96f / total, size.height / ch))
                val left = (size.width - total * fit) / 2f
                val top = (size.height - ch * fit) / 2f

                val p = reveal.value // чтение в draw → перерисовка только Canvas
                val tick = (p * REVEAL_MS / SCRAMBLE_STEP_MS).toInt()

                for (i in 0 until n) {
                    val lockAt = 0.28f + 0.64f * i / (n - 1)
                    val x = left + i * cw * fit

                    val layout: TextLayoutResult
                    val color: Color
                    val alpha: Float
                    if (p >= 1f || p >= lockAt) {
                        // Символ «встал на место»: короткая вспышка акцентом → итоговый цвет.
                        val q = if (p >= 1f) 1f else ((p - lockAt) / 0.07f).coerceIn(0f, 1f)
                        layout = finalGlyphs[i]
                        color = lerp(accent, finalColor, q)
                        alpha = 1f
                    } else {
                        // Ещё шифр: перед фиксацией символы меняются реже.
                        val localTick = if (p > lockAt - 0.12f) tick / 3 else tick
                        val h = mixHash(i, localTick, 11)
                        layout = scrambleGlyphs[h % scrambleGlyphs.size]
                        color = accent
                        alpha = 0.55f + 0.45f * ((mixHash(i, localTick, 5) % 100) / 100f)
                    }

                    translate(left = x, top = top) {
                        scale(fit, Offset.Zero) {
                            drawText(layout, color = color, alpha = alpha)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Приглушённый «дождь» из цифр/символов. Рисуется только в draw-фазе, обновляется по [tick].
 * Рядом с блоком названия (центр области) и у верхнего/нижнего краёв символы почти гаснут,
 * чтобы не мешать чтению и не обрезаться жёстко.
 */
@Composable
private fun CipherRain(
    tick: IntState,
    glyphs: List<TextLayoutResult>,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val gw = glyphs[0].size.width.toFloat()
        val gh = glyphs[0].size.height.toFloat()
        if (gw <= 0f || gh <= 0f || size.width <= 0f || size.height <= 0f) return@Canvas

        val t = tick.intValue
        val cellW = gw * 1.2f
        val cellH = gh * 1.15f
        val cols = (size.width / cellW).toInt().coerceAtLeast(1)
        val rows = (size.height / cellH).toInt().coerceAtLeast(1)
        val trail = 8
        val cycle = rows + trail
        val offsetX = (size.width - cols * cellW) / 2f
        val centerY = size.height / 2f

        for (c in 0 until cols) {
            val seed = mixHash(c, 17, 3)
            if (seed % 5 == 0) continue // часть колонок пустая — дождь выглядит рваным
            val speed = 1 + seed % 2
            val head = ((t * speed) / 2 + seed % cycle) % cycle
            val changeEvery = 2 + seed % 3

            for (k in 0 until trail) {
                val r = head - k
                if (r < 0 || r >= rows) continue
                val y = r * cellH

                val trailFade = 1f - k / trail.toFloat()
                val nearTitle = (abs(y + cellH / 2f - centerY) / (size.height * 0.24f)).coerceIn(0f, 1f)
                val yRel = y / size.height
                val edgeFade = (min(yRel, 1f - yRel) / 0.18f).coerceIn(0f, 1f)
                val alpha = RAIN_MAX_ALPHA * trailFade * (0.25f + 0.75f * nearTitle) * edgeFade
                if (alpha < 0.012f) continue

                val glyph = glyphs[mixHash(c, r, t / changeEvery) % glyphs.size]
                drawText(glyph, color = color, topLeft = Offset(offsetX + c * cellW, y), alpha = alpha)
            }
        }
    }
}

private fun TextMeasurer.measureGlyph(ch: Char, style: TextStyle): TextLayoutResult =
    measure(ch.toString(), style, softWrap = false, maxLines = 1)

/** Быстрый детерминированный «шум»: один и тот же вход даёт один и тот же символ в кадре. */
private fun mixHash(a: Int, b: Int, c: Int): Int {
    var h = a * -1640531535 + b * 40503 + c * 668265263
    h = h xor (h ushr 15)
    h *= -2048144789
    h = h xor (h ushr 13)
    h *= -1028477387
    h = h xor (h ushr 16)
    return h and 0x7fffffff
}
