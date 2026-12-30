# 听我读 (Listen Reader)

本地优先的 Android 朗读应用：采集网页、粘贴文本或导入文本文件，用 LLM 清洗分段，再通过 StepFun 或千问 TTS 合成语音，交给 Media3 后台连续播放。所有数据（采集快照、朗读文稿、音频）保存在本地，Key 仅以加密形式存储。

## 功能

- **采集**：输入网页 URL、粘贴纯文本，或从文件管理器选择 txt / Markdown 等文本文件导入；也可以把文本文件从文件管理器分享给应用。网页会自动提取正文（Readability），微信公众号文章有专用模板，支持展开折叠正文；Markdown 会归一为适合朗读的纯文本。
- **清洗分段**：调用 OpenAI 兼容的 LLM 把正文整理成适合朗读的语段；LLM 不可用时自动回退规则分段。
- **语音合成**：三档 TTS——StepFun `step-tts-mini`（默认，27 个官方音色）、千问 `qwen-audio-3.0-tts-flash`（备选，12 个系统音色）与自建 Qwen3-TTS 服务（个人部署）；切换模型时当前音色自动归一化到目标模型的合法音色，音频按语段本地缓存，缓存后可离线播放。
- **播放**：语段级进度切换、音色切换、睡眠定时器、后台播放与通知控制；资料库支持继续收听与历史归档管理。
- **检查更新**：以 GitHub Release 正式版为准；设置页可开关自动检查与随时手动检查，发现新版本时在资料库顶部提示并可跳转浏览器下载 APK。

## BYOK 配置

在应用内「设置」页配置。朗读服务三选一，在「朗读」区切换当前服务，朗读模型随服务固定，音色在同一卡片选择：

- **LLM（清洗）**：填写 OpenAI 兼容的端点、模型与 API Key。默认端点 `https://openrouter.ai/api/v1`，默认模型 `openai/gpt-4.1-mini`，可改为任意兼容服务。
- **StepFun（朗读）**：填写 StepFun 的 API Key。
- **千问（朗读）**：填写千问平台的 API Key，端点固定为官方端点，无需配置。
- **自建 Qwen3-TTS（朗读）**：默认指向公网端点 `https://tts-server.cnife.cn`，可改为任意兼容的自建服务地址；服务开启鉴权时填写 API Key，保存后同样仅显示状态，可随时清除。

各配置区均提供「测试连接」以验证配置。Key 保存后仅显示「已加密保存」，不会明文回显。

## 构建

需要 Android SDK（compileSdk 35，minSdk 26）：

```bash
./gradlew assembleDebug
```

## 术语

产品与代码使用的领域术语（Source、Script、Segment、AudioTrack 等）见 [GLOSSARY.md](GLOSSARY.md)。

## 许可

[MIT](LICENSE)。内嵌的第三方提取脚本署名见 `app/src/main/assets/extract/NOTICE`。
