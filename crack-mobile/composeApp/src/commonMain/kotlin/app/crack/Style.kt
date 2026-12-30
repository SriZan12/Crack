package app.crack

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import org.jetbrains.compose.resources.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.crack.art.*
import org.jetbrains.compose.resources.painterResource

val avatars = listOf("lime", "peach", "lilac", "sky", "heart")
class Palette(val dark: Boolean) {
    private fun tone(a: Long, b: Long) = Color(0xff000000L or (if (dark) b else a))
    val paper = tone(0xfffdf6,0x211d32)
    val surface = tone(0xfffefa,0x2c2640)
    val ink = tone(0x1f1930,0xfcf8ee)
    val muted = tone(0x666071,0xc8c0d6)
    val line = tone(0xded9df,0x514960)
    val quiet = tone(0xf3f0f2,0x383149)
    val accent = tone(0x6634dc,0xbca3ff)
    val onAccent = tone(0xfffdf6,0x211333)
    val focus = tone(0x6031d2,0xcab4ff)
    val tint = tone(0xeee8ff,0x453267)
    val stroke = tone(0x211932,0x0c0817)
    val safe = tone(0x217043,0x9ae6ac)
    val warn = tone(0xaf3729,0xffac9e)
    val onWarn = tone(0xfffdf9,0x321516)
    private val bold = listOf(tone(0xe4f98f,0x394b24),tone(0xffc2a0,0x633c32),
        tone(0xdfd1ff,0x4d3a72),tone(0xbce6ff,0x294764),tone(0xffc9df,0x5c314c))
    private val soft = listOf(tone(0xeff9c9,0x354329),tone(0xffe4d5,0x533530),
        tone(0xefe9ff,0x423660),tone(0xe1f2ff,0x293f56),tone(0xffe6f1,0x523249))
    fun bubble(face: String, root: Boolean) =
        (if (root) bold else soft).getOrElse(avatars.indexOf(face)) { quiet }
}

internal val typeface = staticCompositionLocalOf<FontFamily> { FontFamily.Default }
private val colors = staticCompositionLocalOf { Palette(false) }
val paint: Palette @Composable get() = colors.current
val compact = compositionLocalOf { false }
val inset: Dp @Composable get() = if (compact.current) 14.dp else 18.dp

@Composable
fun CrackTheme(dark: Boolean, body: @Composable () -> Unit) {
    val p = remember(dark) { Palette(dark) }
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        background = p.paper, onBackground = p.ink, surface = p.surface, onSurface = p.ink,
        primary = p.accent, onPrimary = p.onAccent, error = p.warn
    )
    val medium = Font(Res.font.outfit_medium, FontWeight.Medium)
    val bold = Font(Res.font.outfit_bold, FontWeight.ExtraBold)
    val family = remember(medium, bold) { FontFamily(medium, bold) }
    MaterialTheme(colorScheme = scheme) {
        BoxWithConstraints(Modifier.fillMaxSize().background(p.quiet), contentAlignment = Alignment.TopCenter) {
            CompositionLocalProvider(typeface provides family, colors provides p, compact provides (maxWidth < 370.dp)) {
                Box(Modifier.widthIn(max = 520.dp).fillMaxSize().background(p.paper)
                    .safeDrawingPadding().imePadding()) { body() }
            }
        }
    }
}

@Composable
fun Label(value: String, size: Int = 15, color: Color = paint.ink, weight: Int = 700,
          modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) {
    Text(value, modifier, color, fontSize = size.sp, fontWeight = if (weight > 640) FontWeight.ExtraBold else FontWeight.Medium,
        fontFamily = typeface.current,
        letterSpacing = (if (size >= 22) -0.75 else -0.2).sp,
        lineHeight = (size * if (size >= 21) 1.17 else 1.31).sp, maxLines = lines,
        overflow = TextOverflow.Ellipsis)
}

@Composable fun Gap(n: Int) = Spacer(Modifier.size(n.dp))

@Composable
fun Face(face: String, size: Int = 33) {
    val resource = when(face) {
        "heart" -> if (paint.dark) Res.drawable.night_avatar_heart else Res.drawable.avatar_heart
        "lilac" -> if (paint.dark) Res.drawable.night_avatar_lilac else Res.drawable.avatar_lilac
        "sky" -> if (paint.dark) Res.drawable.night_avatar_sky else Res.drawable.avatar_sky
        "peach" -> if (paint.dark) Res.drawable.night_avatar_peach else Res.drawable.avatar_peach
        else -> if (paint.dark) Res.drawable.night_avatar_lime else Res.drawable.avatar_lime
    }
    Image(painterResource(resource), null, Modifier.size(size.dp))
}

enum class Mark(val path: String) {
    Back("M20 12H4M11 5L4 12L11 19"),
    Forward("M4 12H20M13 5L20 12L13 19"),
    Right("M9 5L16 12L9 19"), Down("M5 9L12 16L19 9"), Up("M5 15L12 8L19 15"),
    Reply("M9 5L3 11L9 17M4 11H13Q21 11 21 20"),
    Shuffle("M3 5H6C10 5 14 19 18 19H22M18 15L22 19L18 23M3 19H6Q8 19 10 15M14 9Q16 5 18 5H22M18 1L22 5L18 9"),
    Lock("M6 10H18Q20 10 20 12V20Q20 22 18 22H6Q4 22 4 20V12Q4 10 6 10ZM8 10V6A4 4 0 0 1 16 6V10M12 15V17"),
    Plus("M12 3V21M3 12H21"), Close("M5 5L19 19M19 5L5 19"),
    Home("M2 11L12 2L22 11V21H15V14H9V21H2Z"),
    Mine("M3 3H17V14H9L4 18V14H3ZM8 8H13M20 9H22V22L17 18H12"),
    Done("M4 12L10 18L21 5"), Bolt("M14 1L3 14H11L10 23L21 10H13Z"),
    Chat("M20 11C20 16 16 19 11 19H8L3 22L4 16C2 14 2 13 2 11C2 6 6 3 11 3C16 3 20 6 20 11Z"),
    Refresh("M20 5V11H14M20 11A8.4 8.4 0 1 0 19 17"),
    Send("M12 20V4M5 11L12 4L19 11"),
    Show("M2 12Q12 -3 22 12Q12 27 2 12ZM15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12Z"),
    Hide("M3 3L21 21M9 5Q16 3 22 12L19 16M5 8L2 12Q8 21 16 18M9 10Q8 15 14 15"),
    More("")
}

@Composable
fun Glyph(mark: Mark, color: Color = paint.ink, size: Int = 18) {
    val path = remember(mark) { PathParser().parsePathString(mark.path).toPath() }
    Canvas(Modifier.size(size.dp)) {
        scale(this.size.width/24, pivot = Offset.Zero) {
            if (mark == Mark.More) for (i in 0..2) drawCircle(color, 2f, Offset(4f + i*8, 12f))
            else drawPath(path, color, style = if (mark == Mark.Bolt) Fill else
                Stroke(2.25f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
fun Tap(name: String, mark: Mark, action: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = name }
        .clickable(role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        Glyph(mark, size = 22)
    }
}

fun Modifier.printed(shape: Shape, ink: Color, width: Dp = 1.5.dp, depth: Dp = 3.dp) =
    drawBehind {
        val outline = shape.createOutline(size, layoutDirection, this)
        translate(top = depth.toPx()) { drawOutline(outline, ink) }
    }.clip(shape).border(width, ink, shape)

// Keep the hit area stationary. Only the artwork compresses on contact.
@Composable
internal fun Modifier.pressFeedback(
    enabled: Boolean = true, description: String? = null, onClick: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val factor by animateFloatAsState(if (pressed) .965f else 1f, tween(100))
    return clickable(source, indication = null, enabled = enabled, role = Role.Button,
        onClickLabel = description, onClick = onClick)
        .graphicsLayer { scaleX = factor; scaleY = factor; alpha = if (pressed) .89f else 1f }
}

@Composable
fun Primary(text: String, enabled: Boolean = true, mark: Mark? = null,
            modifier: Modifier = Modifier.fillMaxWidth(), danger: Boolean = false,
            onClick: () -> Unit) {
    val p = paint
    val fg = if (danger) p.onWarn else p.onAccent
    Row(modifier.heightIn(min = 51.dp).pressFeedback(enabled,onClick=onClick).alpha(if (enabled) 1f else .52f)
        .printed(RoundedCornerShape(16.dp),p.stroke,2.dp)
        .background(if (danger) p.warn else p.accent)
        .padding(horizontal = 13.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (mark != null) { Glyph(mark,fg,20); Gap(6) }
        Label(text,if (compact.current) 15 else 17,fg,850)
    }
}

@Composable
fun Action(text: String, icon: Mark? = null, fg: Color = paint.ink, bg: Color = Color.Transparent,
           size: Int = 14, onClick: () -> Unit) {
    Row(Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp).clip(RoundedCornerShape(13.dp)).background(bg)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = if (bg == Color.Transparent) 3.dp else 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Glyph(icon,fg, size+2); Gap(5) }
        Label(text,size,fg,780)
    }
}

@Composable
fun Input(title: String, text: String, hint: String, secret: Boolean = false,
          change: (String) -> Unit) {
    var revealed by remember(title, secret) { mutableStateOf(false) }
    Label(title)
    Gap(6)
    OutlinedTextField(text, change, Modifier.fillMaxWidth().semantics { contentDescription = title },
        singleLine = true, shape = RoundedCornerShape(16.dp),
        placeholder = { Label(hint, 15, paint.muted, 500) },
        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = paint.ink,
            focusedContainerColor = paint.surface, unfocusedContainerColor = paint.surface),
        trailingIcon = if (!secret) null else {
            { Tap(if (revealed) "Hide $title" else "Show $title", if (revealed) Mark.Hide else Mark.Show) {
                revealed = !revealed
            } }
        },
        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = typeface.current, fontSize = 16.sp),
        visualTransformation = if (secret && !revealed) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = if (secret) androidx.compose.ui.text.input.KeyboardType.Password
                else androidx.compose.ui.text.input.KeyboardType.Text,
            autoCorrectEnabled = false))
}

@Composable
fun FacePicker(selected: String, pick: (String) -> Unit) {
    Label("Pick your face")
    Gap(8)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        avatars.forEach { face ->
            val active = face == selected
            val shape = RoundedCornerShape(17.dp)
            Box(Modifier.size(if (compact.current) 51.dp else 59.dp).clip(shape)
                .then(if (active) Modifier.background(paint.tint).border(2.dp,paint.accent,shape) else Modifier)
                .semantics { contentDescription = "$face avatar"; this.selected = active }
                .clickable(role = Role.RadioButton) { pick(face) },contentAlignment=Alignment.Center) {
                val scale by animateFloatAsState(if (active) 1.07f else .91f, spring(stiffness=550f))
                Box(Modifier.graphicsLayer { scaleX=scale; scaleY=scale; rotationZ=if (active) -6f else 0f }) {
                    Face(face, if (compact.current) 39 else 44)
                }
                if (active) Box(Modifier.align(Alignment.BottomEnd).size(19.dp)
                    .background(paint.accent,CircleShape).border(1.dp,paint.paper,CircleShape),
                    contentAlignment = Alignment.Center) { Glyph(Mark.Done,paint.onAccent,12) }
            }
        }
    }
}
