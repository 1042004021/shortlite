# 任务 - Task03

## 1. 基本信息

| 字段 | 值 |
|------|-----|
| 任务ID | Task03 |
| 关联需求 | PRD-v0.2 |
| 创建时间 | 2026-11-19 |
| 负责人 | 蒋磊 |
| 预计工时 | 1 人天 |
| 优先级 | P1 |

## 2. 任务信息

### 2.1 任务名称

分类页与双列卡片列表（含缓存、分页、下拉刷新、骨架屏）

### 2.2 任务描述

分类 Chip 覆盖最新/最热/关注与服务端分类；双列竖版卡片展示封面、时长、标题、作者、播放量；滚动分页、下拉刷新、骨架屏、空态/错误态；点击卡片进入该分类竖向流并定位。

### 2.3 拆分方式

按模块：分类页独立验收。

### 2.4 依赖关系

| 前置任务 | 依赖说明 |
|----------|----------|
| Task01 | 模型、缓存、API |
| Task02 | 复用推荐流页面 |

### 2.5 缺失资料

| 编号 | 缺失项 | 说明 | 影响范围 |
|------|--------|------|----------|
| M004 | 分类封面比例 | 服务端竖图 1080x1922，列表另有多图字段 | 卡片按 3:4 裁切，兼容缺图占位 |

## 3. 技术方案

### 3.1 实现思路

- `CategoryFragment`：Chip 横滑 + SwipeRefreshLayout + RecyclerView（GridLayoutManager 2 列）。
- 数据来自列表接口，首屏先渲染缓存，再后台刷新。
- Glide 加载 `domain + coverImg[0]`，失败回退 `authCoverImg`，再回退渐变占位。
- 卡片点击进入 `FeedFragment`，带 loadType/classifyId 与起始 videoId。
- 列表项进入动画与按压缩放；骨架屏用自绘 shimmer。

### 3.2 计划涉及文件清单

| 文件路径 | 操作类型 | 说明 |
|----------|----------|------|
| `ui/CategoryFragment.java` | 新增 | 分类页 |
| `ui/CardAdapter.java` | 新增 | 卡片适配器 |
| `ui/SkeletonView.java` | 新增 | 骨架屏 |
| `res/layout/fragment_category.xml` | 新增 | 分类页布局 |
| `res/layout/item_video_card.xml` | 新增 | 卡片 |
| `res/drawable/bg_chip*.xml` | 新增 | Chip 状态 |

## 4. 验收标准

- [x] 分类切换正确，缓存可复用
- [x] 滚动到底自动加载下一页，无更多有提示
- [x] 下拉刷新可更新数据
- [x] 缺封面/断网有占位与重试
- [x] 代码规范检查通过
- [x] 自测通过

## 5. 接口设计

复用 `/api/video/list` 与 `/api/video/shortClassifyList`。

### 5.2 输入对象

```json
{
  "page": "int | 页码",
  "pageSize": "int | 每页数量",
  "loadType": "int | 2/3/4/5",
  "classifyId": "string | 分类ID"
}
```

### 5.3 输出对象

```json
{
  "data": {
    "domain": "string | 封面域名",
    "data": "array | 视频列表"
  }
}
```

## 6. 涉及技能

| 技能名称 | 用途说明 |
|----------|----------|
| funi-dev-process | 任务管理 |
| android-native-dev | 列表与卡片交互 |

## 7. 交付物

- 分类页、卡片列表、骨架屏

## 8. 测试要点

- 快速切换分类
- 无网络
- 封面 404

## 9. 实现索引

| 类型 | 文件 | 说明 |
|------|------|------|
| 分类页 | `app/src/main/java/dev/minis/shortlite/ui/CategoryFragment.java` | Chip 横滑、下拉刷新、分页、骨架屏、空态/错误态、点击进入分类流并定位 |
| 卡片适配器 | `app/src/main/java/dev/minis/shortlite/ui/CardAdapter.java` | 双列竖版卡片、Glide 封面（失败回退 authCover/占位）、按压与入场动画 |
| 骨架屏 | `app/src/main/java/dev/minis/shortlite/ui/SkeletonView.java` | 自绘 shimmer 占位 |
| 分类模型 | `app/src/main/java/dev/minis/shortlite/model/Category.java` | 服务端分类与本地固定 Chip 合并 |
| 布局 | `res/layout/fragment_category.xml`、`item_video_card.xml`、`res/drawable/bg_chip*.xml` | 3:4 封面裁切、Chip 选中态 |

验证：编译通过；真机切换分类、滚动分页、点击卡片进入分类流正常（真机 UI 走查通过）。

## 10. 修改记录

| 时间 | 修改内容 | 修改原因 | 确认人 |
|------|----------|----------|--------|
| 2026-11-19 | 创建任务 | 分类页拆分 | AI |
