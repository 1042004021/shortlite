# 任务 - Task01

## 1. 基本信息

| 字段 | 值 |
|------|-----|
| 任务ID | Task01 |
| 关联需求 | PRD-v0.2 |
| 创建时间 | 2026-11-19 |
| 负责人 | 蒋磊 |
| 预计工时 | 1 人天 |
| 优先级 | P0 |

## 2. 任务信息

### 2.1 任务名称

工程基础设施与界面骨架（主题、依赖、底部导航、模型、缓存、API 扩展）

### 2.2 任务描述

升级 Gradle/AGP 与依赖，建立浅色主题和通用资源，搭建底部三 Tab 主界面骨架；新增视频/分类模型、缓存层、播放地址预取器和 `Api` 的只读扩展方法（列表解析、封面地址、下载用播放信息）。保持 `Api` 原有安全校验和签名逻辑不变。

### 2.3 拆分方式

按模块：基础设施先行，为后续播放、分类、下载任务提供公共能力。

### 2.4 依赖关系

| 前置任务 | 依赖说明 |
|----------|----------|
| 无 | - |

### 2.5 缺失资料

| 编号 | 缺失项 | 说明 | 影响范围 |
|------|--------|------|----------|
| M001 | 列表响应字段文档 | 已通过最小化只读探测确认真实字段（coverImg/domain/playTime 等），未获取全部分类与异常结构 | 模型解析采用候选字段兜底 |
| M002 | 写接口参数 | 点赞/收藏等未实测 | 本期不调用 |

## 3. 技术方案

### 3.1 实现思路

- AGP 8.7.3 + Gradle 8.14 + compileSdk 34；引入 appcompat、recyclerview、viewpager2、swiperefreshlayout、material、media3、glide。
- 主题改为浅色卡片风（`Theme.ShortLite`），全屏播放页用独立深色主题。
- `MainActivity` 只负责底部导航和页面切换，三个页面各自独立。
- `Api` 增加 `videosRaw` 结果解析辅助、`coverUrl`、`downloadInfo`（复用 can/watch 与签名），不改变原有方法语义。
- `CacheStore` 提供 JSON 文件缓存（内存 + 磁盘 + TTL），`Prefetcher` 提供播放地址预取。

### 3.2 计划涉及文件清单

| 文件路径 | 操作类型 | 说明 |
|----------|----------|------|
| `shortlite-source/build.gradle` | 修改 | AGP 版本 |
| `shortlite-source/app/build.gradle` | 修改 | SDK、依赖、Java 8 |
| `shortlite-source/gradle/wrapper/gradle-wrapper.properties` | 新增 | Gradle 8.14 |
| `shortlite-source/local.properties` | 新增 | SDK 路径（本机构建用） |
| `app/src/main/AndroidManifest.xml` | 修改 | 主题、权限、Activity |
| `app/src/main/java/.../MainActivity.java` | 修改 | 导航容器 |
| `app/src/main/java/.../Api.java` | 修改 | 只读扩展 |
| `app/src/main/java/.../model/VideoItem.java` | 新增 | 视频模型 |
| `app/src/main/java/.../model/Category.java` | 新增 | 分类模型 |
| `app/src/main/java/.../data/CacheStore.java` | 新增 | 缓存 |
| `app/src/main/java/.../data/Prefetcher.java` | 新增 | 预取 |
| `app/src/main/res/values/*` | 新增 | 颜色、样式、字符串 |
| `app/src/main/res/drawable/*` | 新增 | 卡片、Chip、渐变等 |

## 4. 验收标准

- [x] 工程可用 `gradle :app:assembleDebug` 构建成功
- [x] 底部三 Tab 可切换且状态保留
- [x] 缓存读写带 TTL，进程重启可复用
- [x] `Api` 原有登录、签名、HTTPS 校验逻辑不变
- [x] 代码规范检查通过
- [x] 自测通过

## 5. 接口设计

### 5.1 接口列表

| 接口名 | 方法 | 路径 | 说明 |
|--------|------|------|------|
| 分类列表 | GET | `/api/video/shortClassifyList` | 复用现有 |
| 视频列表 | GET | `/api/video/list` | 复用现有 |
| 观看校验 | GET | `/api/video/can/watch` | 复用现有 |
| 播放签名 | GET | `/api/v2/m3u8/play` | 复用现有 |

### 5.2 输入对象

```json
{
  "page": "int | 页码，从1开始",
  "loadType": "int | 2关注 3最新 4最热 5分类",
  "classifyId": "string | 分类ID，loadType=5时使用"
}
```

### 5.3 输出对象

```json
{
  "code": "int | 200成功",
  "data": {
    "domain": "string | 图片域名",
    "data": "array | 视频列表，含videoId/title/coverImg/nickName/playTime/fakeWatchNum/fakeLikes/commentNum/tagTitles"
  }
}
```

## 6. 涉及技能

| 技能名称 | 用途说明 |
|----------|----------|
| funi-dev-process | 任务与实现索引管理 |
| android-native-dev | Android 原生界面与 Material 规范参考 |

## 7. 交付物

- 可构建的 Android 工程
- 主题与公共资源
- 模型、缓存、预取基础类

## 8. 测试要点

- 冷启动进入首页不崩溃
- 断网时读取缓存不崩溃
- 切换 Tab 不重建播放器状态

## 9. 实现索引

| 类型 | 文件 | 说明 |
|------|------|------|
| 构建 | `shortlite-source/build.gradle`、`app/build.gradle`、`gradle/wrapper/gradle-wrapper.properties` | AGP 8.7.3 / Gradle 8.14 / compileSdk 34 / targetSdk 34；依赖 Media3 1.2.1、Glide 4.16.0 |
| 入口 | `app/src/main/java/dev/minis/shortlite/MainActivity.java` | 三 Tab 容器、`openFeed/closeFeed`、系统栏深浅切换、隐藏时暂停后台流 |
| 应用级 | `app/src/main/java/dev/minis/shortlite/App.java` | Api/缓存/预取/历史/信息流记忆/下载单例与 `io()` 线程池 |
| 协议 | `app/src/main/java/dev/minis/shortlite/Api.java` | 原协议未改：HTTPS、游客 token、签名播放地址、禁止重定向 |
| 缓存 | `app/src/main/java/dev/minis/shortlite/data/CacheStore.java` | 分类 24h、列表 10min、stale 兜底 |
| 模型 | `app/src/main/java/dev/minis/shortlite/model/VideoItem.java`、`model/Category.java` | 只按探测确认字段解析，缺失走兜底 |
| 主题 | `app/src/main/res/values/themes.xml`、`colors.xml`、`strings.xml`、`values-night/` | 浅色卡片风 + 深色播放主题 |
| 布局 | `res/layout/activity_main.xml`、`fragment_feed.xml`、`fragment_category.xml`、`fragment_mine.xml`、`item_video_page.xml`、`item_video_card.xml` | 底部导航、竖向流、双列卡片、我的页 |

验证：`gradle :app:assembleDebug` 通过（BUILD SUCCESSFUL）；`adb install` 在真机（Xiaomi 24129PN74C / Android 16）安装成功、启动无崩溃。

## 10. 修改记录

| 时间 | 修改内容 | 修改原因 | 确认人 |
|------|----------|----------|--------|
| 2026-11-19 | 创建任务 | 基础设施拆分 | AI |
