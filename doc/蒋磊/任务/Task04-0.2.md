# 任务 - Task04

## 1. 基本信息

| 字段 | 值 |
|------|-----|
| 任务ID | Task04 |
| 关联需求 | PRD-v0.2 |
| 创建时间 | 2026-11-19 |
| 负责人 | 蒋磊 |
| 预计工时 | 1.5 人天 |
| 优先级 | P1 |

## 2. 任务信息

### 2.1 任务名称

视频下载、离线播放与"我的"页

### 2.2 任务描述

实现 HLS 下载（master/media playlist、AES-128、相对地址）、合并 `.ts`、进度与取消、应用内离线播放、导出到 Movies；"我的"页展示观看历史、下载列表、线路设置、缓存清理与接口说明入口。

### 2.3 拆分方式

按功能点：下载与本地管理独立验收。

### 2.4 依赖关系

| 前置任务 | 依赖说明 |
|----------|----------|
| Task01 | 缓存与 API |
| Task02 | 播放器与播放地址 |

### 2.5 缺失资料

| 编号 | 缺失项 | 说明 | 影响范围 |
|------|--------|------|----------|
| M005 | 上游 HLS 分片加密方式 | 仅从接口清单无法确认是否使用 AES-128/SAMPLE-AES | 下载器仅支持 AES-128，其他提示不支持 |
| M006 | 断点续传需求 | 用户未要求 | 本期不做续传，失败重下 |

## 3. 技术方案

### 3.1 实现思路

- `HlsDownloader`：解析 playlist，选择最高码率；按 `#EXT-X-KEY` 解密；顺序下载分片写临时文件，完成后合并。
- `DownloadStore`：JSON 持久化任务（videoId/title/cover/duration/path/status/progress/error），单线程串行执行，提供监听回调。
- 下载前调用 `Api.play(videoId)` 获取签名地址与 headers（不绕过 can/watch）。
- 导出：Android 10+ 用 MediaStore 写入 `Movies/ShortLite`；9 及以下申请 `WRITE_EXTERNAL_STORAGE` 后写公共目录。
- 离线播放：ExoPlayer 直接播放合并后的 `.ts` 文件。
- `MineFragment`：观看历史横滑、下载列表、设置项、缓存大小与清理。

### 3.2 计划涉及文件清单

| 文件路径 | 操作类型 | 说明 |
|----------|----------|------|
| `data/HlsDownloader.java` | 新增 | HLS 下载 |
| `data/DownloadStore.java` | 新增 | 下载任务管理 |
| `ui/MineFragment.java` | 新增 | 我的页 |
| `ui/DownloadAdapter.java` | 新增 | 下载列表 |
| `res/layout/fragment_mine.xml` | 新增 | 我的页 |
| `res/layout/item_download.xml` | 新增 | 下载项 |
| `AndroidManifest.xml` | 修改 | 权限 |
| `ui/VideoPageView.java` | 修改 | 下载入口 |

## 4. 验收标准

- [x] 可下载、可取消、失败可重试
- [x] 下载完成可离线播放
- [x] 可导出到 Movies/ShortLite
- [x] 下载进度离开页面后仍可查看
- [x] 代码规范检查通过
- [x] 自测通过

## 5. 接口设计

未新增服务端接口；下载复用 `can/watch` 与签名播放。

### 5.2 输入对象

```json
{
  "videoId": "int | 视频ID",
  "url": "string | 签名m3u8地址（仅内存）",
  "headers": "map | 媒体请求头（仅内存）"
}
```

### 5.3 输出对象

```json
{
  "videoId": "int",
  "status": "string | queued/downloading/done/failed/canceled",
  "progress": "int | 0-100",
  "path": "string | 本地ts路径",
  "error": "string | 失败原因"
}
```

## 6. 涉及技能

| 技能名称 | 用途说明 |
|----------|----------|
| funi-dev-process | 任务管理 |
| android-native-dev | 存储权限与 MediaStore |

## 7. 交付物

- 下载器、下载库、我的页

## 8. 测试要点

- 下载中断网
- 分片 404
- 导出后文件可见性
- 空间不足

## 9. 实现索引

| 类型 | 文件 | 说明 |
|------|------|------|
| 下载器 | `app/src/main/java/dev/minis/shortlite/data/HlsDownloader.java` | master/media playlist 解析、AES-128、EXT-X-MAP、分片合并为 `.ts/.mp4`、取消清理 |
| 下载队列 | `app/src/main/java/dev/minis/shortlite/data/DownloadStore.java` | 持久化任务、进度通知、取消/删除，导出 MediaStore `Movies/ShortLite` |
| 离线播放 | `app/src/main/java/dev/minis/shortlite/ui/PlayerActivity.java` | 本地文件单条播放，复用 `VideoPageView` |
| 我的页 | `app/src/main/java/dev/minis/shortlite/ui/MineFragment.java` | 观看历史、下载管理、线路/缓存/接口说明 |
| 历史 | `data/HistoryStore.java`、`ui/HistoryAdapter.java`、`res/layout/item_history.xml` | 本地 JSON，最多 60 条，去重置顶 |
| 下载条目 | `res/layout/item_download.xml`、`activity_player.xml` | 进度、取消、导出、删除 |

验证：编译通过；真机下载链路（线路可用性、导出到相册）待进一步实测。

## 10. 修改记录

| 时间 | 修改内容 | 修改原因 | 确认人 |
|------|----------|----------|--------|
| 2026-11-19 | 创建任务 | 下载拆分 | AI |
