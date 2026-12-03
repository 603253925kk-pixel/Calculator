# 计算器（iOS 风格，Android 原生版）

仿 iOS 自带计算器的 Android 应用，Kotlin + Jetpack Compose 编写。

## 功能

- **计算器**：黑色界面，右上角大数字显示；AC / +/- / % / ÷、数字键、橙色运算符键；
  iOS 式从左到右立即运算（不按数学优先级），可连续运算、重复按 = 重复上一步运算；
  显示区左滑删除一位；数字过长自动缩小字号；除零显示“错误”。
- **货币换算**：点计算器左下角“⇄ 货币换算”进入；输入金额、选两种货币即时换算；
  汇率从免费接口 https://api.exchangerate-api.com/v4/latest/USD 实时拉取，
  断网时用内置参考汇率；下方有全部货币的汇率列表，并标注汇率来源。

## 构建

推送到 `main` 分支后 GitHub Actions 自动构建 debug APK，
产物在 Actions 的 Artifacts（app-debug）和 Releases（build-N 标签）里下载。

- 包名：`com.example.ioscalculator`
- minSdk 26，targetSdk 34
