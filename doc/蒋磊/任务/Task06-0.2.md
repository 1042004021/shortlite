# 任务 - Task06

## 1. 基本信息

| 字段 | 值 |
|------|-----|
| 任务ID | Task06 |
| 关联需求 | 真机排障（用户 2026-11-19 追加） |
| 创建时间 | 2026-11-19 |
| 负责人 | 蒋磊 |
| 预计工时 | 0.3 人天 |
| 优先级 | P0 |

## 2. 任务信息

### 2.1 任务名称

应用内运行日志

### 2.2 任务描述

真机上出现「文字能加载、缩略图和视频不加载」，无法直接接电脑抓 logcat。需要在 App 内提供运行日志：记录游客会话、列表/分类请求、播放权限与 HLS 载入、播放器错误码、下载关键步骤；支持查看、复制、分享、清空。

### 2.3 约束

- 不记录游客 token、签名播放地址、线路凭证；
- 完整 URL 只保留 scheme + host，查询参数中的 token/sign/authKey 等一律打码；
- 日志写盘失败不得影响主流程。

## 3. 技术方案

- `data/AppLog`：内存环形队列 500 条 + 文件 `shortlite/app.log`（512KB 轮转），同时输出到 logcat。
- 统一脱敏 `AppLog.sanitize()`：URL 截断到主机名，敏感参数替换为 `***`，Bearer 打码。
- 接入点：启动信息、线路发现、游客登录、列表/分类分页、播放权限、媒体请求头、HLS 载入、播放器状态与错误码、下载解析/分片/失败、Glide 图片加载失败。
- `ui/LogActivity`：1 秒自动刷新，复制到剪贴板、系统分享、清空。
- 入口：我的 → 运行日志。

## 9. 实现索引

| 类型 | 文件 | 说明 |
|------|------|------|
| 日志存储 | `data/AppLog.java` | 环形内存 + 文件轮转 + 脱敏 + logcat 镜像 |
| 日志页面 | `ui/LogActivity.java`、`res/layout/activity_log.xml` | 查看、复制、分享、清空、自动刷新 |
| 入口 | `ui/MineFragment.java` | 我的页新增「运行日志」设置项 |
| 埋点 | `Api.java`、`data/Prefetcher.java`、`ui/FeedFragment.java`、`ui/CategoryFragment.java`、`ui/VideoPageView.java`、`data/DownloadStore.java`、`data/HlsDownloader.java`、`ui/Ui.java` | 关键链路记录 |
| 注册 | `AndroidManifest.xml` | 注册 `LogActivity`；同时补齐此前缺失的 `PlayerActivity` |

验证：编译通过（BUILD SUCCESSFUL）。真机验证：刷几条视频后进入「我的 → 运行日志」，应能看到接口耗时、播放器状态与错误码。

## 10. 修改记录

| 时间 | 修改内容 | 修改原因 | 确认人 |
|------|----------|----------|--------|
| 2026-11-19 | 创建任务 | 真机无法抓 logcat，需要应用内日志 | 老大 |
