<div align="center">

# 轻境 · Lightness AI

**四季衣橱 × AI 穿搭顾问 × RTV 真人试穿**

从已有衣橱选一套搭配，用 AI 找到适合今天的穿法，再用同一段动作对比两件已训练的服装。

[启动轻境](#start) · [RTV 部署与录制](rtv/README.md) · [国赛版更新](docs/national-release.md)

![Vue](https://img.shields.io/badge/Vue-3.5-42b883?logo=vue.js&logoColor=white)
![Vite](https://img.shields.io/badge/Vite-6-646CFF?logo=vite&logoColor=white)
![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178C6?logo=typescript&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?logo=springboot&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white)

[主要功能](#-主要功能) · [界面预览](#-界面预览) · [快速开始](#-快速开始) · [技术栈](#-技术栈) · [主要接口](#-主要接口) · [设计文档](docs/design.md)

</div>

![数字衣橱](docs/screenshots/wardrobe.jpg)

## 先选一条使用路线

| 想做的事 | 从哪里开始 | 需要启动 |
| --- | --- | --- |
| 整理单品、获取推荐、记录穿着 | `/` 数字衣橱、`/assistant` 穿搭顾问 | Vue 前端、Spring Boot、MySQL |
| 用衣橱照片组合一整套 | `/mirror` 搭配工作台 | 同上，无需显卡或摄像头 |
| 用已有模型试穿、录制对照视频 | `/try-on` 真人试穿 | 同一台电脑上的 Vue 前端和 RTV 推理服务 |
| 把自训模型关联到个人衣橱 | 衣橱上衣或外套卡片的「RTV」按钮 | 上述四项服务，登录后操作 |

**衣橱照片和试穿模型各有用途。** 普通照片可直接用于造型板。RTV 按具体衣物训练，镜头里呈现的是选中的模型对应的服装。未关联模型的单品可以查看其他已训练款，但不会因此记为这件单品的试穿。

### 本次更新

- **今日推荐** 按所选城市、场合、天气、个人风格和最近穿着记录，从完整衣橱挑选搭配。首页加载不调用付费模型。历史套装单独展示在「最近保存」。
- **局部换装** 在今日推荐或 AI 推荐卡点击「局部换装」，锁住想保留的单品，再输入偏好。顾问只从其余品类的真实备选里选，每次调整作为一条新回复保存。
- **试穿后选款** 在双款成片下方选左侧或右侧，核对衣橱单品后再决定保存或记录穿着。实时试穿和单款成片也有相同入口。独立样衣支持手动选择自己的相似款。
- 试穿页支持同帧原片对照、8 秒原片录制、视频逐帧合成和双款同屏导出。模型独立下载，首页无需加载推理依赖。
- 穿搭顾问通过 Spring AI 接入 DeepSeek，支持流式输出、停止生成和本地搭配策略。工作台可按单品 ID 还原跨页收藏的套装。
- 社区对他人的造型提供只读预览。看板将查看整套、试穿关联款和保存套装分开统计。

[国赛版说明](docs/national-release.md)记录了接口变化和升级步骤。以往的前端体积与加载记录见[历史优化说明](docs/optimization.md)。当前版本尚未在目标 RTX 4060 电脑上实测。

## ✨ 主要功能

**衣橱（`/`）**

| 功能 | 说明 |
| --- | --- |
| 单品建档 | 名称、品类（7 类）、子类、颜色名 + 色值、材质、品牌、价格、购入日期、适穿季节、风格标签、图片 |
| 检索筛选 | 关键词（防抖）、品类筛选、仅看收藏、四种排序、分页 |
| 穿着记录 | 一键「今天穿了」→ 穿着次数 +1、最近穿着日期更新，并写入 `wear_log` 流水 |
| 整套穿着 | 「保存套装」只收藏。「今天就穿这套」保存或复用相同组合，写一条套装穿着流水，当天已穿过的单品不会重复累加 |
| 图片上传 | 本地图片上传后端（≤5MB，PNG/JPG/WEBP/GIF），按月份归档、UUID 命名 |
| 旋转衣橱画廊 | 纯 CSS 3D coverflow，自动轮播、悬停暂停、点两侧卡片切换 |

**搭配工作台（`/mirror`）**

| 功能 | 说明 |
| --- | --- |
| 2D 造型板 | 单品渲染为「平铺卡」，按上装 / 下装 / 外套 / 鞋履 / 包袋 / 配饰分区落格，网格布局零重叠 |
| 版面标注 | `LOOK 01` 刊头、场合与件数、Pantone 式配色条、衬线体搭配 caption |
| 配色评分 | 本地规则算色相跨度 / 明度跨度 / 品类完整度，输出 0–100 分 + 一句可读结论 |
| 保存套装 | 存进「我的套装」，后端校验只能引用本人衣橱的单品 |
| AI 联动 | 推荐卡和本人的社区套装可以进入工作台。工作台按 ID 读取自己衣橱的单品。 |
| 上传自己的单品 | 上传后作为一张平铺卡落到画板上 |

**RTV 真人试穿（`/try-on`）**

| 模式 | 操作 | 结果 |
| --- | --- | --- |
| 实时相机 | 选择已就绪款式，开启相机，拖动分界线 | 对照同一帧原片和试穿结果，可保存 PNG |
| 视频成片 | 从相机录制 8 秒原片，或选择不超过 60 秒、250 MB 的本机视频 | 可单独下载相机原片，再生成单款、原片对照或双款同屏的静音 MP4 |
| 关联自有款 | 在衣橱选择上衣或外套，选中为它训练的模型 | 当前浏览器按账号和单品记住映射，保留原有封面 |

相机和视频只发送到同机 `127.0.0.1:8788` 的推理服务。双款视频按顺序加载模型，按同一帧号合成。未识别到人体的帧保留原片，结果页列出每款有效帧数。展示时请分别标明实时画面和导出成片。

**AI 穿搭顾问（`/assistant`）**

| 功能 | 说明 |
| --- | --- |
| 流式对话 | SSE 逐字输出，支持停止生成、失败重试、会话重命名、历史回放 |
| 工具调用 | 按需查天气、检索衣橱、读取统计、生成推荐，默认最多 3 轮 |
| 结构化推荐 | 工具调用返回真实单品 ID、理由和可选的契合度，前端直接渲染成卡片 |
| 局部换装 | 先锁定想保留的衣物，再调整上衣、裤装等。候选不足时提示缺少的品类。在线结果越界时改用相同锁定条件下的本地排序 |
| 轻量 RAG | 12 条穿搭知识存表，中文二元组 + 标签检索，管理端改完即时热刷新 |
| 本地搭配策略 | 未配置模型凭据时使用本地规则。在线通道尚未输出正文便遇到可处理的错误时，可提示后回退到本地策略。 |

**灵感社区（`/community`）**

发帖（可关联套装）、信息流、点赞（唯一键去重）、评论、他人造型只读预览、Canvas 分享卡片。

**数据看板（`/stats`）**

| 功能 | 说明 |
| --- | --- |
| 10 项核心指标 | 衣橱资产 / 使用互动 / 推荐效果三组拆分展示 |
| 五类图表 | 品类分布、风格标签 Top 8、热门单品、分类价值、14 天活跃趋势（ECharts） |
| 单次穿着成本 | 平均值、最划算单品、最该处理单品，以及前 8 名条形排行 |
| 365 天热力图 | 53 列 × 7 行，浓度跟随季节配色，悬停看当天次数 |

**个人中心（`/profile`）与 管理后台（`/admin`）**

个人资料（昵称、头像、身高体重、体型、风格偏好）会直接进入 AI 推荐上下文；
管理后台用于维护 AI 知识库与查看平台数据，**仅管理员账号可见**。

**视觉系统**

四季光场：春·新绿 / 夏·海盐 / 秋·杏黄 / 冬·夜雪四套色盘，30 秒自动轮播；
纯 CSS 液态玻璃材质与季节粒子背景，零图片依赖。页面区块在滚动时淡入显现。

## 🖼 界面预览

| 数字衣橱 | 搭配工作台（平铺造型板） |
| --- | --- |
| ![数字衣橱](docs/screenshots/wardrobe.jpg) | ![搭配工作台](docs/screenshots/mirror.jpg) |

| AI 穿搭顾问（流式 + 结构化推荐） | 灵感社区 |
| --- | --- |
| ![AI 顾问](docs/screenshots/assistant-streaming.jpg) | ![灵感社区](docs/screenshots/community.jpg) |

| 数据看板 | 管理后台 |
| --- | --- |
| ![数据看板](docs/screenshots/dashboard.jpg) | ![管理后台](docs/screenshots/admin.jpg) |

| 单次穿着成本 + 365 天热力图 | 个人中心 |
| --- | --- |
| ![热力图](docs/screenshots/dashboard-heatmap.jpg) | ![个人中心](docs/screenshots/profile.jpg) |

| 窄屏（390px） | 接口文档（Swagger UI） |
| --- | --- |
| ![窄屏](docs/screenshots/responsive-390.jpg) | ![Swagger](docs/screenshots/swagger.jpg) |

更多截图见 [`docs/screenshots/`](docs/screenshots/)。这些截图展示衣橱和工作台等已有页面，RTV 的操作步骤见[录制指南](rtv/README.md)。

<a id="start"></a>

## 🚀 快速开始

首次下载可在终端执行以下命令。已有仓库的开发者请先保存本地改动，再按[升级步骤](docs/national-release.md)更新。

```bash
git clone https://github.com/xiang500/qingjing.git
cd qingjing
```

建议使用 JDK 17、MySQL 8、Node.js 22.12 或更新的 LTS 版本和 Yarn 1.22。后端带有 Maven Wrapper。只想体验 RTV 预训练款时，可直接做第 3 步，再看 [RTV 部署](#rtv-setup)。

### 1. 仅为全新演示库初始化数据

> [!WARNING]
> 已有轻境数据时跳过此步。`schema.sql` 会删除并重建表，`seed.sql` 会清空业务记录。请确认连接的是空的演示库。

在项目根目录启动 MySQL 客户端。下列 `SOURCE` 命令在 MySQL 提示符下执行，可在 Windows 和 Linux 上使用。

```bash
mysql -u root -p --default-character-set=utf8mb4
```

```sql
CREATE DATABASE chuaizhibeidatabase DEFAULT CHARACTER SET utf8mb4;
USE chuaizhibeidatabase;
SOURCE newbackend/db/schema.sql
SOURCE newbackend/db/seed.sql
```

如果提示数据库已存在，请停止导入并确认目标库。建表脚本创建 11 张表，演示脚本写入账号、衣橱、套装、社区分享与穿着记录。`frontend/public/items` 和 `frontend/public/looks` 中的演示图片版权归原作者所有，公开展示前请核对素材授权。

### 2. 启动后端（8080）

在本地运行环境中设置 `SPRING_DATASOURCE_USERNAME` 和 `SPRING_DATASOURCE_PASSWORD`，与实际 MySQL 账号匹配。使用其他数据库地址时一并设置 `SPRING_DATASOURCE_URL`。可选配置见下方配置表。

在项目根目录新开终端。Windows PowerShell 使用以下命令。

```powershell
Set-Location newbackend
.\mvnw.cmd spring-boot:run
```

Linux 或 macOS 可运行 `cd newbackend && sh mvnw spring-boot:run`。

- [健康检查](http://localhost:8080/api/health)
- [接口文档](http://localhost:8080/swagger-ui.html)

### 3. 启动前端（5173）

从项目根目录另开终端。

```bash
cd frontend
yarn install --frozen-lockfile
yarn dev --host localhost --port 5173 --strictPort
```

打开[数字衣橱](http://localhost:5173/)。Vite 将 `/api` 和 `/uploads` 代理到 `127.0.0.1:8080`。试穿页面通过独立的本机端口连接 RTV。

### 4. 演示账号

| 账号 | 密码 | 角色 | 说明 |
| --- | --- | --- | --- |
| `demo` | `123456` | **管理员** | 可看到并进入「管理后台」 |
| `lin` / `xiaoyu` / `amu` | `123456` | 普通用户 | 看不到管理后台入口，直接访问 `/admin` 会被拦回首页 |

以上账号仅供本机演示。已有数据库请使用自己的登录账号。

<a id="rtv-setup"></a>

### 5. 启动 RTV 并录制第一条视频

**使用 NVIDIA 电脑时再做这一步。** [完整部署指南](rtv/README.md)列出了 WSL2、Ubuntu、驱动、FFmpeg 和 EGL 的准备步骤。首次安装需要联网，建议预留至少 25 GB 磁盘空间。RTX 4060 为目标设备，实时帧率、显存与兼容性以实机为准。

完成指南中的系统依赖准备后，在项目根目录新开 PowerShell。下例使用 Ubuntu 24.04，发行版名称请按实际情况替换。

```powershell
# 首次安装
.\rtv\rtv.ps1 -Action setup -Distro Ubuntu-24.04
# 每次使用时启动，保持窗口打开
.\rtv\rtv.ps1 -Action start -Distro Ubuntu-24.04
```

原生 Ubuntu 可在 `rtv` 目录依次运行 `bash setup.sh` 和 `bash start.sh`。默认下载长款外套、汉服和雪山印花黑 T 的生成器，合计约 2.21 GB，另需共用人体模型和运行依赖。全部八款见[衣物清单](rtv/garments.json)。

1. 进入[真人试穿](http://localhost:5173/try-on)，确认页面显示显卡及已就绪的款式。
2. 选择雪山印花黑 T，点「开启相机」。拖动滑块观察同一帧的肩线与衣服图案。
3. 全身入镜，点「录 8 秒原片」，缓慢转身再回正。录完后在「视频成片」中点「下载原片」保留素材。原片只暂存在当前页面，下载位置由浏览器决定。也可直接选择本机视频。
4. 选择「双款同屏」，分别选长款外套与汉服，点「生成试穿视频」。查看有效帧数，离开页面前下载 MP4。

导出最高 30 帧/秒，成片播放速度不能代表实时推理速度。试穿用于展示衣物外观，无法测量实际尺码或松紧。

### 开发命令

在 `frontend` 目录可按需运行 `yarn test`、`yarn type-check`、`yarn build` 和 `yarn preview`。后端测试请使用独立测试库。运行步骤与验证范围见[国赛版说明](docs/national-release.md)。

## ⚙️ 配置

后端配置位于 `newbackend/src/main/resources/application.properties`：

| 配置项 / 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DEEPSEEK_API_KEY` | 空 | 配置后切换到真实模型；留空走本地策略引擎 |
| `DEEPSEEK_BASE_URL` | `https://api.deepseek.com` | DeepSeek 兼容的服务根地址，需支持流式输出和工具调用 |
| `DEEPSEEK_MODEL` | `deepseek-flash` | 模型名 |
| `QINGJING_JWT_SECRET` | 开发默认值 | 生产部署请替换 |
| `QINGJING_LOCAL_DEMO_ENABLED` | `false` | 仅供独立本机演示环境按需启用，正常演示可直接登录 |
| `SPRING_DATASOURCE_URL` | 本机 3306 的 `chuaizhibeidatabase` 库 | JDBC 连接地址 |
| `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | 见本机开发配置 | 在环境变量中覆盖 |
| `VITE_API_TARGET` | `http://127.0.0.1:8080` | 前端开发时使用的业务后端地址 |
| `QJ_RTV_HOME` | `~/.local/share/qingjing-rtv` | Linux 下的模型、推理环境和任务目录 |
| `spring.servlet.multipart.max-file-size` | `5MB` | 图片上传上限 |

> 模型凭据、数据库密码和 JWT 密钥请通过本机环境提供。正式部署前替换开发配置，不要提交个人配置、权重或拍摄素材。

## 🏗 技术栈

| 层 | 选型 |
| --- | --- |
| 前端框架 | Vue 3.5（`<script setup>`）+ TypeScript strict + Pinia + Vue Router（全路由懒加载） |
| 构建与样式 | Vite 6 + Tailwind CSS 4 + 自定义 CSS 设计令牌（四季色盘 / 间距圆角标度） |
| UI 与图表 | Element Plus 2.14（自动按需引入）+ ECharts 6（按需注册，独立分包） |
| 交互增强 | 自研 `v-reveal` 滚动显现指令（原生 IntersectionObserver） |
| 通信 | Axios；流式对话 `fetch + ReadableStream` 自行解析 SSE |
| 后端 | Spring Boot 4.1.2 + Java 17 + MyBatis-Plus 3.5（boot4 starter） |
| 数据库 | MySQL 8（utf8mb4 / InnoDB，11 张表） |
| AI 接入 | Spring AI 2.0.2 `ChatClient` 对接 DeepSeek 兼容流式接口，保留本地规则引擎 |
| 真人试穿 | Python、PyTorch、CUDA、RTV、aiohttp 和 FFmpeg，通过本机 WebSocket 交互 |
| 并发 | SSE 生成任务跑在独立线程池，不占 Tomcat 线程 |
| 鉴权 | JWT（jjwt 0.12，含 `role` claim）+ BCrypt |
| 接口文档 | springdoc-openapi 3.2（Swagger UI） |

## 🧠 AI 是怎么工作的

```
用户提问
  │
  ├─ RAG：中文二元组 + 标签命中 → Top-3 穿搭知识片段
  ├─ 上下文：人设规则 + 用户档案（身高/体重/体型/风格）+ 衣橱概况
  ▼
Spring AI 远程模型或本地规则引擎
  │  delta 文本  → SSE「delta」（前端打字机）
  │  tool_calls → 执行工具 → 结果回填 → 继续生成（最多 3 轮）
  │
  ├─ get_weather(city)      实时天气（Open-Meteo），失败回退季节气候值
  ├─ search_wardrobe(...)   真实单品，按穿着次数升序（优先唤醒久未穿的单品）
  ├─ wardrobe_stats()       件数 / 收藏 / 未穿 / 总值 / 品类分布
  └─ recommend_outfit(...)  结构化推荐：单品 ID + 契合度 + 理由
  ▼
保存推荐和消息 → SSE「recommendation」→ 推荐卡 → 记录 VIEW / TRY_ON / SAVE → 看板
```

无 API Key 时，普通对话由 `OfflineReplyClient` 接管，局部换装由 `WardrobePlan` 按同类候选排序。查看完整造型记为 `VIEW`，关联单品获得有效试穿结果记为 `TRY_ON`，保存原推荐整套成功记为 `SAVE`。查看不计入采纳，同一推荐的多次试穿和保存只计一次总采纳。首页本地选配不创建 AI 对话或推荐曝光记录。

## 🔐 角色与权限

| 能力 | 管理员 `ADMIN` | 普通用户 `USER` | 未登录 |
| --- | --- | --- | --- |
| 衣橱 / 工作台 / 社区 / 看板 / 个人中心 | ✅ | ✅ | 空态引导，写操作会提示先登录 |
| AI 对话 | ✅ | ✅ | 提示先登录 |
| RTV 本机已训练款 | 可用 | 可用 | 可试穿，关联个人衣物需要登录 |
| 管理后台 `/admin` 与 `/api/admin/**` | ✅ | ❌（`40300 仅管理员可访问`） | ❌ |

角色随 JWT 的 `role` claim 下发，前端按角色渲染导航与路由守卫，后端在管理端接口入口再次校验。

## 📡 主要接口

统一响应 `{"code":0,"msg":"ok","data":...}`；错误码 `40000` 参数、`40300` 无权限、`40400` 不存在、`50000` 服务异常。
除登录、注册、健康检查和分类字典外，业务接口默认需要 `Authorization: Bearer <token>`。

RTV 使用独立的本机服务。浏览器通过 `GET /v1/catalog` 读取款式与设备状态，通过 `WebSocket /v1/try-on` 传输帧和视频。这两条路径仅服务于本机轻境页面，无需向其发送业务登录凭据。

<details>
<summary><b>衣橱 / 套装 / 看板 / 社区 / 上传</b></summary>

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/health` | 服务与数据库健康检查 |
| GET | `/api/meta/categories` | 分类字典 |
| GET | `/api/clothing` | 分页检索：`category`、`keyword`、`favorite`、`season`、`sort`、`page`、`size` |
| GET | `/api/clothing/stats` | 衣橱统计 |
| GET | `/api/clothing/by-ids?ids=1,2` | 按顺序读取本人衣物，单次最多 24 个 ID |
| POST / PUT / DELETE | `/api/clothing[/{id}]` | 单品增删改（逻辑删除） |
| PATCH | `/api/clothing/{id}/favorite` | 收藏切换 |
| POST | `/api/clothing/{id}/wear` | 记一次穿着（同时写 `wear_log`） |
| GET | `/api/outfit` | 套装列表 |
| POST | `/api/outfit` | 保存套装（校验只能引用本人单品） |
| POST | `/api/outfit/wear` | 保存或复用套装，在同一事务中更新穿着次数、日期和整套流水 |
| GET | `/api/recommendations/today?city=上海&occasion=校园` | 当天的天气来源、完整搭配或缺少的品类 |
| DELETE | `/api/outfit/{id}` | 删除自己的套装 |
| GET | `/api/dashboard` | 看板：概览 / 品类 / 标签 / 热门 / 价值 / 趋势 / CPW / 热力图 |
| POST | `/api/recommendations/{id}/adopt` | 记录 VIEW、TRY_ON 或 SAVE，试穿需要传入 clothingId |
| GET | `/api/community/posts` | 社区信息流 |
| POST | `/api/community/posts` | 发布分享（可关联套装） |
| POST | `/api/community/posts/{id}/like` | 点赞 / 取消 |
| DELETE | `/api/community/posts/{id}` | 删除自己的帖子 |
| GET / POST | `/api/community/posts/{id}/comments` | 评论列表 / 发表评论 |
| DELETE | `/api/community/comments/{id}` | 删除自己的评论 |
| POST | `/api/upload` | 图片上传（multipart，≤5MB） |
| GET | `/api/knowledge` | 启用的知识片段（用户端只读） |

</details>

<details>
<summary><b>AI 对话与鉴权</b></summary>

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/auth/login` | 登录，返回 JWT + 用户资料（含 `role`） |
| POST | `/api/auth/register` | 注册并登录（默认普通用户） |
| GET | `/api/auth/me` | 当前用户资料 |
| PUT | `/api/auth/profile` | 更新个人资料 |
| POST | `/api/ai/chat/stream` | 流式对话（SSE），可选 `adjustment` 参数用于局部换装 |
| DELETE | `/api/ai/requests/{requestId}` | 停止本人正在生成的指定请求 |
| GET | `/api/ai/status` | 当前通道、工具清单、知识库规模 |
| GET | `/api/ai/sessions` | 最近会话 |
| GET | `/api/ai/sessions/{id}/messages` | 会话历史（含推荐 JSON 回放） |
| PATCH / DELETE | `/api/ai/sessions/{id}` | 重命名 / 删除会话 |

</details>

<details>
<summary><b>管理端（仅管理员）</b></summary>

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/admin/overview` | 全局数据概览 |
| GET | `/api/admin/users` | 注册用户列表（含角色） |
| GET / POST | `/api/admin/knowledge` | 知识库片段列表 / 新增 |
| PUT / DELETE | `/api/admin/knowledge/{id}` | 修改 / 删除知识片段（写后 RAG 索引热刷新） |

</details>

### SSE 事件协议

`POST /api/ai/chat/stream`，`Content-Type: text/event-stream`

| 事件 | 负载 | 用途 |
| --- | --- | --- |
| `meta` | `{sessionId, provider, tools, knowledgeChunks}` | 会话建立、通道信息 |
| `status` | `{phase, text}` | 思考过程：理解需求 / 查天气 / 翻衣橱 |
| `delta` | `{text}` | 正文增量，前端逐字追加 |
| `recommendation` | `{recommendation: {recommendationId, name, occasion, score, reason, items}}` | 结构化搭配，驱动推荐卡 |
| `done` | `{sessionId, messageId, tools}` | 结束，附落库消息 ID 与工具轨迹 |
| `error` | `{message}` | 友好错误提示 |

连接中断且已有正文时，服务端会尝试保存部分回复并标注「本次生成被中断」。

## 📁 项目结构

```
qingjing/
├─ newbackend/                        # 后端（Spring Boot 4.1.2 / Java 17）
│  ├─ src/main/java/com/czit/
│  │  ├─ ai/                          # Agent 编排、模型通道、RAG
│  │  ├─ auth/                        # JwtService / JwtAuthFilter / AuthController
│  │  ├─ controller/                  # 各业务 HTTP 入口
│  │  ├─ service/ + impl/             # 业务接口与实现分层
│  │  ├─ config/                      # MyBatis-Plus / Jackson / OpenAPI / SSE 线程池
│  │  ├─ common/                      # Result 统一响应体、异常、UserContext（含角色）
│  │  └─ dto / entity / mapper / vo/
│  ├─ src/main/resources/
│  │  ├─ application.properties
│  │  └─ ai/outfit-knowledge.json     # 12 条穿搭知识（首次启动写入表）
│  └─ db/                             # schema.sql（11 表）+ seed.sql（演示数据）
├─ frontend/                          # 前端（Vue 3.5 / Vite 6 / TS strict）
│  ├─ src/api/                        # http / ai（SSE）/ auth / community / dashboard / admin / outfit / upload
│  ├─ src/stores/                     # wardrobe / assistant / auth / community / theme
│  ├─ src/theme/seasons.ts            # 四季元数据：文案、色卡、节气、明暗
│  ├─ src/directives/reveal.ts        # v-reveal 滚动显现指令
│  ├─ src/components/                 # 衣橱组件、RotatingGallery、SeasonBackdrop、styling/、ai/、community/
│  ├─ src/views/                      # 八个页面，RtvView.vue 为真人试穿入口
│  ├─ src/rtv/                        # 试穿工作区、相机、成片传输与单品关联
│  ├─ src/utils/                      # shareCard / palette / image
│  ├─ src/style.css                   # 设计令牌 + 液态玻璃 + 布局标度
│  └─ public/                         # clothing（插画）/ catalog（裁边）/ items（实拍单品）/ looks（整身穿搭）
├─ rtv/                               # 单独部署在推理电脑
│  ├─ rtv.ps1                         # Windows 与 WSL2 启动入口
│  ├─ setup.sh / start.sh             # Ubuntu 安装与启动
│  ├─ garments.json / prepare.py       # 预训练款清单与模型下载
│  ├─ wardrobe.py                     # 自有款训练与登记
│  └─ server.py / engine.py / film.py # 本机服务、推理与视频合成
├─ docs/
│  ├─ national-release.md             # 版本变化、升级与演示说明
│  ├─ design.md                       # 四季光场 · 液态玻璃设计系统
│  ├─ references.md                   # 同赛道项目调研
│  └─ screenshots/                    # 页面实拍
└─ README.md
```

## 🎨 视觉设计

| 季节 | 光线 | 主色 | 明暗 |
| --- | --- | --- | --- |
| 春 | 晨光 | 柳芽绿 `#5f7f58` | 浅色纸感 |
| 夏 | 正午 | 海盐蓝 `#2f7c88` | 浅色纸感 |
| 秋 | 暖阳 | 焦糖橙 `#b06526` | 浅色纸感（杏黄底） |
| 冬 | 夜雪 | 冰蓝 `#a9c9e2` | 深色夜色 |

- 换季只改 `<html data-season>` 与 `data-scheme`，色盘、玻璃、图表配色、Element Plus 深浅色一起切换
- 液态玻璃由 `backdrop-filter` + `mask-composite` 双层折射边框 + 内高光构成，纯 CSS、零图片
- 季节背景是三层缓慢漂移的色晕 + 季节粒子（花瓣 / 光尘 / 落叶 / 雪）+ 颗粒，`prefers-reduced-motion` 下停止
- 间距与圆角使用固定标度，页面按「拆块 → 组间留白 → 同级错落 → 操作靠明暗对比突出」组织

实现细节与改动方式见 [docs/design.md](docs/design.md)。

## 🗺 后续计划

- [ ] **试穿扩展** 在逐件模型以外探索通用衣物照片换装，单独评估素材授权与推理成本
- [ ] **向量检索 RAG**：用中文 embedding 或 FashionCLIP 替代关键词检索
- [ ] **灵感复刻**：上传参考搭配图 → 视觉模型拆单品 → 在自有衣橱里匹配
- [ ] **分享卡片模板化**：多版式与品牌水印
- [ ] **移动端体验打磨**：手势、底部导航、离线缓存（仍是同一个 Web 应用）

## ❓ 常见问题

<details>
<summary><b>启动后端报数据库连接失败？</b></summary>

确认 MySQL 已启动，连接地址、库名、账号和密码与生效的环境变量一致。已有业务库请检查表是否存在，不要重复运行初始化脚本。
</details>

<details>
<summary><b>没有大模型 API Key 能跑吗？</b></summary>

可以。留空 `DEEPSEEK_API_KEY` 时使用本地策略引擎，走同一条工具调用链路，
流式输出、结构化推荐与采纳统计全部可用，只是文案由规则生成。
</details>

<details>
<summary><b>登录后看不到「管理后台」？</b></summary>

管理后台仅对管理员开放。用 `demo / 123456` 登录（角色 `ADMIN`）即可看到入口；
其他账号看不到，直接访问 `/admin` 会被拦回首页。若之前登录过，请退出后重新登录以刷新角色。
</details>

<details>
<summary><b>上传图片后卡片不显示？</b></summary>

图片由后端 `/uploads/**` 静态映射提供，开发环境需确保 Vite 已代理 `/uploads`（仓库默认已配置）。
单张图片上限 5MB，超出会被拒绝并提示压缩。
</details>

<details>
<summary><b>端口 8080 / 5173 被占用？</b></summary>

后端改动 `server.port` 后，可用 `VITE_API_TARGET` 指定代理目标。使用 RTV 时，前端需在本机 5173 或 4173 端口运行，推理服务使用 8788 端口。
</details>

<details>
<summary><b>真人试穿显示未连接，或上传照片后找不到对应款式？</b></summary>

在显卡电脑上启动 RTV，保持终端打开，返回试穿页点「重新连接」。普通照片只用于衣橱展示和造型板。要试穿自己的上衣，需要准备该件衣物的模型，再在对应单品上完成关联。详见[模型准备与故障排查](rtv/README.md)。
</details>

## 🤝 参与贡献

欢迎提 Issue 讨论或报 Bug。提交 Pull Request 前请确保：

1. 前端改动能通过 `yarn type-check` 与 `yarn build`
2. 后端改动能通过 `mvnw -DskipTests package`
3. UI 改动附截图，并说明在浅色季（春 / 夏 / 秋）与深色季（冬）下的表现

## 📄 许可

轻境为参赛作品，项目自身暂未采用开源协议。如需引用代码或思路，请先联系作者。

RTV、人体模型、衣物权重和图片分别遵循各自的授权条款。上游 [RTV 代码许可](https://github.com/ZaiqiangWu/RTV/blob/dd165d5f55508ec98a9d6c5d105b8415f95802ec/LICENSE)含非商业使用限制。公开展示前请核对[模型与素材许可](rtv/README.md#参赛展示和来源)，取得出镜者同意并注明来源。

## 🙏 参考与致谢

- 逐款生成模型与人体姿态处理来自 [ZaiqiangWu/RTV](https://github.com/ZaiqiangWu/RTV)，预训练款由[作者发布](https://huggingface.co/wuzaiqiang/rtv_ckpts/tree/main)。轻境负责衣橱关联、同帧对照、双款同步合成和视频导出。

- 液态玻璃的 CSS 实现思路参考 [纯 CSS 高仿苹果液态玻璃](https://www.bilibili.com/video/BV1J8QSBqEpy)
- 首页旋转画廊参考 [服装类作品集交互](https://www.bilibili.com/video/BV1woVu6AE7L) 的 coverflow 效果
- 同赛道项目的对比与取舍见 [docs/references.md](docs/references.md)

---

<div align="center">

如果这个项目对你有帮助，欢迎点一个 ⭐

</div>
