# 短视频轻量版源码（0.1 闪退修复版）

这是交付测试 APK 所用的 Java 源码，另整理为标准 Android Gradle 工程。
用户已反馈修复版可正常播放，但首次加载需等待数秒；此归档尚未进行加载速度优化。

## 文件
- `app/src/main/java/dev/minis/shortlite/MainActivity.java`：原生界面、频道分类、分页切换、系统 VideoView 播放器。
- `app/src/main/java/dev/minis/shortlite/Api.java`：线路发现、游客会话、列表与分类、响应解密、正常观看校验和播放签名。
- `app/src/main/AndroidManifest.xml`：独立包名，仅网络权限，禁止备份和明文网络。

## 构建
使用 JDK 17、Android SDK Platform 34、Gradle 8.2（Android Gradle Plugin 8.2.2）。
在 Android Studio 中打开本目录，安装所需 SDK 并同步工程；也可在配置好 Android SDK 后执行：

```sh
gradle :app:assembleDebug
```

输出：`app/build/outputs/apk/debug/app-debug.apk`。
本归档不含 Gradle Wrapper；命令行构建需要预先安装 Gradle。
标准 Gradle 工程布局已整理，但本环境未执行该 Gradle 构建；此前 APK 是用 javac + D8 + 二进制清单打包并签名，源码一致。
原闪退由自定义打包流程遗漏 `MainActivity$Work` 接口引起；标准 Gradle 构建会自动包含内部类，不要手工只挑选几个 class 文件。

## 注意
不包含签名私钥、密码、真实游客 token、本机会话或服务端视频数据。
自行构建使用新的 debug 签名，不能直接覆盖之前给出的测试 APK；可更改 applicationId 并存测试，或先卸载旧轻量版（会清除其本地游客会话）。
原始应用不受影响。资源和播放是否可用仍取决于上游服务及服务器返回的观看结果。

## 首次加载
目前流程会先请求列表和分类，再进行 can/watch 检查、首次播放密钥与时间同步、媒体来源配置及 HLS 载入。
后续优化可从并行化独立请求、预热播放会话、缓存分类和媒体配置着手；不要跳过正常观看校验。
