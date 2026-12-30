# 发版与客户端更新检查

## 发版

推送形如 `v1.2.3` 的 tag 会触发 `.github/workflows/release.yml`：构建已签名 APK，校验签名、对齐、包名与版本，然后创建 GitHub Release 并附带 `listen-reader-<version>.apk` 与 `SHA256SUMS`。

`versionName` 取 tag 去掉 `v`；`versionCode = major*1000000 + minor*1000 + patch`，所以 minor 与 patch 都必须小于 1000，且 tag 只能递增。三段数字不允许前导零（如 `v1.02.3` 会被拒绝），保证 versionCode 与 versionName 一一对应。

首次发版前，在仓库 Settings → Secrets and variables → Actions 配置四个 secrets：

- `RELEASE_KEYSTORE_BASE64`：release keystore 的 base64（`base64 -w0 release.jks`）
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

keystore 必须妥善备份且绝不能提交进仓库（`.gitignore` 已忽略 `*.jks`、`*.keystore`、`keystore.properties`）。丢失它就无法再发布可覆盖升级的同包名安装包。

本地构建已签名包时设置 `RELEASE_KEYSTORE`（keystore 路径）、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD` 后运行 `./gradlew :app:assembleRelease`；不设置签名变量时仍会产出未签名的 `app-release-unsigned.apk`。

## 检查更新

更新源是公开仓库 `CNife/listen-reader` 的 GitHub Release：只读取正式版（`/releases/latest`，排除 Draft 与 Pre-release），版本号按 `vX.Y.Z` 与 `versionCode` 同一套规则比较，仅当远端严格更高时提示。

- 自动检查默认开启，冷启动时若距上次**成功**检查已满 24 小时才请求；离线或限流失败静默忽略，不刷新冷却。
- 手动检查无视冷却，若该版本曾被「忽略」也会恢复资料库提示；失败只在设置页版本区展示原因。
- 「去更新」优先打开 Release 附件中的 `listen-reader-<version>.apk` 直链，找不到 APK 附件时回退到 Release 页面，由系统浏览器完成下载与安装。
- 最近一次检查到的远端版本会落盘，断网时也能看到已知更新；安装新版本后旧提示自动消失。
