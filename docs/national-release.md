# 轻境国赛版 · 升级与演示

这次集成沿用现有业务数据库。前端提供数字衣橱和真人试穿，Java 服务处理业务数据与推荐，本机 RTV 服务负责相机帧和视频。

## 从已有项目升级

1. 在仓库根目录运行 `git status`。如果存在尚未提交的改动，请先保存。确认在 `main` 后运行 `git pull --ff-only`。如提示分支已分叉，请先与队友核对提交。
2. **保留现有数据库。** 此次无需迁移表结构。不要对已有业务库重跑 `schema.sql` 或 `seed.sql`，两者会重置数据。只有全新演示环境需要[初始化步骤](../README.md#start)。
3. 前端在 `frontend` 目录执行 `yarn install --frozen-lockfile`，再执行 `yarn dev --host localhost --port 5173 --strictPort`。
4. 使用衣橱、登录和 AI 顾问时，请重新载入 `newbackend/pom.xml`，用 Java 17 重启后端。Windows 可在 `newbackend` 目录执行 `.\mvnw.cmd spring-boot:run`。
5. 使用真人试穿时，再按 [RTV 部署与录制指南](../rtv/README.md)准备显卡电脑。源码不含模型权重、拍摄原片或自有款登记。各台电脑按需准备各自的环境。

## 真人试穿与视频

- `/mirror` 用本人的单品图片排版。`/try-on` 直接进入 RTV，可以独立选择已训练款。
- 相机帧和视频送到同一台电脑的 `127.0.0.1:8788`。实时模式可用分界线查看同一帧。视频模式可导出单款、原片对照、双款同屏三种静音 MP4。
- 上衣和外套可以绑定对应自训款。进入推荐单品时优先选择已关联款。使用独立样衣不会记为对该推荐单品的试穿。
- 录制时可先展示雪山印花黑 T 的实时效果，再将同一段全身原片分别用于长款外套和汉服。请标出实时画面与导出成片，展示前确认出镜与素材授权。

## Spring AI 穿搭顾问

在线通道使用 Spring AI 2.0.2 的 `ChatClient` 与 DeepSeek 兼容流式接口。`OutfitAgent` 负责调用衣橱、天气、统计和搭配工具，校验推荐单品并记录采纳。`OfflineReplyClient` 提供本地搭配策略。

| 环境变量 | 默认 | 用途 |
| --- | --- | --- |
| `DEEPSEEK_API_KEY` | 空 | 不配置即可跑本地搭配策略。 |
| `DEEPSEEK_BASE_URL` | `https://api.deepseek.com` | DeepSeek 或兼容 Chat Completions 的服务根地址，无需末尾的 `/chat/completions`。 |
| `DEEPSEEK_MODEL` | `deepseek-flash` | 可覆盖模型名，需支持流式与工具调用。 |
| `QINGJING_LOCAL_DEMO_ENABLED` | `false` | 默认要求登录。只在绑定环回地址的独立演示实例按需启用，不对公网或反向代理开放。 |

在线模型在未输出正文时遇到可识别的上游错误，会提示后切换本地策略。收到部分正文后发生故障会保留已有内容，并提供重试。前端的停止按钮会结束本轮显示并请求服务端结束模型连接。

[DeepSeek 官方模型说明](https://api-docs.deepseek.com/quick_start/pricing) 记录了可用模型标识。[Spring AI 发布源码](https://github.com/spring-projects/spring-ai/tree/v2.0.2) 可核对工具和流式实现。

## 数据与接口改动

- `POST /api/recommendations/{id}/adopt` 区分 `VIEW`、`TRY_ON` 和 `SAVE`。试穿需传入推荐内的 `clothingId`。查看本身不计入采纳，试穿和保存按推荐去重。
- `GET /api/clothing/by-ids?ids=...` 按传入顺序返回当前登录用户拥有的衣物，支持恢复衣橱第一页以外的套装。
- AI SSE 保持原事件名。新增可选的 `offline`、`requestId` 请求字段。使用 `DELETE /api/ai/requests/{requestId}` 停止本人的生成。
- 新生成的推荐在发送前保存消息与推荐 ID。已经缺少消息关联的旧推荐不猜测历史 ID。历史空卡不再展示，也从采纳率分母中过滤空记录。
- 自己的社区套装可送入工作台。他人的套装使用公开、只读的图片和单品名做预览。
- 已停用客户端的 `X-User-Id` 登录兜底。继续使用现有 JWT 登录和演示账户。正式部署前应替换开发用的 JWT 密钥及数据源凭据。

## 开发检查与实机彩排

以下命令供开发者按需使用。完整后端测试应连接独立的测试数据库。

```powershell
# 在 frontend 目录
yarn test
yarn type-check
yarn build

# 在 newbackend 目录
.\mvnw.cmd test
.\mvnw.cmd -DskipTests package
```

| 场景 | 建议观察 |
| --- | --- |
| 日常搭配 | 未启动 RTV 时，登录、衣橱、造型板、推荐、社区和看板可独立使用 |
| 推荐回放 | 历史推荐保留单品关联，重复保存同一推荐避免重复采纳 |
| 实时相机 | 记录显卡型号、显存、实时帧率和实际动作表现。检查关闭相机后摄像头是否释放 |
| 成片 | 左右画面动作同步，下载后查看时长、有效帧数、衣摆和遮挡表现 |
| 展示 | 注明上游 RTV 模型与样衣来源，并说明轻境实现的衣橱关联、同帧对照与双款合成 |

本次整理未运行应用测试、构建或显卡推理。目标 RTX 4060 的显存占用、速度与最终试穿效果待实机确认。
