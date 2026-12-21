# Emolink

一个纯本地的安卓表情包图库：在微信 / QQ / 抖音里看到的表情「保存一次」，之后一键发到任意 App 的聊天窗。不需要注册、不需要服务器、不需要联网，所有数据只存在手机里。

## 功能

- **保存**：QQ / 抖音里「分享 → Emolink」直接存入；微信图片保存到相册后一键导入。相同内容自动去重（SHA-256）
- **发送**：点表情 → 系统分享面板 → 微信 / QQ / 抖音，直接进聊天窗，GIF 保持动图；另有「复制到剪贴板」兜底
- **管理**：标签、搜索、收藏、长按多选批量发送 / 删除
- **备份**：一键导出全部到相册 / 文件 / 网盘
- 支持 GIF、PNG、JPG、WebP 图片与 MP4 / WebM 视频

## 技术栈

Vue 3 + TypeScript + Vite，通过 [Capacitor](https://capacitorjs.com/) 打包成安卓 APK；本地存储基于 Capacitor Filesystem（图片文件 + `index.json` 索引），安卓原生层用一个约 150 行的 Java 插件接收系统分享（`ShareReceiverPlugin`）。

## 本地开发

```bash
npm install
npm run dev        # 浏览器预览界面
```

## 打包 APK

需要 Node.js ≥ 18、JDK 21、Android SDK（platform 35）。

```bash
npm run apk        # 构建前端 → 还原二进制资源 → 同步 → Gradle 打包
```

产物：`android/app/build/outputs/apk/debug/app-debug.apk`

仓库里图标和 `gradle-wrapper.jar` 以 base64 文本形式存放在 `assets-b64/`，打包前由 `scripts/gen-assets.mjs` 自动还原。

## 平台限制说明

- 微信不开放「添加到表情面板」接口，Emolink 无法自动把表情放进微信的表情栏，只能直接发送到聊天窗
- 微信聊天图片不能直接分享给其他 App，需先保存到手机再导入
- 抖音对系统分享图片的支持不稳定，推荐「复制」后粘贴

## 许可

MIT
