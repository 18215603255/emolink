# Emolink

一个纯本地的安卓表情包图库：在任何 App（抖音 / 微信 / QQ…）里看到的表情「保存一次」，之后一键发到任意 App 的聊天窗。不需要注册、不需要服务器、不需要联网，所有数据只存在手机里。

## 功能

- **抓屏保存（核心）**：开启悬浮球后，在任何 App 里点 📷 截图、点 🎞 录 5 秒；自动跳回 Emolink 框选表情，存为图片或 GIF。抖音私聊表情不能分享到站外、评论区表情只能"添加到抖音表情"，这些都能用抓屏保存
- **分享保存**：QQ / 微博等 App 里「分享 → Emolink」直接存入；微信图片保存到相册后一键导入。相同内容自动去重（SHA-256）
- **发送**：点表情 → 系统分享面板 → 微信 / QQ / 抖音，直接进聊天窗，GIF 保持动图；另有「复制到剪贴板」兜底
- **管理**：标签、搜索、收藏、长按多选批量发送 / 删除
- **备份**：一键导出全部到相册 / 文件 / 网盘
- 支持 GIF、PNG、JPG、WebP 图片与 MP4 / WebM 视频

## 技术栈

Vue 3 + TypeScript + Vite，通过 [Capacitor](https://capacitorjs.com/) 打包成安卓 APK；本地存储基于 Capacitor Filesystem（图片文件 + `index.json` 索引）。安卓原生层全部手写 Java、零第三方依赖：

- `CaptureService`：MediaProjection 录屏前台服务 + 可拖动悬浮球，截图 / 按帧录制
- `ScreenCapturePlugin`：录屏授权、裁剪保存为 PNG、多帧编码为 GIF
- `GifEncoder` / `Quantizer`：GIF89a 编码器（LZW）与 median-cut 256 色量化
- `ShareReceiverPlugin`：接收系统分享的图片 / 视频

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

仓库里 App 图标以 base64 文本形式存放在 `assets-b64/`，打包前由 `scripts/gen-assets.mjs` 自动还原；`gradle-wrapper.jar` 缺失时也会由该脚本自动下载。

## 平台限制说明

- 抖音私聊里的表情不能分享到抖音以外、评论区表情只能"添加到抖音表情"，所以 Emolink 用悬浮球抓屏（截图 / 录 5 秒）的方式保存，得到的是截图而不是原文件
- 微信不开放「添加到表情面板」接口，Emolink 无法自动把表情放进微信的表情栏，只能直接发送到聊天窗
- 微信聊天图片不能直接分享给其他 App，需抓屏或先保存到手机再导入

## 许可

MIT
