package app.ninive.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.delay

fun bytes(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "${n / 1024} KB"
    n < 1024L * 1024 * 1024 -> "%.1f MB".format(java.util.Locale("pt", "BR"), n / 1048576.0)
    else -> "%.2f GB".format(java.util.Locale("pt", "BR"), n / 1073741824.0)
}

fun plural(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.clip(shape).background(pal.card).border(1.dp, pal.line, shape)) { content() }
}

// ---- Explicações ao passar o mouse

class Hint(val title: String, val what: String, val shortcut: String, val area: IntRect)

/** O item mais interno sob o ponteiro decide a explicação mostrada. */
class Hints {
    private class Entry(val owner: Any, val make: () -> Hint)

    private val over = ArrayList<Entry>()
    private var target by mutableStateOf<Any?>(null)
    var shown by mutableStateOf<Hint?>(null)
        private set

    fun enter(owner: Any, make: () -> Hint) {
        over.removeAll { it.owner === owner }
        over += Entry(owner, make)
        target = over.last()
    }

    fun leave(owner: Any) {
        if (over.removeAll { it.owner === owner }) target = over.lastOrNull()
    }

    @Composable
    fun Show() {
        val t = target
        LaunchedEffect(t) {
            shown = null
            if (t == null) return@LaunchedEffect
            delay(550)
            shown = (t as Entry).make()
        }
        shown?.let { HintCard(it) }
    }
}

val LocalHints = staticCompositionLocalOf { Hints() }
val LocalExplain = staticCompositionLocalOf { true }

/** Explica o item em linguagem comum ao passar o mouse. */
@Composable
fun Modifier.hint(title: String, what: String = "", shortcut: String = ""): Modifier {
    val hints = LocalHints.current
    val text = if (LocalExplain.current) what else ""
    val owner = remember { Any() }
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val make by rememberUpdatedState {
        val c = at[0]
        Hint(title, text, shortcut, if (c != null && c.isAttached) IntRect(c.positionInWindow().round(), c.size) else IntRect.Zero)
    }
    DisposableEffect(hints) { onDispose { hints.leave(owner) } }
    return onGloballyPositioned { at[0] = it }.pointerInput(hints) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                when (e.type) {
                    PointerEventType.Enter -> if (e.changes.all { it.type == PointerType.Mouse && !it.pressed }) hints.enter(owner) { make() }
                    PointerEventType.Exit, PointerEventType.Press, PointerEventType.Scroll -> hints.leave(owner)
                }
            }
        }
    }
}

private class Beside(private val a: IntRect, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = a.left.coerceIn(gap, maxOf(gap, windowSize.width - popupContentSize.width - gap))
        val below = a.bottom + gap
        return IntOffset(x, if (below + popupContentSize.height <= windowSize.height) below else maxOf(gap, a.top - gap - popupContentSize.height))
    }
}

@Composable
private fun HintCard(h: Hint) {
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    Popup(remember(h) { Beside(h.area, gap) }) {
        val shape = RoundedCornerShape(8.dp)
        Column(
            Modifier.padding(4.dp).shadow(8.dp, shape).clip(shape).background(pal.card).border(1.dp, pal.line, shape).widthIn(max = 300.dp).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(h.title, style = MaterialTheme.typography.titleSmall, color = pal.ink)
                if (h.shortcut.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    Text(h.shortcut, Modifier.clip(RoundedCornerShape(4.dp)).background(pal.accentSoft).padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = pal.accent)
                }
            }
            if (h.what.isNotEmpty()) Text(h.what, style = MaterialTheme.typography.bodySmall, color = pal.soft)
        }
    }
}

@Composable
fun Tool(
    icon: ImageVector, title: String, what: String = "", shortcut: String = "", selected: Boolean = false, enabled: Boolean = true, size: Dp = 42.dp,
    tint: Color? = null, onClick: () -> Unit,
) {
    IconButton(
        onClick, enabled = enabled,
        modifier = Modifier.size(size).hint(title, what, shortcut).then(if (selected) Modifier.clip(RoundedCornerShape(10.dp)).background(pal.accentSoft) else Modifier),
    ) {
        Icon(icon, title, Modifier.size(22.dp), tint = if (!enabled) pal.soft.copy(alpha = 0.4f) else tint ?: if (selected) pal.accent else pal.ink)
    }
}

/** Marca do app: muralha em degraus sobre um livro aberto. */
@Composable
fun NiniveLogo(size: Dp) {
    Canvas(Modifier.size(size).clip(RoundedCornerShape(size * 0.22f)).background(Color(0xFF1F4E9E))) { mark(this.size) }
}

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.mark(s: Size) {
    val u = s.width / 100f
    fun rect(x: Float, y: Float, w: Float, h: Float, c: Color) = drawRect(c, Offset(x * u, y * u), Size(w * u, h * u))
    val stone = Color(0xFFF4EEDF)
    rect(40f, 18f, 20f, 13f, stone)
    rect(31f, 31f, 38f, 13f, stone)
    rect(22f, 44f, 56f, 13f, stone)
    rect(46f, 44f, 8f, 13f, Color(0xFF1F4E9E))
    val left = Path().apply { moveTo(50 * u, 70 * u); cubicTo(40 * u, 61 * u, 26 * u, 61 * u, 14 * u, 65 * u); lineTo(14 * u, 80 * u); cubicTo(26 * u, 76 * u, 40 * u, 76 * u, 50 * u, 85 * u); close() }
    val right = Path().apply { moveTo(50 * u, 70 * u); cubicTo(60 * u, 61 * u, 74 * u, 61 * u, 86 * u, 65 * u); lineTo(86 * u, 80 * u); cubicTo(74 * u, 76 * u, 60 * u, 76 * u, 50 * u, 85 * u); close() }
    drawPath(left, Color(0xFFE0AE4E))
    drawPath(right, Color(0xFFC98F2B))
}
