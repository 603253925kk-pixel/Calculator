package com.example.ioscalculator

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.util.Locale

/** 常用货币：代码 -> 中文名 */
val CURRENCIES: List<Pair<String, String>> = listOf(
    "USD" to "美元",
    "CNY" to "人民币",
    "EUR" to "欧元",
    "JPY" to "日元",
    "HKD" to "港币",
    "GBP" to "英镑",
    "KRW" to "韩元",
    "SGD" to "新加坡元",
    "AUD" to "澳大利亚元",
    "CAD" to "加拿大元",
    "CHF" to "瑞士法郎",
    "INR" to "印度卢比",
    "THB" to "泰铢",
    "TWD" to "新台币",
    "MYR" to "马来西亚林吉特",
    "IDR" to "印度尼西亚盾",
    "PHP" to "菲律宾比索",
    "VND" to "越南盾",
    "RUB" to "俄罗斯卢布",
    "BRL" to "巴西雷亚尔",
    "MXN" to "墨西哥比索",
    "NZD" to "新西兰元",
    "SEK" to "瑞典克朗",
    "NOK" to "挪威克朗",
    "DKK" to "丹麦克朗",
    "PLN" to "波兰兹罗提",
    "TRY" to "土耳其里拉",
    "ZAR" to "南非兰特",
    "AED" to "阿联酋迪拉姆",
    "SAR" to "沙特里亚尔"
)

/** 断网时的内置参考汇率（每 1 美元）。 */
val FALLBACK_RATES: Map<String, Double> = mapOf(
    "USD" to 1.0,
    "CNY" to 7.10,
    "EUR" to 0.92,
    "JPY" to 154.0,
    "HKD" to 7.80,
    "GBP" to 0.79,
    "KRW" to 1380.0,
    "SGD" to 1.34,
    "AUD" to 1.52,
    "CAD" to 1.36,
    "CHF" to 0.88,
    "INR" to 83.5,
    "THB" to 35.5,
    "TWD" to 31.8,
    "MYR" to 4.70,
    "IDR" to 15800.0,
    "PHP" to 58.0,
    "VND" to 24500.0,
    "RUB" to 90.0,
    "BRL" to 5.6,
    "MXN" to 19.5,
    "NZD" to 1.66,
    "SEK" to 10.4,
    "NOK" to 10.9,
    "DKK" to 6.85,
    "PLN" to 4.0,
    "TRY" to 32.5,
    "ZAR" to 18.2,
    "AED" to 3.67,
    "SAR" to 3.75
)

class ConverterViewModel : ViewModel() {
    var rates by mutableStateOf<Map<String, Double>>(FALLBACK_RATES)
    var source by mutableStateOf("离线汇率（内置参考）")
    var loading by mutableStateOf(true)

    init {
        refresh()
    }

    fun refresh() {
        loading = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val url = URL("https://api.exchangerate-api.com/v4/latest/USD")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "GET"
                }
                if (conn.responseCode == 200) {
                    val text = conn.inputStream.bufferedReader().readText()
                    val json = JSONObject(text)
                    val ratesJson = json.getJSONObject("rates")
                    val map = mutableMapOf<String, Double>()
                    val keys = ratesJson.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = ratesJson.getDouble(k)
                    }
                    val date = json.optString("date", "")
                    withContext(Dispatchers.Main) {
                        rates = map
                        source = "汇率来源：exchangerate-api.com（实时）" +
                            if (date.isNotEmpty()) " · $date" else ""
                        loading = false
                    }
                } else {
                    withContext(Dispatchers.Main) { loading = false }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { loading = false }
            }
        }
    }
}

private fun formatAmount(v: Double): String {
    val nf = NumberFormat.getNumberInstance(Locale.US)
    nf.maximumFractionDigits = 2
    nf.minimumFractionDigits = 0
    return nf.format(v)
}

private fun formatRate(v: Double): String {
    val nf = NumberFormat.getNumberInstance(Locale.US)
    nf.maximumFractionDigits = 4
    nf.minimumFractionDigits = 0
    return nf.format(v)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConverterScreen(onBack: () -> Unit) {
    val vm: ConverterViewModel = viewModel()
    var amountText by remember { mutableStateOf("100") }
    var fromCode by remember { mutableStateOf("USD") }
    var toCode by remember { mutableStateOf("CNY") }

    val amount = amountText.toDoubleOrNull() ?: 0.0
    val fromRate = vm.rates[fromCode] ?: 1.0
    val toRate = vm.rates[toCode] ?: 1.0
    val result = if (fromRate == 0.0) 0.0 else amount / fromRate * toRate
    val toName = CURRENCIES.firstOrNull { it.first == toCode }?.second ?: toCode

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedBorderColor = Color(0xFFFF9F0A),
        unfocusedBorderColor = Color(0xFF555555),
        focusedLabelColor = Color(0xFFFF9F0A),
        unfocusedLabelColor = Color(0xFFAAAAAA),
        cursorColor = Color(0xFFFF9F0A)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹ 计算器",
                color = Color(0xFFFF9F0A),
                fontSize = 18.sp,
                modifier = Modifier.clickable { KeyClick.play(); onBack() }
            )
            Text(
                text = "货币换算",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp)
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Text(
                    text = if (vm.loading) "更新中…" else "↻ 更新",
                    color = Color(0xFFFF9F0A),
                    fontSize = 16.sp,
                    modifier = Modifier.clickable { KeyClick.play(); vm.refresh() }
                )
            }
        }

        OutlinedTextField(
            value = amountText,
            onValueChange = { v ->
                if (v.isEmpty() || v.matches(Regex("^\\d*(\\.\\d{0,4})?$"))) amountText = v
            },
            label = { Text("金额") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            colors = fieldColors,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CurrencyPicker(
                label = "从",
                code = fromCode,
                onSelect = { fromCode = it },
                colors = fieldColors,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "⇄",
                color = Color(0xFFFF9F0A),
                fontSize = 24.sp,
                modifier = Modifier.clickable {
                    KeyClick.play()
                    val tmp = fromCode
                    fromCode = toCode
                    toCode = tmp
                }
            )
            CurrencyPicker(
                label = "到",
                code = toCode,
                onSelect = { toCode = it },
                colors = fieldColors,
                modifier = Modifier.weight(1f)
            )
        }

        Text(
            text = "≈ ${formatAmount(result)} $toName",
            color = Color.White,
            fontSize = 36.sp,
            fontWeight = FontWeight.Light,
            modifier = Modifier.padding(top = 20.dp, bottom = 4.dp)
        )
        Text(
            text = "$amountText ${CURRENCIES.firstOrNull { it.first == fromCode }?.second ?: fromCode} = ${formatAmount(result)} $toName",
            color = Color(0xFFAAAAAA),
            fontSize = 14.sp
        )
        Text(
            text = vm.source,
            color = Color(0xFF888888),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )

        Text(
            text = "汇率（以 $fromCode 为基准）",
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(CURRENCIES) { (code, name) ->
                val rate = vm.rates[code]
                if (rate != null && fromRate != 0.0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "$code · $name", color = Color.White, fontSize = 16.sp)
                        Text(
                            text = "1 $fromCode = ${formatRate(rate / fromRate)} $code",
                            color = Color(0xFFCCCCCC),
                            fontSize = 16.sp
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurrencyPicker(
    label: String,
    code: String,
    onSelect: (String) -> Unit,
    colors: androidx.compose.material3.TextFieldColors,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val name = CURRENCIES.firstOrNull { it.first == code }?.second ?: code
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = "$code $name",
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = colors,
            modifier = Modifier.menuAnchor()
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            CURRENCIES.forEach { (c, n) ->
                DropdownMenuItem(
                    text = { Text("$c · $n") },
                    onClick = {
                        KeyClick.play()
                        onSelect(c)
                        expanded = false
                    }
                )
            }
        }
    }
}
