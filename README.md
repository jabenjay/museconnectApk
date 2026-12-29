# MuseConnect Android 全屏壳

为自托管 Docker 版 [MuseConnect](https://github.com/znc15/MuseConnect) 设计的超轻量全屏 Android WebView 客户端。

## 特性
- **零第三方依赖**：纯 Java + Android 系统 SDK，开启 R8 混淆与资源压缩后 Release APK 仅约几十 KB。
- **真正全屏**：无浏览器地址栏与底栏，默认开启沉浸式全屏（从屏幕边缘滑动可临时呼出系统栏），并自动适配软键盘高度避免遮挡输入框。
- **登录与页面持久化**：完整保留 Cookie 与 LocalStorage（支持 `ADMIN_TOKEN` 自动填入），并自动记录退出前最后所在的页面（兼容 SPA 路由切换），下次启动直接回到该页面。
- **原生图片放大预览**：点击 WebP/PNG/JPG 等图片链接不再直接触发下载，而是打开全屏双指缩放查看器；长按支持复制图片、保存到相册/MuseConnect、在浏览器打开与复制链接。
- **兼容网页能力**：支持内网 HTTP、自签名 HTTPS 证书（可选信任）、图片/文件上传、文件下载与语音麦克风权限。
- **干净无遮挡的设置入口**：
  - 长按桌面图标 → 点击「服务器设置」
  - 或在应用内快速连点右上角 5 次呼出快捷菜单（刷新 / 设置 / 切换全屏 / 清缓存）。

## 编译 APK

### 方式一：GitHub Actions 一键构建（推荐）
1. 新建一个 GitHub 仓库，将本压缩包**根目录内容**推送到 `main` 分支。
2. 进入仓库 **Actions** 页面，等待 `Build MuseConnect APK` 运行完成。
3. 在 **Artifacts** 中下载 `MuseConnect-release-apk` 解压安装即可。

### 方式二：本地 Gradle 构建
需要安装 JDK 17、Android SDK (API 35) 与 Gradle 8.10+：
```bash
gradle assembleRelease
```
输出文件：`app/build/outputs/apk/release/app-release.apk`。
