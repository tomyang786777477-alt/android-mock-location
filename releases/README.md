# 公开版 APK 下载

`android-mock-location-1.7-public.apk.b64` 是公开版 APK 的 Base64 文本
（仓库工具不支持直接提交二进制文件，故以文本形式存放）。
解码还原 APK：

```bash
base64 -d android-mock-location-1.7-public.apk.b64 > android-mock-location-1.7-public.apk
sha256sum -c android-mock-location-1.7-public.apk.sha256
```

- 版本：1.7-public（versionCode 8），minify 构建，debug 签名，可直接安装
- SHA256：`76c033579e831cf01b938ac26bb6bbdcfa3af3bae399566955cd21d8fc80fc36`
- 内容：不含任何内置密钥；底图 OpenStreetMap / CARTO
  （© OpenStreetMap contributors © CARTO），标注 CARTO，
  地址搜索 Nominatim / Photon
- 使用：开启开发者选项，在「选择模拟位置应用」中选本应用，
  授予定位权限，地图选点后点「开始模拟」
- 仅供开发测试使用
