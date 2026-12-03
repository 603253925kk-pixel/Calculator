package com.example.ioscalculator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.BigDecimal
import java.math.RoundingMode

private val Orange = Color(0xFFFF9F0A)
private val LightGray = Color(0xFFA5A5A5)
private val DarkGray = Color(0xFF333333)
private val Black = Color.Black
private val White = Color.White

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(background = Black, surface = Black)
            ) {
                var screen by remember { mutableStateOf("calc") }
                if (screen == "calc") {
                    CalculatorScreen(onOpenConverter = { screen = "converter" })
                } else {
                    ConverterScreen(onBack = { screen = "calc" })
                }
            }
        }
    }
}

/** iOS 基本计算器：从左到右立即执行，不按数学优先级。 */
class CalcState {
    var display by mutableStateOf("0")
    private var accumulator: Double? = null
    private var pendingOp: Char? = null
    var waitingForOperand by mutableStateOf(false)
    private var lastOp: Char? = null
    private var lastOperand: Double? = null
    private var error by mutableStateOf(false)

    fun inputDigit(d: Char) {
        if (error) clear()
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
        if (waitingForOperand) {
            display = "0."
            waitingForOperand = false
        } else if (!display.contains(".")) {
            display += "."
        }
    }

    fun toggleSign() {
        if (error || display == "0") return
        display = if (display.startsWith("-")) display.drop(1) else "-$display"
    }

    fun percent() {
        if (error) return
        val v = display.toDoubleOrNull() ?: return
        display = formatNumber(v / 100.0)
        waitingForOperand = true
    }

    fun setOperator(op: Char) {
        if (error) return
        val current = display.toDoubleOrNull() ?: return
        if (pendingOp != null && !waitingForOperand) {
            val result = applyOp(pendingOp!!, accumulator ?: 0.0, current)
            if (result.isNaN() || result.isInfinite()) {
                display = "错误"
                error = true
                pendingOp = null
                return
            }
            accumulator = result
            display = formatNumber(result)
        } else if (pendingOp == null) {
            accumulator = current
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
                error = true
                pendingOp = null
                return
            }
            display = formatNumber(result)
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
                error = true
                return
            }
            display = formatNumber(result)
            accumulator = result
            waitingForOperand = true
        }
    }

    fun clear() {
        display = "0"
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
    val fontSize = when {
        calc.display.length <= 6 -> 76.sp
        calc.display.length <= 9 -> 60.sp
        else -> 44.sp
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Black)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // 显示区：左滑删除一位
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
            Text(
                text = calc.display,
                color = White,
                fontSize = fontSize,
                fontWeight = FontWeight.Light,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )
        }
        // 第一行
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("AC", LightGray, Black, Modifier.weight(1f)) { calc.clear() }
            CalcButton("+/-", LightGray, Black, Modifier.weight(1f)) { calc.toggleSign() }
            CalcButton("%", LightGray, Black, Modifier.weight(1f)) { calc.percent() }
            OpButton("÷", calc, Modifier.weight(1f)) { calc.setOperator('÷') }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("7", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('7') }
            CalcButton("8", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('8') }
            CalcButton("9", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('9') }
            OpButton("×", calc, Modifier.weight(1f)) { calc.setOperator('×') }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("4", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('4') }
            CalcButton("5", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('5') }
            CalcButton("6", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('6') }
            OpButton("−", calc, Modifier.weight(1f), op = '-') { calc.setOperator('-') }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CalcButton("1", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('1') }
            CalcButton("2", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('2') }
            CalcButton("3", DarkGray, White, Modifier.weight(1f)) { calc.inputDigit('3') }
            OpButton("+", calc, Modifier.weight(1f)) { calc.setOperator('+') }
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
                    .clip(RoundedCornerShape(50))
                    .background(DarkGray)
                    .clickable { calc.inputDigit('0') },
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "0",
                    color = White,
                    fontSize = 30.sp,
                    modifier = Modifier.padding(start = 28.dp)
                )
            }
            CalcButton(".", DarkGray, White, Modifier.weight(1f)) { calc.inputDot() }
            CalcButton("=", Orange, White, Modifier.weight(1f)) { calc.equals() }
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
                    .clip(CircleShape)
                    .background(DarkGray)
                    .clickable { onOpenConverter() }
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
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick),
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
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(if (active) White else Orange)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, color = if (active) Orange else White, fontSize = 32.sp)
    }
}
