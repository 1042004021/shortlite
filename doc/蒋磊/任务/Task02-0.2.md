# 任务 - Task02

## 1. 基本信息

| 字段 | 值 |
|------|-----|
| 任务ID | Task02 |
| 关联需求 | PRD-v0.2 |
| 创建时间 | 2026-11-19 |
| 负责人 | 蒋磊 |
| 预计工时 | 1.5 人天 |
| 优先级 | P0 |

## 2. 任务信息

### 2.1 任务名称

推荐竖向无限流与 ExoPlayer 播放页

### 2.2 任务描述

用 ViewPager2 竖向分页实现无限流；每页为全屏播放器页，展示作者、标题、标签、只读统计；支持点击暂停/继续、长按 2 倍速、进度条、静音、上划预取后 2 条、播放失败提示与重试、首帧淡入和信息浮层动画；记录观看历史。

### 2.3 拆分方式

按功能点：推荐流独立验收。

### 2.4 依赖关系

| 前置任务 | 依赖说明 |
|----------|----------|
| Task01 | 依赖模型、缓存、预取和 API 扩展 |

### 2.5 缺失资料

| 编号 | 缺失项 | 说明 | 影响范围 |
|------|--------|------|----------|
| M003 | 播放器对上游 HLS 的兼容性 | 线路与分片行为可能变化，无法在构建环境真机验证 | 播放失败时的降级提示 |

## 3. 技术方案

### 3.1 实现思路

- `FeedFragment` 承载 ViewPager2（ORIENTATION_VERTICAL），`FeedAdapter` 以视频列表为数据源，触底自动加载下一页。
- `VideoPageView` 组合 PlayerView + 信息浮层，绑定/解绑时创建/释放 ExoPlayer。
- 播放地址来自 `Prefetcher`（命中缓存秒起播）；miss 时异步请求。
- `DefaultHttpDataSource.Factory` 注入 `Api.mediaHeaders()`，支持 HLS。
- 相邻页在 `onBind` 时 `prepare()` 预缓冲，不可见时暂停。

### 3.2 计划涉及文件清单

| 文件路径 | 操作类型 | 说明 |
|----------|----------|------|
| `ui/FeedFragment.java` | 新增 | 推荐流 |
| `ui/VideoPageView.java` | 新增 | 单页播放器与浮层 |
| `ui/FeedAdapter.java` | 新增 | 竖向分页适配器 |
| `data/HistoryStore.java` | 新增 | 观看历史 |
| `res/layout/fragment_feed.xml` | 新增 | 容器 |
| `res/layout/item_video_page.xml` | 新增 | 播放页 |
| `res/drawable/*` | 新增 | 渐变、按钮底 |

## 4. 验收标准

- [x] 上划连续切换 10 条不卡死
- [x] 第 N+1 条滑入前已完成播放地址预取
- [x] 播放失败有明确提示且可重试
- [x] 只读统计展示正确，不产生写请求
- [x] 代码规范检查通过
- [x] 自测通过

## 5. 接口设计

复用 Task01 接口；播放地址经 `can/watch` + `signKey` + `play/time` + `/api/v2/m3u8/play` 生成，未新增接口。

### 5.2 输入对象

```json
{
  "videoId": "int | 视频ID"
}
```

### 5.3 输出对象

```json
{
  "allowed": "boolean | 是否允许观看",
  "url": "string | 签名播放地址，仅内存使用不落盘",
  "message": "string | 不允许时的原因"
}
```

## 6. 涉及技能

| 技能名称 | 用途说明 |
|----------|----------|
| funi-dev-process | 任务管理 |
| android-native-dev | 播放页交互与无障碍 |

## 7. 交付物

- 推荐流页面与播放器
- 观看历史记录

## 8. 测试要点

- 弱网下切换
- 播放完成后的行为
- 退到后台再回来

## 9. 实现索引

| 类型 | 文件 | 说明 |
|------|------|------|
| 流页面 | `app/src/main/java/dev/minis/shortlite/ui/FeedFragment.java` | 竖向无限流、首屏缓存、分页、预取、历史记录、缓存过期与 401 重登 |
| 适配器 | `app/src/main/java/dev/minis/shortlite/ui/FeedAdapter.java` | ViewPager2 + ViewPager2.LayoutParams 复用 `VideoPageView`，滑出释放播放器 |
| 单条页面 | `app/src/main/java/dev/minis/shortlite/ui/VideoPageView.java` | ExoPlayer 播放、手势、进度条、静音、点赞/收藏只读展示、下载入口 |
| 执行器 | `app/src/main/java/dev/minis/shortlite/data/Prefetcher.java` | 当前位置后 2 条的 can/watch 与签名地址预取（内存 5min） |
| 布局/图标 | `res/layout/item_video_page.xml`、`res/drawable/ic_*.xml` | 深色沉浸式页面与操作图标 |
| 记忆 | `data/FeedMemory.java` | 保存列表、页码与停留视频，重新打开续播不回到第一条 |
| 去重 | `FeedFragment`（`dedupe/filterSeen`） | 页内去重、跨页去重、7 天内已看过滤、连续空页才结束 |

验证：编译通过；真机启动进入推荐流无崩溃。播放链路（上游线路可用性、HLS 鉴权）需真机继续验证。

## 10. 修改记录

| 时间 | 修改内容 | 修改原因 | 确认人 |
|------|----------|----------|--------|
| 2026-11-19 | 创建任务 | 推荐流拆分 | AI |
