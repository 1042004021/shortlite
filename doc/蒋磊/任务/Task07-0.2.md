# 任务 - Task07

## 1. 基本信息

| 字段 | 值 |
|------|-----|
| 任务ID | Task07 |
| 关联需求 | 真机日志诊断（11-19 16:36–17:02） |
| 创建时间 | 2026-11-19 |
| 负责人 | 蒋磊 |
| 预估工时 | 0.5 人天 |
| 优先级 | P0 |

## 2. 任务信息

### 2.1 任务名称

HLS 媒体源修正与并发/会话优化

### 2.2 问题来源

真机日志出现 `ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED`，堆栈为 `ProgressiveMediaPeriod` / `BundledExtractorsAdapter`；同时首次播放等待约 6 秒、非激活页提前 prepare、会话阶段多次 HTTP 400、图片请求头重复获取。

### 2.3 约束

- 不改动签名地址与其 query，不追加 `.m3u8`；
- 不删除 can/watch 校验，不伪造允许结果；
- 日志不得输出完整签名地址、token、signKey、播放清单或密钥。

## 3. 技术方案

### 2.5 缺失资料

无。截图、设备持久日志、现有源码及只读接口对照可用于定位；手机首帧由用户验收。

### 5.2 输入对象

不适用：不修改外部接口契约，来源配置复用已有无参数 GET。

### 5.3 输出对象

不适用：不修改外部接口契约，复用 `request(Session, path, params)` 现有 `encData` 解密流程。

| 问题 | 处理 |
|------|------|
| P0 播放入口被当普通文件 | 显式 `HlsMediaSource` + `MimeTypes.APPLICATION_M3U8`，复用同一个 `DefaultHttpDataSource.Factory`（保留请求头与超时配置） |
| P1 首次解析约 6 秒 | `Api` 网络请求不再持方法级 `synchronized`：改为会话快照后在锁外 I/O；播放密钥与来源配置各自单飞（single-flight） |
| P1 非激活页 prepare | `bind` 仅在激活时解析；`setActive(true)` 时才补解析；异步回调校验 `item` 与 `active` |
| P1 会话 400 与并发登录 | `App.ensureSession` 单飞：同一时刻只有一个登录请求，其余等待同一结果；HTTP 非成功时读取有限错误正文并脱敏 |
| P2 图片 Referer 重复获取 | `CoverLoader` 缓存请求头；`Api` 对 referer 做单飞与缓存，日志区分网络获取 |
| P2 签名地址过期 | 缓存命中播放失败时，仅作废并重新签名一次；失败后再展示错误并做一次媒体诊断 |
| 诊断 | 播放失败时读取一次 HTTP 状态、Content-Type、响应开头（截断脱敏），判断是否为 M3U8 |

## 9. 实现索引

| 类型 | 文件 | 说明 |
|------|------|------|
| HLS 媒体源 | `ui/VideoPageView.java` | `HlsMediaSource.Factory`、激活判定、单次重签、媒体诊断 |
| 接口并发 | `Api.java` | `Session` 快照、`ensurePlayKey` / `ensureReferers` 单飞、错误正文脱敏 |
| 会话单飞 | `App.java` | `ensureSession` 合并并发调用 |
| 预取优先 | `data/Prefetcher.java` | 当前页 `requestNow` 独立通道、`invalidate` 作废缓存 |
| 封面请求头 | `data/CoverLoader.java` | 请求头缓存，避免每张图重复获取 |

验证：`assembleDebug` 通过；真机需确认日志出现 `媒体源=HlsMediaSource` 且不再有 `ProgressiveMediaPeriod` 堆栈。

#### 关联缺陷 BUG-Task07-001：来源配置未解密

- `Api.ensureReferers()` 改为 `request(session, "/api/m3u8/player/referer", null)`，不再直接解析 HTTP 原始密文响应。
- 响应业务失败或缺少 data 时显式报错，不再静默返回空请求头；日志只记录两套 Referer 是否存在，不输出值。
- 只读对照：同一会话、同一视频、同一签名地址，不带 Referer 返回 HTTP 400；带配置接口解密后的 Referer 返回 HTTP 200，内容以 `#EXTM3U` 开头。
- 手机实际首帧仍待用户验证，不把接口成功等同于播放验收。

## 10. 修改记录

| 时间 | 修改内容 | 修改原因 | 确认人 |
|------|----------|----------|--------|
| 2026-11-19 | 创建并实现 | 按真机日志诊断修复播放与并发问题 | 老大 |
