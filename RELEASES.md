# 版本记录

每一版都保留在 GitHub 提交历史中，可用对应 commit 回溯/检出该版代码。
（GitHub 工具不支持创建 tag，故以本文件记录各版 commit。）

| 版本 | versionCode | Commit | 主要变更 |
| --- | --- | --- | --- |
| v1.1 | 2 | `aae2469ad18f017f454873cbd096797824e049b4` | 第一期功能：Leaflet 地图选点、多底图切换（吉林一号/高德/天地图）、标注图层、地址搜索、手动经纬度、模拟定位前台服务 |
| v1.2 | 3 | `09082e1796d5fa8a2abd30e62af7bb5b10cd0b6d` | 补 `ACCESS_MOCK_LOCATION` 声明（开发者选项列表可见）、地图缩放（双指/双击/+/- 按钮）、WebView 瓦片加载放开、瓦片失败提示与兜底切换 |
| v1.3 | 4 | `41fcd710dd450be433be20a45691decf73f281ef` + `54c12c9e51c704854c8141b990dcf9eb5e301f88` | 修地图容器高度塌陷白屏与准星偏移；UI 改版（全屏地图+悬浮搜索+底部卡片）；地址搜索双源合并按距离排序；吉林一号 key 内置 |
| v1.4 | 5 | `359b56d5848e990ce8e50b5d55929eaf3f2dbcb2` | 天地图浏览器端/服务器端 key 内置；默认吉林一号影像叠天地图注记；搜索走天地图 POI；备用 key 自动重试 |
| v1.5 | 6 | `5809ad597d4095e2a9dbd2eb82f3793a98fcbae5` | 修桥回调同名递归（吉林一号未显示根因）；图层/设置面板三种关闭方式；标注独立开关+选源，底图与标注任意组合 |
| v1.6 | 7 | `1b3977dd52a5ba0210e5e89a5b5e19ced2935549` | 审查清单 13 项修复：失败提示不被覆盖、推送失败不假报、初始选点竞态、补 FUSED provider、选点持久化、运行中自动更新注入等；新增注入自检（回读 GPS/NETWORK/FUSED 坐标与 mock 标记） |
| v1.7 | 8 | 见本文件所在提交 | 免 root 最新做法：推送 1Hz→4Hz；`satellites`/`meanCn0`/`maxCn0` extras；精度/海拔/速度/航向自然化与亚米抖动；枚举厂商 provider 四路注入；修自动更新旧任务覆盖、failAndStop 前台顺序、自检逐路判定；界面加使用提示 |

| v1.7-public | 8 | 见公开版提交 | 公开版：去掉吉林一号/天地图/高德图层与全部内置密钥，底图只用 OpenStreetMap + CARTO（带署名），搜索只用 Nominatim/Photon；APK 发布在 [GitHub Release v1.7-public](https://github.com/tomyang786777477-alt/android-mock-location/releases/tag/v1.7-public) 附件，可直接下载安装 |
| v1.8-public | 9 | 见本文件所在提交 | 公开版加自填密钥：设置里可填自己的天地图浏览器端 tk（瓦片/标注）+ 服务器端 tk（POI 搜索）与吉林一号 mk/tk（卫星影像），填了之后对应图层出现、可任意叠加标注，没填保持 OSM/CARTO 默认；密钥只存本机，APK 不含任何内置密钥；APK 发布在 [GitHub Release v1.8-public](https://github.com/tomyang786777477-alt/android-mock-location/releases/tag/v1.8-public) 附件 |

说明：所有密钥只注入自用版交付 APK 的本地配置，未进入本仓库；仓库克隆构建
自用版需自行在 `app/src/personal/java/com/tomyang/mocklocation/LocalKeys.kt`
（参考 `LocalKeys.kt.example`）填入自己的吉林一号/天地图密钥。
公开版（`publicEdition` flavor）不含任何内置密钥，APK 可公开下载；
用户自填的天地图 / 吉林一号密钥只保存在其本机。
