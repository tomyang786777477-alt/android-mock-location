# android-mock-location

安卓手机模拟定位 App：输入经纬度后，通过前台服务把模拟位置持续推送给系统，
其他应用读取到的 GPS / 网络定位即为所设置的位置。

> 本应用仅供开发测试使用（例如测试基于位置的功能），请勿用于违反相关服务条款或法律法规的用途。

## 功能

- 输入纬度 / 经度，一键开始 / 停止模拟定位，运行中可更新位置
- 前台服务持续推送模拟位置（每秒一次），带常驻通知，熄屏不中断
- 同时注册 GPS 与 NETWORK 两个 test provider，覆盖面更广
- 状态实时显示；未在开发者选项中选择本应用时会给出明确提示
- 一键跳转开发者选项设置页

## 原理

Android 允许开发者在「开发者选项」中指定一个「模拟位置应用」。
被指定的应用可以通过 `LocationManager.addTestProvider()` 注册测试
provider，并用 `setTestProviderLocation()` 注入模拟坐标；
停止时用 `removeTestProvider()` 移除，系统恢复真实定位。
本应用将这一过程封装在前台服务 `MockLocationService` 中，
界面使用 Kotlin + Jetpack Compose（Material 3）。

## 使用步骤

1. 在手机上开启开发者选项：设置 → 关于手机 → 连续点击「版本号」7 次。
2. 打开本应用，点击「打开开发者选项」，在开发者选项中找到
   「选择模拟位置应用」，选择「模拟定位」。
3. 回到本应用，授予定位权限（Android 13+ 还会请求通知权限）。
4. 输入目标纬度（-90 ~ 90）与经度（-180 ~ 180），点击「开始模拟」。
5. 打开地图等应用确认位置已变化；点击「停止」恢复真实定位。

## 构建

- 语言 / UI：Kotlin + Jetpack Compose + Material 3
- 构建：Gradle Kotlin DSL，minSdk 26，targetSdk / compileSdk 35
- 包名：`com.tomyang.mocklocation`

用 Android Studio 打开本项目，等待 Gradle 同步完成后即可运行到手机。
仓库中只包含 `gradle/wrapper/gradle-wrapper.properties`（未包含二进制的
`gradle-wrapper.jar`）：Android Studio 同步时会自动处理；
若在命令行构建，请先运行 `gradle wrapper` 生成 wrapper，或使用本机已安装的 Gradle。

## 注意事项

- 模拟位置是否生效取决于目标应用读取定位的方式；部分应用会检测
  `Location.isMock` 标记并拒绝模拟位置，这是系统层面的限制。
- 停止模拟或卸载应用后，系统会自动恢复真实定位。
- 仅供开发测试使用。
