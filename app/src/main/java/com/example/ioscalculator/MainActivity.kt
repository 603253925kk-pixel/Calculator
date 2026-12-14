package com.example.ioscalculator

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private val Orange = Color(0xFFFF9F0A)
private val LightGray = Color(0xFFA5A5A5)
private val DarkGray = Color(0xFF333333)
private val Black = Color.Black
private val White = Color.White
private val ExprGray = Color(0xFFAAAAAA)

/** 按键音：代码合成的短促轻响（15ms 衰减正弦波），无需音频文件。 */
object KeyClick {
    var enabled = true
    private var track: AudioTrack? = null

    private fun ensureTrack(): AudioTrack? {
        track?.let { return it }
        return try {
            val sampleRate = 44100
            val count = sampleRate * 15 / 1000
            val buffer = ShortArray(count)
            val freq = 2600.0
            for (i in buffer.indices) {
                val t = i.toDouble() / sampleRate
                val env = exp(-t * 900.0)
                buffer[i] = (sin(2 * PI * freq * t) * env * Short.MAX_VALUE * 0.5).toInt().toShort()
            }
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(buffer.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
                .also {
                    it.write(buffer, 0, buffer.size)
                    it.setVolume(0.25f)
                    track = it
                }
        } catch (e: Exception) {
            null
        }
    }

    fun play() {
        if (!enabled) return
        try {
            val at = ensureTrack() ?: return
            if (at.playState == AudioTrack.PLAYSTATE_PLAYING) at.stop()
            at.playbackHeadPosition = 0
            at.play()
        } catch (e: Exception) {
            // 声音是非关键功能，失败就静默
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 120 帧：优先请求 120Hz 刷新率，支持高刷的设备上动画跑满 120 帧；
        // 不支持的设备会自动用最接近的档位，不影响使用。
        window.attributes = window.attributes.apply { preferredRefreshRate = 120f }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(background = Black, surface = Black)
            ) {
                var screen by remember { mutableStateOf("calc") }
                // 计算器 ⇄ 货币换算：横滑 + 淡入淡出过渡
                AnimatedContent(
                    targetState = screen,
                    transitionSpec = {
                        val duration = 280
                        if (targetState == "converter") {
                            (slideInHorizontally(animationSpec = tween(duration)) { it } +
                                fadeIn(animationSpec = tween(duration))) togetherWith
                                (slideOutHorizontally(animationSpec = tween(duration)) { -it } +
                                    fadeOut(animationSpec = tween(duration)))
                        } else {
                            (slideInHorizontally(animationSpec = tween(duration)) { -it } +
                                fadeIn(animationSpec = tween(duration))) togetherWith
                                (slideOutHorizontally(animationSpec = tween(duration)) { it } +
                                    fadeOut(animationSpec = tween(duration)))
                        }.using(SizeTransform(clip = false))
                    },
                    label = "screen"
                ) { target ->
                    if (target == "calc") {
                        CalculatorScreen(onOpenConverter = { screen = "converter" })
                    } else {
                        ConverterScreen(onBack = { screen = "calc" })
                    }
                }
            }
        }
    }
}

/** 按压缩放：按下时缩到 0.88，松开弹簧回弹；iOS 风格的按键反馈。 */
@Composable
fun pressScaleModifier(interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "pressScale"
    )
    return Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 运算符在表达式里显示的符号（和按键上的字一致）。 */
private fun opSymbol(op: Char): String = when (op) {
    '+' -> "+"
    '-' -> "−"
    '×' -> "×"
    '÷' -> "÷"
    else -> op.toString()
}

private val OP_SYMBOLS = charArrayOf('+', '−', '×', '÷')

/** iOS 基本计算器：从左到右立即执行，不按数学优先级。 */
class CalcState {
    var display by mutableStateOf("0")
    /** 小字显示的实时算式，例如输入 1 + 1 时显示 "1+1"，按 = 后显示 "1+1="。 */
    var expression by mutableStateOf("")
    private var accumulator: Double? = null
    private var pendingOp: Char? = null
    var waitingForOperand by mutableStateOf(false)
    private var lastOp: Char? = null
    private var lastOperand: Double? = null
    private var error by mutableStateOf(false)

    fun inputDigit(d: Char) {
        if (error) clear()
        if (expression.endsWith("=")) {
            expression = d.toString()
        } else if (waitingForOperand && pendingOp == null) {
            expression = d.toString()
        } else if (waitingForOperand && expression.endsWith("%")) {
            // % 后输入新操作数：替换 % 之后的部分
            val cut = expression.lastIndexOfAny(OP_SYMBOLS)
            expression = if (cut >= 0) expression.substring(0, cut + 1) + d else d.toString()
        } else if ((display == "0" || display == "-0") && expression.isNotEmpty() && expression.last() == '0') {
            // 当前位就是 0，把表达式尾巴的 0 换成新数字（"1+0" 按 5 → "1+5"）
            expression = expression.dropLast(1) + d
        } else if (display.count { it.isDigit() } < 12 || waitingForOperand) {
            expression += d
        }
        if (waitingForOperand) {
            display = d.toString()
            waitingForOperand = false
        } else {
            if (display == "0") {
                display = d.toString()
            } else if (display == "-0") {
                display = "-$d"
            } else if (display.count { it.isDigit() } < 12) {
                display += d
            }
        }
    }

    fun inputDot() {
        if (error) clear()
        if (expression.endsWith("=")) {
            expression = "0."
        } else if (waitingForOperand && pendingOp == null) {
            expression = "0."
        } else if (waitingForOperand && expression.endsWith("%")) {
            val cut = expression.lastIndexOfAny(OP_SYMBOLS)
            expression = if (cut >= 0) expression.substring(0, cut + 1) + "0." else "0."
        } else if (waitingForOperand) {
            expression += "0."
        } else if (!display.contains(".")) {
            expression += "."
        }
        if (waitingForOperand) {
            display = "0."
            waitingForOperand = false
        } else if (!display.contains(".")) {
            display += "."
        }
    }

    fun toggleSign() {
        if (error || display == "0") return
        val old = display
        display = if (display.startsWith("-")) display.drop(1) else "-$display"
        expression = if (expression.isNotEmpty() && !expression.endsWith("=") && expression.endsWith(old)) {
            expression.dropLast(old.length) + display
        } else {
            display
        }
    }

    fun percent() {
        if (error) return
        val v = display.toDoubleOrNull() ?: return
        val old = display
        display = formatNumber(v / 100.0)
        expression = if (expression.endsWith("=") || expression.isEmpty()) old + "%" else expression + "%"
        waitingForOperand = true
    }

    fun setOperator(op: Char) {
        if (error) return
        val current = display.toDoubleOrNull() ?: return
        if (pendingOp != null && !waitingForOperand) {
            val result = applyOp(pendingOp!!, accumulator ?: 0.0, current)
            if (result.isNaN() || result.isInfinite()) {
                display = "错误"
                expression = ""
                error = true
                pendingOp = null
                return
            }
            accumulator = result
            display = formatNumber(result)
        } else if (pendingOp == null) {
            accumulator = current
        }
        val sym = opSymbol(op)
        expression = when {
            expression.endsWith("=") -> display + sym
            expression.isEmpty() -> display + sym
            expression.last() in OP_SYMBOLS -> expression.dropLast(1) + sym
            else -> expression + sym
        }
        pendingOp = op
        waitingForOperand = true
        lastOp = null
        lastOperand = null
    }

    fun equals() {
        if (error) return
        if (pendingOp != null) {
            val a = accumulator ?: return
            val b = display.toDoubleOrNull() ?: return
            val result = applyOp(pendingOp!!, a, b)
            if (result.isNaN() || result.isInfinite()) {
                display = "错误"
                expression = ""
                error = true
                pendingOp = null
                return
            }
            if (expression.isNotEmpty() && expression.last() in OP_SYMBOLS) {
                expression += display
            }
            display = formatNumber(result)
            expression += "="
            lastOp = pendingOp
            lastOperand = b
            accumulator = result
            pendingOp = null
            waitingForOperand = true
        } else if (lastOp != null && lastOperand != null) {
            val a = display.toDoubleOrNull() ?: return
            val result = applyOp(lastOp!!, a, lastOperand!!)
            if (result.isNaN() || result.isInfinite()) {
                display = "错误"
                expression = ""
                error = true
                return
            }
            expression = display + opSymbol(lastOp!!) + formatNumber(lastOperand!!) + "="
            display = formatNumber(result)
            accumulator = result
            waitingForOperand = true
        }
    }

    fun clear() {
        display = "0"
        expression = ""
        accumulator = null
        pendingOp = null
        waitingForOperand = false
        lastOp = null
        lastOperand = null
        error = false
    }

    /** 在显示区左滑删除一位（iOS 手势）。 */
    fun backspace() {
        if (error) {
            clear()
            return
        }
        if (waitingForOperand) return
        if (expression.isNotEmpty() && !expression.endsWith("=")) {
            expression = expression.dropLast(1)
        }
        display = when {
            display.length <= 1 -> "0"
            display.length == 2 && display.startsWith("-") -> "0"
            else -> display.dropLast(1).let { if (it == "-" || it.isEmpty()) "0" else it }
        }
    }

    fun isActiveOperator(op: Char): Boolean =
        pendingOp == op && waitingForOperand && !error

    private fun applyOp(op: Char, a: Double, b: Double): Double = when (op) {
        '+' -> a + b
        '-' -> a - b
        '×' -> a * b
        '÷' -> if (b == 0.0) Double.NaN else a / b
        else -> b
    }
}

/** iOS 风格数字格式化：最多 9 位有效数字，超长用科学计数法。 */
fun formatNumber(v: Double): String {
    if (v.isNaN() || v.isInfinite()) return "错误"
    if (v == 0.0) return "0"
    val bd = BigDecimal(v).setScale(10, RoundingMode.HALF_UP).stripTrailingZeros()
    val plain = bd.toPlainString()
    val digits = plain.count { it.isDigit() }
    if (digits <= 9) return plain
    val raw = String.format(java.util.Locale.US, "%.8e", v)
    val parts = raw.split("e")
    val mantissa = parts[0].trimEnd('0').trimEnd('.')
    val exp = parts[1].toInt()
    return mantissa + "e" + (if (exp >= 0) "+" else "") + exp
}

@Composable
fun CalculatorScreen(onOpenConverter: () -> Unit) {
    val calc = remember { CalcState() }
    var soundOn by remember { mutableStateOf(true) }
    val zeroInteraction = remember { MutableInteractionSource() }
    val converterInteraction = remember { MutableInteractionSource() }
    val exprFontSize = if (calc.expression.length > 12) 20.sp else 26.sp
    // 包一层：每次按键先响一声，再执行原操作
    val press: (() -> Unit) -> () -> Unit = { action -> { KeyClick.play(); action() } }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // 顶部：按键音开关（默认开）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                text = if (soundOn) "🔊" else "🔇",
                fontSize = 20.sp,
                modifier = Modifier.clickable {
                    soundOn = !soundOn
                    KeyClick.enabled = soundOn
                    KeyClick.play()
                }
            )
        }
        // 显示区：左滑删除一位；上方小字显示实时算式
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { _, dragAmount ->
                        if (dragAmount < -20f) calc.backspace()
                    }
                },
            contentAlignment = Alignment.BottomEnd
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalAlignment = Alignment.End
            ) {
                if (calc.expression.isNotEmpty()) {
                    Text(
                        text = calc.expression,
                        color = ExprGray,
                        fontSize = exprFontSize,
                        fontWeight = FontWeight.Light,
                        maxLines = 1,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                // 主显示：数字变化时 120ms 淡入淡出 + 轻微缩放过渡
                AnimatedContent(
                    targetState = calc.display,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(120)) +
                            scaleIn(animationSpec = tween(120), initialScale = 0.97f)) togetherWith
                            (fadeOut(animationSpec = tween(120)) +
                                scaleOut(animationSpec = tween(120), targetScale = 1.03f))
                    },
                    label = "display",
                    modifier = Modifier.fillMaxWidth()
                ) { value ->
                    val fontSize = when {
                        value.length <= 6 -> 76.sp
                        value.length <= 9 -> 60.sp
                        else -> 44.sp
                    }
                    Text(
                        text = value,
                        color = White,
                        fontSize = fontSize,
                        fontWeight = FontWeight.Light,
                        maxLines = 1,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        // 第一行
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("AC", LightGray, Black, Modifier.weight(1f), press { calc.clear() })
            CalcButton("+/-", LightGray, Black, Modifier.weight(1f), press { calc.toggleSign() })
            CalcButton("%", LightGray, Black, Modifier.weight(1f), press { calc.percent() })
            OpButton("÷", calc, Modifier.weight(1f), onClick = press { calc.setOperator('÷') })
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("7", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('7') })
            CalcButton("8", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('8') })
            CalcButton("9", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('9') })
            OpButton("×", calc, Modifier.weight(1f), onClick = press { calc.setOperator('×') })
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("4", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('4') })
            CalcButton("5", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('5') })
            CalcButton("6", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('6') })
            OpButton("−", calc, Modifier.weight(1f), op = '-', onClick = press { calc.setOperator('-') })
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("1", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('1') })
            CalcButton("2", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('2') })
            CalcButton("3", DarkGray, White, Modifier.weight(1f), press { calc.inputDigit('3') })
            OpButton("+", calc, Modifier.weight(1f), onClick = press { calc.setOperator('+') })
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 0 键双倍宽，药丸形
            Box(
                modifier = Modifier
                    .weight(2f)
                    .aspectRatio(2.05f)
                    .then(pressScaleModifier(zeroInteraction))
                    .clip(RoundedCornerShape(50))
                    .background(DarkGray)
                    .clickable(interactionSource = zeroInteraction, indication = null) {
                        KeyClick.play()
                        calc.inputDigit('0')
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "0",
                    color = White,
                    fontSize = 30.sp,
                    modifier = Modifier.padding(start = 28.dp)
                )
            }
            CalcButton(".", DarkGray, White, Modifier.weight(1f), press { calc.inputDot() })
            CalcButton("=", Orange, White, Modifier.weight(1f), press { calc.equals() })
        }
        // 底部：货币换算入口（像 iOS 18 左下角的换算图标）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .then(pressScaleModifier(converterInteraction))
                    .clip(CircleShape)
                    .background(DarkGray)
                    .clickable(interactionSource = converterInteraction, indication = null) {
                        KeyClick.play()
                        onOpenConverter()
                    }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(text = "⇄ 货币换算", color = White, fontSize = 16.sp)
            }
        }
    }
}

@Composable
fun CalcButton(
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .then(pressScaleModifier(interactionSource))
            .clip(CircleShape)
            .background(bg)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, color = fg, fontSize = 30.sp)
    }
}

@Composable
fun OpButton(
    label: String,
    calc: CalcState,
    modifier: Modifier = Modifier,
    op: Char = label.first(),
    onClick: () -> Unit
) {
    val active = calc.isActiveOperator(op)
    // 运算符激活态：橙白互换用 150ms 颜色渐变过渡，不再瞬间跳变
    val bgColor by animateColorAsState(
        targetValue = if (active) White else Orange,
        animationSpec = tween(150),
        label = "opBg"
    )
    val fgColor by animateColorAsState(
        targetValue = if (active) Orange else White,
        animationSpec = tween(150),
        label = "opFg"
    )
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .then(pressScaleModifier(interactionSource))
            .clip(CircleShape)
            .background(bgColor)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, color = fgColor, fontSize = 32.sp)
    }
}
