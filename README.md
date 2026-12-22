# android-mock-location

安卓手机模拟定位 App：滑动地图选点、搜索地址或输入经纬度后，通过前台服务
把模拟位置持续推送给系统，其他应用读取到的 GPS / 网络定位即为所设置的位置。

> 本应用仅供开发测试使用（例如测试基于位置的功能），请勿用于违反相关服务条款或法律法规的用途。

## 公开版 APK（1.8-public）

公开版不含任何内置密钥，默认只用免 key 地图；国内使用可在设置里
自填自己的天地图 / 吉林一号密钥（只保存在本机，不上传）：

- **底图**：OpenStreetMap 标准图、CARTO 彩色/浅色底图（均为 WGS-84，
  地图数据 © OpenStreetMap contributors，底图 © CARTO）
- **标注**：CARTO 标注（可开关叠加）
- **地址搜索**：OpenStreetMap Nominatim + Photon（遵守其使用政策，带应用标识）
- **自填天地图 key（国内可用）**：在 [tianditu.gov.cn](https://www.tianditu.gov.cn/)
  服务中心免费申请，创建应用时分别建「浏览器端」和「服务器端」两个 tk，
  填入 App 设置后图层面板出现天地图影像/矢量/标注，地址搜索启用
  天地图 POI；只填一个也能用，另一用途自动借用
- **自填吉林一号 key**：在吉林一号平台申请 mk/tk，填入 App 设置后
  图层面板出现吉林一号卫星影像，可叠加天地图/CARTO 标注
- **下载**：[GitHub Release v1.8-public](https://github.com/tomyang786777477-alt/android-mock-location/releases/tag/v1.8-public)
  附件 `android-mock-location-1.8-public.apk`（minify 构建、debug 签名，
  可直接安装；SHA256 见 Release 说明）。旧版
  [v1.7-public](https://github.com/tomyang786777477-alt/android-mock-location/releases/tag/v1.7-public)
  仍可下载
- **使用方法**：安装后开启开发者选项（设置 → 关于手机 → 连点版本号 7 次），
  在开发者选项「选择模拟位置应用」中选本应用，授予定位权限，
  地图选点或搜索地址后点「开始模拟」，点「停止」恢复真实定位
- **声明**：仅供开发测试使用（例如测试基于位置的功能），
  请勿用于违反相关服务条款或法律法规的用途

仓库代码分两个版本（product flavor）构建，共享全部功能代码，
仅图层/搜索源/密钥不同：`personal` 为作者自用版（密钥内置于本地配置，
不发布 APK），`publicEdition` 为上述公开版，构建过程不接触任何密钥，
用户自填密钥只存本机 SharedPreferences。

## 功能（自用版）

- **地图选点**：滑动地图或点击地图，红色准星处即为目标位置
  （WebView + 本地打包的 Leaflet 1.9.4）
- **可切换底图**：吉林一号卫星影像（WMTS，需在 App 内填 mk/tk，WGS-84）、
  高德地图（免 key 兜底，GCJ-02）、天地图影像/矢量（需天地图 tk，可内置或在设置里填）
- **可切换标注图层**：CARTO 标注（WGS-84，与卫星影像对齐，中文注记较少）、
  高德标注（中文丰富，但 GCJ-02 叠加在卫星图上偏移几百米）、
  天地图注记（CGCS2000 与影像对齐，需天地图 tk；默认叠加在吉林一号影像上）、无标注
- **地图密钥设置**：吉林一号 mk/tk、天地图 tk 只保存在本机
  （SharedPreferences），不写入代码仓库
- **地址搜索**：输入地址 / 地名搜索，点选结果后地图跳到该点
  （免 key 公共服务：OpenStreetMap Nominatim 为主、Photon 兜底）
- **手动经纬度**：保留原有输入方式，可一键在地图上显示
- 一键开始 / 更新 / 停止模拟定位；前台服务每秒推送，带常驻通知
- 同时注册 GPS 与 NETWORK 两个 test provider，覆盖面更广
- 状态实时显示；未在开发者选项中选择本应用时会给出明确提示
- 一键跳转开发者选项设置页

## 坐标系说明（重要）

- 吉林一号卫星影像 / 天地图为 WGS-84 / CGCS2000 原始坐标，选点近似直接注入；
  高德地图瓦片使用 **GCJ-02** 坐标系（国内地图的偏移坐标）；
  Android 模拟定位注入的是 **WGS-84**（卫星定位原始坐标）。
- App 在地图选点后自动把 GCJ-02 转成 WGS-84 再注入
  （`CoordinateTransform`：公开变换公式 + 迭代求逆），界面同时显示两套坐标。
- 地址搜索（Nominatim / Photon）返回 WGS-84，地图显示时转成 GCJ-02，
  注入时仍用 WGS-84，避免二次偏移。
- 国内 App（钉钉、微信、抖音等）拿到 WGS-84 后通常自行转 GCJ-02 显示，
  落点应与地图选点一致；个别 App 转换规则不同或用其他定位源时仍可能偏移。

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
4. 搜索地址点选结果，或滑动地图让准星对准目标，或手动输入经纬度。
5. 点击「开始模拟」；打开其他应用确认位置已变化；点击「停止」恢复真实定位。

## 构建

- 语言 / UI：Kotlin + Jetpack Compose + Material 3，地图 WebView + Leaflet
- 构建：Gradle Kotlin DSL，minSdk 26，targetSdk / compileSdk 35
- 包名：`com.tomyang.mocklocation`

用 Android Studio 打开本项目，等待 Gradle 同步完成后即可运行到手机。
构建公开版无需任何密钥：`gradle :app:assemblePublicEditionRelease`，
用户可在 App 设置里自填天地图 / 吉林一号密钥。
构建自用版前把 `app/src/main/java/com/tomyang/mocklocation/LocalKeys.kt.example`
复制为 `app/src/personal/java/com/tomyang/mocklocation/LocalKeys.kt`
并填入自己的密钥（该文件已被 gitignore，不要提交），然后
`gradle :app:assemblePersonalDebug`。
仓库中只包含 `gradle/wrapper/gradle-wrapper.properties`（未包含二进制的
`gradle-wrapper.jar`）：Android Studio 同步时会自动处理；
若在命令行构建，请先运行 `gradle wrapper` 生成 wrapper，或使用本机已安装的 Gradle。

## 注意事项

- **兜底地图风险**：底图是免 key 直连的高德瓦片，属于未授权使用，
  可能随时被封或失效；地址搜索是免 key 公共服务，国内可用性不保证，
  搜索失败时请用地图选点或手动输入。正式方案应申请天地图 / 高德 key。
- 模拟位置是否生效取决于目标应用读取定位的方式；部分应用会检测
  `Location.isMock` 标记、或使用 WiFi / 基站 / IP 定位并拒绝模拟位置，
  钉钉考勤等场景可能识别，无法保证全部 App 生效。
- 停止模拟或卸载应用后，系统会自动恢复真实定位。
- 仅供开发测试使用。
