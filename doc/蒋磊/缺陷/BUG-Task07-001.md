# BUG-Task07-001：来源配置漏解密导致播放 HTTP 400

- 关联任务：Task07-0.2，见 `9. 实现索引`。
- 状态：已修复，待用户真机播放验收。
- 现象：显式 HlsMediaSource 后仍报 `ERROR_CODE_IO_BAD_HTTP_STATUS`，播放入口返回 HTTP 400，正文为参数错误；媒体请求头不含 Referer。
- 根因：`Api.ensureReferers()` 直接解析 HTTP 返回的 `data`，而实际响应字段为 `code/msg/encData`；跳过解密后静默返回空来源配置。
- 修复：复用 `request(Session, path, params)` 的统一解密；配置业务失败或缺少 data 时显式抛错；日志只记录 Referer 是否存在。
- 对照证据：同一签名 URL 不带 Referer 返回 HTTP 400，带服务器配置的 Referer 返回 HTTP 200，响应为有效 M3U8。未修改签名算法或增加凭证。
- 验证范围：只读接口对照已通过；JDK 17 / Gradle 8.14 执行 `:app:assembleDebug` 成功；`adb install -r` 成功。手机首帧仍待用户验收；未启动或操作手机界面。
